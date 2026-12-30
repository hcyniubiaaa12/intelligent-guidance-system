package com.guide.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.auth.dto.HealthProfileDTO;
import com.guide.auth.entity.HealthTag;
import com.guide.auth.entity.UserHealthProfile;
import com.guide.auth.enums.AgeRange;
import com.guide.auth.enums.Gender;
import com.guide.auth.enums.HealthTagType;
import com.guide.auth.mapper.HealthTagMapper;
import com.guide.auth.mapper.UserHealthProfileMapper;
import com.guide.auth.support.HealthProfileAssembler;
import com.guide.auth.support.HealthTagView;
import com.guide.auth.support.LegacyProfile;
import com.guide.auth.support.MedicationEntry;
import com.guide.auth.support.SurgeryEntry;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 患者健康档案（auth）：读取自己那份、整份覆盖写、加载标签词表、注册时采集性别与出生年。
 *
 * <p>缩表后只保留「性别 / 出生年 / 过敏 / 近期用药 / 近期手术」。旧字段
 * {@code ageRange} / {@code history_*} **保留列但不再写**——整份覆盖写若把这三列一并写空，
 * 迁移与回滚的依据就没了；{@code ageRange} 仅作出生年缺失时的只读兜底。
 *
 * <p>三个口径：
 * <ul>
 *   <li><b>选填、无副作用</b>：未建档读回空档案（不写库）；一个字都不填时档案层不产生任何行为。</li>
 *   <li><b>上限在源头发现</b>：前端控件只是提示，这里按 {@code sys_config} 受管参数**二次校验**，
 *       超限直接拒绝并返回可展示错误——**绝不静默裁剪**。</li>
 *   <li><b>整份覆盖写</b>：一次提交全部可编辑字段，未填即清空。更新一律走显式的
 *       {@code LambdaUpdateWrapper.set(...)} 而非 {@code updateById}——后者会跳过实体里的 null
 *       字段（NOT_NULL 策略），想「把某列写空」会静默失败。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HealthProfileService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /** 出生年下界：再早的出生年在真实患者里不存在，多半是输入错误 */
    private static final int MIN_BIRTH_YEAR = 1900;

    /** 时间输入只接受「YYYY-MM」且月份 01–12（比宽松解析更严，避免 2024-3 这类脏值落库） */
    private static final Pattern MONTH_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");

    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM").withResolverStyle(ResolverStyle.STRICT);

    private final UserHealthProfileMapper profileMapper;
    private final HealthTagMapper healthTagMapper;
    private final SysConfigService sysConfigService;

    /** 读自己那份档案（不存在返回空档案，不建行） */
    public HealthProfileDTO.ProfileVO getProfile(String userId) {
        UserHealthProfile row = loadRow(userId);
        HealthProfileAssembler.Profile profile = row == null ? emptyProfileInput() : toProfile(row);
        HealthProfileDTO.ProfileVO vo = new HealthProfileDTO.ProfileVO();
        vo.setRevision(row == null ? 0 : row.getRevision());
        vo.setGender(profile.genderCode());
        vo.setBirthYear(profile.birthYear());
        // 月/日只给表单回填用，不进提示词组装（档案文本仍按出生年表述，避免把精确生日写进 prompt）
        vo.setBirthMonth(row == null ? null : row.getBirthMonth());
        vo.setBirthDay(row == null ? null : row.getBirthDay());
        // 只读兜底：出生年缺失时，前端据此展示旧年龄段（不再允许编辑）
        vo.setAgeRange(profile.ageRangeCode());
        vo.setMedicationEntries(profile.medicationEntries());
        vo.setMedicationOther(profile.medicationOther());
        vo.setAllergyTags(profile.allergyTags());
        vo.setAllergyOther(profile.allergyOther());
        vo.setSurgeryEntries(profile.surgeryEntries());
        vo.setSurgeryOther(profile.surgeryOther());
        vo.setLimits(limits());
        vo.setOptions(options());
        return vo;
    }

    /**
     * 整份覆盖写：先校验、再落库。超限（标签条数 / 自由文本字数）返回可展示错误，不写库。
     *
     * <p><b>刻意不写 {@code age_range} / {@code history_tags} / {@code history_other}</b>：
     * 这三个旧列只作迁移与回滚依据（spec §2），整份覆盖会把它们清空。
     */
    @Transactional
    public long saveProfile(String userId, HealthProfileDTO.ProfileSaveReq req) {
        int tagMax = tagMax();
        int textMax = textMax();

        Gender gender = parseGender(req.getGender());
        BirthParts birth = parseBirthParts(req.getBirthYear(), req.getBirthMonth(), req.getBirthDay());
        List<MedicationEntry> medicationEntries = normalizeMedicationEntries(req.getMedicationEntries(), tagMax);
        List<String> allergyTags = normalizeTags(req.getAllergyTags(), HealthTagType.ALLERGY.getLabel(), tagMax);
        List<SurgeryEntry> surgeryEntries = normalizeSurgeryEntries(req.getSurgeryEntries(), tagMax);
        String medicationOther = normalizeText(req.getMedicationOther(), HealthTagType.MEDICATION.getLabel() + "补充", textMax);
        String allergyOther = normalizeText(req.getAllergyOther(), HealthTagType.ALLERGY.getLabel() + "补充", textMax);
        String surgeryOther = normalizeText(req.getSurgeryOther(), HealthTagType.SURGERY.getLabel() + "补充", textMax);
        checkTextTotal(medicationOther, allergyOther, surgeryOther);

        UserHealthProfile current = lockProfile(userId);
        long expected = isVisible(current) ? current.getRevision() : 0;
        if (req.getRevision() != expected) {
            throw new BizException(ErrorCode.PROFILE_CONFLICT);
        }
        if (current == null) {
            UserHealthProfile row = new UserHealthProfile();
            row.setUserId(userId);
            row.setGender(gender);
            row.setBirthYear(birth.birthYear());
            row.setBirthMonth(birth.birthMonth());
            row.setBirthDay(birth.birthDay());
            row.setMedicationTags(toJson(medicationEntries));
            row.setMedicationOther(medicationOther);
            row.setAllergyTags(toJson(allergyTags));
            row.setAllergyOther(allergyOther);
            row.setSurgeryTags(toJson(surgeryEntries));
            row.setSurgeryOther(surgeryOther);
            profileMapper.insert(row);
            return row.getRevision();
        }

        if (!isVisible(current)) {
            profileMapper.revive(userId);
        }
        profileMapper.update(null, profileChange()
                .set(UserHealthProfile::getGender, gender)
                .set(UserHealthProfile::getBirthYear, birth.birthYear())
                .set(UserHealthProfile::getBirthMonth, birth.birthMonth())
                .set(UserHealthProfile::getBirthDay, birth.birthDay())
                .set(UserHealthProfile::getMedicationTags, toJson(medicationEntries))
                .set(UserHealthProfile::getMedicationOther, medicationOther)
                .set(UserHealthProfile::getAllergyTags, toJson(allergyTags))
                .set(UserHealthProfile::getAllergyOther, allergyOther)
                .set(UserHealthProfile::getSurgeryTags, toJson(surgeryEntries))
                .set(UserHealthProfile::getSurgeryOther, surgeryOther)
                .eq(UserHealthProfile::getUserId, userId));
        return current.getRevision() + 1;
    }

    /**
     * 注册时采集性别与出生年（兼容旧 3 参入口）。
     */
    @Transactional
    public void createOnRegister(String userId, String genderCode, Integer birthYear) {
        createOnRegister(userId, genderCode, birthYear, null, null);
    }

    /**
     * 注册时采集性别与出生日期（选填，同一事务内随用户创建写入档案）。
     *
     * <p>都为空时**不建档**——空档案行没有意义，且会让「未建档」与「填了但全空」变得无法区分。
     * 用户是新建的，正常情况下不存在旧档案；判存在仍按物理行判（唯一键口径，见《数据库设计.md》§0.1）。
     *
     * <p>出生日期复用与档案保存相同的 {@link #parseBirthParts} 校验（年必填、月日可空、闰年与不晚于今天）；
     * 非法性别或出生日期直接抛 {@code PARAM_INVALID}，让注册整体回滚。月/日只用于表单回填与年龄精度，
     * 档案提示词仍只按出生年表述。
     */
    @Transactional
    public void createOnRegister(String userId, String genderCode, Integer birthYear,
                                 Integer birthMonth, Integer birthDay) {
        Gender gender = parseGender(genderCode);
        BirthParts birth = parseBirthParts(birthYear, birthMonth, birthDay);
        if (gender == null && birth.birthYear() == null) {
            return;
        }
        if (profileMapper.countIncludingDeleted(userId) == 0) {
            UserHealthProfile row = new UserHealthProfile();
            row.setUserId(userId);
            row.setGender(gender);
            row.setBirthYear(birth.birthYear());
            row.setBirthMonth(birth.birthMonth());
            row.setBirthDay(birth.birthDay());
            row.setMedicationTags(toJson(List.of()));
            row.setAllergyTags(toJson(List.of()));
            row.setSurgeryTags(toJson(List.of()));
            profileMapper.insert(row);
            return;
        }
        profileMapper.revive(userId);
        profileMapper.update(null, profileChange()
                .set(UserHealthProfile::getGender, gender)
                .set(UserHealthProfile::getBirthYear, birth.birthYear())
                .set(UserHealthProfile::getBirthMonth, birth.birthMonth())
                .set(UserHealthProfile::getBirthDay, birth.birthDay())
                .eq(UserHealthProfile::getUserId, userId));
    }

    /**
     * 追加一条已确认的档案事实（工单 09：档案候选接受后调用）。
     *
     * <p><b>只改对应那一列，其它字段原样保留</b>——与整份覆盖写相反：候选接受是「补一条」，
     * 不是在表单里改完提交，绝不能把患者其它字段顺手清空。没有档案行时建行（只写这一列）。
     *
     * <p>落点规则：
     * <ul>
     *   <li>过敏：值在**启用**的 {@code health_tag(allergy)} 词表里就并入 {@code allergy_tags}，
     *       否则追加到 {@code allergy_other}——停用词不会在多选里渲染，写进标签会变成看不见的值。</li>
     *   <li>用药：追加 {@link MedicationEntry}，候选月份即开始月份、尚未停药。</li>
     *   <li>手术：追加 {@link SurgeryEntry}，候选月份即发生月份。</li>
     * </ul>
     *
     * <p>同值已在对应列里 ⇒ 视为已存在、不重复写（同一事实只存一处）。
     * 条数 / 字数上限沿用档案自己的受管参数，超限**拒绝并返回可展示错误**，不静默裁剪。
     *
     * @param field      目标字段：只接受过敏 / 用药 / 手术（慢病字段已退出档案）
     * @param value      事实值（去首尾空白后不得为空）
     * @param occurredOn 发生月份 {@code YYYY-MM}（过敏忽略；空 = 未填）
     */
    @Transactional
    public void appendProfileFact(String userId, HealthTagType field, String value, String occurredOn) {
        if (field != HealthTagType.ALLERGY && field != HealthTagType.MEDICATION
                && field != HealthTagType.SURGERY) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "不支持追加该档案字段");
        }
        String fact = value == null ? "" : value.trim();
        if (fact.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "档案内容不能为空");
        }

        UserHealthProfile row = lockProfile(userId);
        if (row == null) {
            UserHealthProfile created = new UserHealthProfile();
            created.setUserId(userId);
            applyFactToEntity(created, field, fact, occurredOn);
            profileMapper.insert(created);
            return;
        }
        var change = profileChange().eq(UserHealthProfile::getUserId, userId);
        boolean changed = appendFactChanges(row, field, fact, occurredOn, change);
        boolean revive = !isVisible(row);
        if (revive) {
            profileMapper.revive(userId);
        }
        // 恢复可见性本身就是一次变更。即使内容已存在，删除前打开的表单也必须失效。
        if (changed || revive) {
            profileMapper.update(null, change);
        }
    }

    /** 把一条事实写进新档案行（首次接受候选时建行）：只设目标列，其余留 null */
    private void applyFactToEntity(UserHealthProfile row, HealthTagType field, String fact, String occurredOn) {
        switch (field) {
            case ALLERGY -> {
                if (isEnabledAllergyTag(fact)) {
                    row.setAllergyTags(toJson(List.of(fact)));
                } else {
                    String updated = appendIntoText(null, fact, "过敏史补充");
                    checkTextTotal(null, updated, null);
                    row.setAllergyOther(updated);
                }
            }
            case MEDICATION -> row.setMedicationTags(toJson(
                    List.of(new MedicationEntry(fact, normalizeMonth(occurredOn, "用药开始时间"), null))));
            case SURGERY -> row.setSurgeryTags(toJson(
                    List.of(new SurgeryEntry(fact, normalizeMonth(occurredOn, "手术发生时间")))));
            default -> throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "不支持追加该档案字段");
        }
    }

    /** 只设置发生变化的目标列，已有相同事实时保留原值。 */
    private boolean appendFactChanges(UserHealthProfile row, HealthTagType field, String fact,
                                      String occurredOn, LambdaUpdateWrapper<UserHealthProfile> change) {
        switch (field) {
            case ALLERGY -> {
                if (isEnabledAllergyTag(fact)) {
                    List<String> tags = new ArrayList<>(parseTags(row.getAllergyTags()));
                    if (tags.stream().anyMatch(fact::equals)) {
                        return false;
                    }
                    tags.add(fact);
                    checkEntryCount(tags.size(), "过敏史", tagMax());
                    change.set(UserHealthProfile::getAllergyTags, toJson(tags));
                } else {
                    String updated = appendIntoText(row.getAllergyOther(), fact, "过敏史补充");
                    if (updated.equals(row.getAllergyOther())) {
                        return false;
                    }
                    checkTextTotal(row.getMedicationOther(), updated, row.getSurgeryOther());
                    change.set(UserHealthProfile::getAllergyOther, updated);
                }
            }
            case MEDICATION -> {
                String startMonth = normalizeMonth(occurredOn, "用药开始时间");
                List<MedicationEntry> entries = new ArrayList<>(parseMedicationEntries(row.getMedicationTags()));
                int matchIdx = findMedicationIndex(entries, fact);
                if (matchIdx >= 0) {
                    MedicationEntry old = entries.get(matchIdx);
                    if (old.endedOn() != null) {
                        // 已停药复服：清除 endedOn 恢复为「至今」；原缺开始月份时顺手补填
                        String resolvedStart = old.startedOn() != null ? old.startedOn() : startMonth;
                        entries.set(matchIdx, new MedicationEntry(old.value(), resolvedStart, null));
                    } else if (old.startedOn() == null && startMonth != null) {
                        entries.set(matchIdx, new MedicationEntry(old.value(), startMonth, null));
                    } else {
                        return false;
                    }
                } else {
                    entries.add(new MedicationEntry(fact, startMonth, null));
                    checkEntryCount(entries.size(), "用药", tagMax());
                }
                change.set(UserHealthProfile::getMedicationTags, toJson(entries));
            }
            case SURGERY -> {
                String month = normalizeMonth(occurredOn, "手术发生时间");
                List<SurgeryEntry> entries = new ArrayList<>(parseSurgeryEntries(row.getSurgeryTags()));
                int matchIdx = findSurgeryIndex(entries, fact);
                if (matchIdx >= 0) {
                    SurgeryEntry old = entries.get(matchIdx);
                    if (old.occurredOn() == null && month != null) {
                        entries.set(matchIdx, new SurgeryEntry(old.value(), month));
                    } else {
                        return false;
                    }
                } else {
                    entries.add(new SurgeryEntry(fact, month));
                    checkEntryCount(entries.size(), "手术", tagMax());
                }
                change.set(UserHealthProfile::getSurgeryTags, toJson(entries));
            }
            default -> throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "不支持追加该档案字段");
        }
        return true;
    }

    private int findMedicationIndex(List<MedicationEntry> entries, String fact) {
        for (int i = 0; i < entries.size(); i++) {
            if (fact.equals(entries.get(i).value())) {
                return i;
            }
        }
        return -1;
    }

    private int findSurgeryIndex(List<SurgeryEntry> entries, String fact) {
        for (int i = 0; i < entries.size(); i++) {
            if (fact.equals(entries.get(i).value())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 精确移除一条档案事实（待确认移除候选接受后调用）。
     *
     * <p><b>只改命中的列，其它字段原样保留</b>；补充自由文本按常用分隔符拆段后精准剔除，
     * 删空时显式写回 {@code NULL}（通过 {@code LambdaUpdateWrapper} 指定列，不用 {@code updateById}）。
     * 若用户尚无档案行或待删项本身已不存在，按幂等成功返回。
     *
     * @param field 目标字段：只接受过敏 / 用药 / 手术
     * @param value 待移除的精确事实值（去首尾空白后不得为空）
     */
    @Transactional
    public void removeProfileFact(String userId, HealthTagType field, String value) {
        if (field != HealthTagType.ALLERGY && field != HealthTagType.MEDICATION
                && field != HealthTagType.SURGERY) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "不支持移除该档案字段");
        }
        String fact = value == null ? "" : value.trim();
        if (fact.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "档案内容不能为空");
        }

        UserHealthProfile row = lockProfile(userId);
        if (!isVisible(row)) {
            return;
        }
        var wrapper = profileChange()
                .eq(UserHealthProfile::getUserId, userId);
        boolean changed = false;

        switch (field) {
            case ALLERGY -> {
                List<String> tags = parseTags(row.getAllergyTags());
                List<String> keptTags = tags.stream().filter(t -> !fact.equals(t)).toList();
                if (keptTags.size() != tags.size()) {
                    wrapper.set(UserHealthProfile::getAllergyTags, toJson(keptTags));
                    changed = true;
                }
                OtherRemoval other = removeFromOtherText(row.getAllergyOther(), fact);
                if (other.changed()) {
                    wrapper.set(UserHealthProfile::getAllergyOther, other.value());
                    changed = true;
                }
            }
            case MEDICATION -> {
                List<MedicationEntry> entries = parseMedicationEntries(row.getMedicationTags());
                List<MedicationEntry> keptEntries = entries.stream()
                        .filter(e -> e != null && !fact.equals(e.value()))
                        .toList();
                if (keptEntries.size() != entries.size()) {
                    wrapper.set(UserHealthProfile::getMedicationTags, toJson(keptEntries));
                    changed = true;
                }
                OtherRemoval other = removeFromOtherText(row.getMedicationOther(), fact);
                if (other.changed()) {
                    wrapper.set(UserHealthProfile::getMedicationOther, other.value());
                    changed = true;
                }
            }
            case SURGERY -> {
                List<SurgeryEntry> entries = parseSurgeryEntries(row.getSurgeryTags());
                List<SurgeryEntry> keptEntries = entries.stream()
                        .filter(e -> e != null && !fact.equals(e.value()))
                        .toList();
                if (keptEntries.size() != entries.size()) {
                    wrapper.set(UserHealthProfile::getSurgeryTags, toJson(keptEntries));
                    changed = true;
                }
                OtherRemoval other = removeFromOtherText(row.getSurgeryOther(), fact);
                if (other.changed()) {
                    wrapper.set(UserHealthProfile::getSurgeryOther, other.value());
                    changed = true;
                }
            }
            default -> throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "不支持移除该档案字段");
        }

        if (changed) {
            profileMapper.update(null, wrapper);
        }
    }

    private OtherRemoval removeFromOtherText(String current, String fact) {
        if (current == null || current.isBlank()) {
            return new OtherRemoval(false, current);
        }
        String[] parts = current.split("[、,，;；]");
        List<String> kept = new ArrayList<>();
        boolean matched = false;
        for (String raw : parts) {
            String part = raw == null ? "" : raw.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (fact.equals(part)) {
                matched = true;
                continue;
            }
            kept.add(part);
        }
        if (!matched) {
            return new OtherRemoval(false, current);
        }
        return new OtherRemoval(true, kept.isEmpty() ? null : String.join("、", kept));
    }

    private record OtherRemoval(boolean changed, String value) {
    }

    /** 词表命中判定只认**启用项**：停用词不参与多选渲染，写进标签会变成看不见的值 */
    private boolean isEnabledAllergyTag(String term) {
        HealthTag tag = healthTagMapper.selectOne(Wrappers.<HealthTag>lambdaQuery()
                .eq(HealthTag::getTerm, term)
                .eq(HealthTag::getType, HealthTagType.ALLERGY)
                .eq(HealthTag::getEnabled, 1)
                .last("LIMIT 1"));
        return tag != null;
    }

    /**
     * 自由文本追加：空则直接取值；已按顿号/逗号/分号分词存在同值则原样返回（幂等）；
     * 合并后超单框上限直接拒绝——与表单保存同一道闸，不静默裁剪。
     */
    private String appendIntoText(String current, String value, String label) {
        String merged;
        if (current == null || current.isBlank()) {
            merged = value;
        } else {
            for (String part : current.split("[、,，;；]")) {
                if (part.trim().equals(value)) {
                    return current;
                }
            }
            merged = current.trim() + "、" + value;
        }
        int max = textMax();
        if (merged.length() > max) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    label + "最多 " + max + " 字（当前 " + merged.length() + " 字）");
        }
        return merged;
    }

    /** 写入顺序固定为用户、档案。即使候选事务已建立快照，也必须看到刚提交的事实。 */
    private UserHealthProfile lockProfile(String userId) {
        if (profileMapper.lockOwner(userId) == null) {
            throw new BizException(ErrorCode.USER_NOT_FOUND);
        }
        return profileMapper.lockIncludingDeleted(userId);
    }

    private static boolean isVisible(UserHealthProfile row) {
        return row != null && !Integer.valueOf(1).equals(row.getDeleted());
    }

    /** 所有修改（含候选增删、旧格式迁移）共同推进表单版本，精度不依赖 updated_at。 */
    private static LambdaUpdateWrapper<UserHealthProfile> profileChange() {
        return Wrappers.<UserHealthProfile>lambdaUpdate().setSql("revision = revision + 1");
    }

    /**
     * 标签词表只读列表（**仅启用项**）：患者端选项加载用。
     *
     * <p>「停用只作用在入口」的入口就是这里——停用项不再出现在患者端多选列表里。
     * 管理端启停见 {@link HealthTagAdminService}；已保存档案里**已勾选的**标签照常进注入文本。
     */
    public List<HealthProfileDTO.TagVO> listEnabledTags() {
        List<HealthTag> rows = selectEnabledTags();
        List<HealthProfileDTO.TagVO> result = new ArrayList<>(rows.size());
        for (HealthTag tag : rows) {
            result.add(HealthTagView.option(tag));
        }
        return result;
    }

    /** 启用标签（词表类别序 + 词序）：患者端选项加载用 */
    private List<HealthTag> selectEnabledTags() {
        return healthTagMapper.selectList(Wrappers.<HealthTag>lambdaQuery()
                .eq(HealthTag::getEnabled, 1)
                .orderByAsc(HealthTag::getType)
                .orderByAsc(HealthTag::getTerm));
    }

    /**
     * 存量迁移读取（第一页）：见 {@link #listLegacyProfiles(int, String)}。
     *
     * <p>只读、不分页游标；迁移任务应优先用带游标的版本，否则每次重启只处理同前 N 个用户。
     */
    public List<LegacyProfile> listLegacyProfiles(int limit) {
        return listLegacyProfiles(limit, null);
    }

    /**
     * 存量迁移读取（按 {@code user_id} 游标分页）。
     *
     * <p><b>为什么提供这个入口</b>：{@code user_health_profile} 归 auth，memory 不该直接读这张表
     * （依赖方向与字段属主都要求如此）。迁移只拿旧慢病字段与用药/过敏原始 JSON，看不到其它列。
     *
     * <p>空档案也要返回：用药/过敏的字符串数组格式转换与"有没有旧慢病"无关。
     * 只读 {@code deleted=0} 的活跃行——逻辑删除的档案不该被迁回记忆。
     *
     * @param limit       本批上限（≤0 直接返回空，不发查询）
     * @param afterUserId 游标（只取 {@code user_id > afterUserId}）；null / 空串 = 第一页
     */
    public List<LegacyProfile> listLegacyProfiles(int limit, String afterUserId) {
        if (limit <= 0) {
            return List.of();
        }
        LambdaQueryWrapper<UserHealthProfile> query = Wrappers.<UserHealthProfile>lambdaQuery()
                .select(UserHealthProfile::getUserId,
                        UserHealthProfile::getHistoryTags,
                        UserHealthProfile::getHistoryOther,
                        UserHealthProfile::getMedicationTags,
                        UserHealthProfile::getAllergyTags)
                .orderByAsc(UserHealthProfile::getUserId)
                // limit 是内部常量，不来自请求；MyBatis-Plus 的 last 不支持占位符
                .last("LIMIT " + limit);
        if (afterUserId != null && !afterUserId.isBlank()) {
            query.gt(UserHealthProfile::getUserId, afterUserId);
        }
        List<UserHealthProfile> rows = profileMapper.selectList(query);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<LegacyProfile> result = new ArrayList<>(rows.size());
        for (UserHealthProfile row : rows) {
            result.add(new LegacyProfile(row.getUserId(), parseTags(row.getHistoryTags()),
                    row.getHistoryOther(), row.getMedicationTags(), row.getAllergyTags()));
        }
        return result;
    }

    /**
     * 用药列格式迁移：老字符串数组 {@code ["二甲双胍"]} → 对象数组
     * {@code [{"value":"二甲双胍","startedOn":null,"endedOn":null}]}。
     *
     * <p><b>已是对象数组则不动</b>：迁移必须幂等，每次启动都跑也不会产生无意义的写。
     * 混合数组里的对象原样保留、字符串逐个转换；空 / 坏 JSON 不写库（读路径能容错，迁移不猜数据）。
     *
     * <p><b>过敏列刻意不动</b>：过敏没有时间语义（现设计是纯字符串数组），强行改成对象
     * 只会让读路径与前端多一层无用的兼容。
     *
     * @return true = 本次确实改写了用药列
     */
    @Transactional
    public boolean rewriteMedicationTagsAsObjects(String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        UserHealthProfile row = lockProfile(userId);
        if (!isVisible(row)) {
            return false;
        }
        JsonNode array = readArray(row.getMedicationTags(), "用药");
        if (array == null || array.isEmpty()) {
            return false;
        }
        List<Object> rewritten = new ArrayList<>(array.size());
        boolean changed = false;
        for (JsonNode node : array) {
            if (node.isTextual()) {
                String value = node.asText().trim();
                // 空白字符串不是业务数据；跳过但标记改动，借这次迁移把脏值一并清掉
                if (!value.isEmpty()) {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("value", value);
                    entry.put("startedOn", null);
                    entry.put("endedOn", null);
                    rewritten.add(entry);
                }
                changed = true;
            } else if (node.isObject()) {
                rewritten.add(OBJECT_MAPPER.convertValue(node, Map.class));
            } else {
                // 结构外的节点原样带回，迁移不丢数据
                rewritten.add(OBJECT_MAPPER.convertValue(node, Object.class));
            }
        }
        if (!changed) {
            return false;
        }
        profileMapper.update(null, profileChange()
                .set(UserHealthProfile::getMedicationTags, toJson(rewritten))
                .eq(UserHealthProfile::getUserId, userId));
        return true;
    }

    /**
     * 为导诊链路组装档案待注入文本，并把**结构化档案**一并带回，供证据快照存
     * "系统当时看到的档案"。
     *
     * <p>档案不存在 / 全空 ⇒ 文本为空串、结构化档案为 null（上层据此不拼 prompt 段、
     * 不加推荐卡行、快照节点写空，链路行为与无档案时完全一致）。
     *
     * <p>待注入文本超 350 字天花板时**记 WARN 告警、不裁剪**——超出不是患者的问题，
     * 是配置或词表出了问题，要能在源头被发现。
     */
    public ChatProfile assembleForChat(String userId) {
        UserHealthProfile row = loadRow(userId);
        if (row == null) {
            // 无档案（大多数用户）：直接给空组装结果
            return new ChatProfile(HealthProfileAssembler.assemble(emptyProfileInput()), null);
        }
        HealthProfileAssembler.Profile profile = toProfile(row);
        HealthProfileAssembler.Assembly assembly = HealthProfileAssembler.assemble(profile);
        if (assembly.textOverflow()) {
            log.warn("健康档案提示文本超 {} 字天花板（当前 {} 字）：非患者额度，属配置/词表异常，不裁剪、请检查",
                    HealthProfileAssembler.TEXT_MAX, assembly.profileText().length());
        }
        return new ChatProfile(assembly, profile);
    }

    /**
     * 导诊链路读档结果：待注入文本 + 结构化档案（证据快照用）。
     *
     * <p>{@code structure} 是患者**当时填的结构化内容**（编码 + 标签 + 自由文本）——随结论
     * 落进证据快照的 profile 节点，供审核时看清"患者当时到底填了什么"，而不只是模型看到了什么。
     * 未建档时为 null。
     */
    public record ChatProfile(HealthProfileAssembler.Assembly assembly,
                              HealthProfileAssembler.Profile structure) {
    }

    /** 读档案物理行（不存在返回 null）：读接口与导诊链路共用的唯一入口 */
    private UserHealthProfile loadRow(String userId) {
        return profileMapper.selectOne(Wrappers.<UserHealthProfile>lambdaQuery()
                .eq(UserHealthProfile::getUserId, userId).last("LIMIT 1"));
    }

    /** 档案行 → 结构化档案（纯数据）：读接口、导诊链路、快照共用，避免各写一遍映射 */
    private HealthProfileAssembler.Profile toProfile(UserHealthProfile row) {
        return new HealthProfileAssembler.Profile(
                row.getGender() == null ? null : row.getGender().getCode(),
                row.getBirthYear(),
                row.getAgeRange(),
                parseTags(row.getHistoryTags()), row.getHistoryOther(),
                parseMedicationEntries(row.getMedicationTags()), row.getMedicationOther(),
                parseTags(row.getAllergyTags()), row.getAllergyOther(),
                parseSurgeryEntries(row.getSurgeryTags()), row.getSurgeryOther());
    }

    private HealthProfileAssembler.Profile emptyProfileInput() {
        return new HealthProfileAssembler.Profile(
                null, null, null,
                List.of(), null,
                List.of(), null,
                List.of(), null,
                List.of(), null);
    }

    /**
     * 用药条目清洗：value 非空、时间合法且不得是未来月份、结束不得早于开始、
     * 同值同时间只留一条；去重后仍超上限即拒绝。
     */
    private List<MedicationEntry> normalizeMedicationEntries(List<MedicationEntry> raw, int max) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<MedicationEntry> result = new ArrayList<>();
        for (MedicationEntry entry : raw) {
            if (entry == null) {
                continue;
            }
            String value = requireValue(entry.value(), "用药名称");
            String startedOn = normalizeMonth(entry.startedOn(), "用药开始时间");
            String endedOn = normalizeMonth(entry.endedOn(), "用药结束时间");
            if (startedOn != null && endedOn != null
                    && YearMonth.parse(endedOn, MONTH_FORMAT).isBefore(YearMonth.parse(startedOn, MONTH_FORMAT))) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "用药结束时间不能早于开始时间：" + value);
            }
            String key = value + "|" + startedOn + "|" + endedOn;
            if (seen.add(key)) {
                result.add(new MedicationEntry(value, startedOn, endedOn));
            }
        }
        checkEntryCount(result.size(), "用药", max);
        return List.copyOf(result);
    }

    /** 手术条目清洗：value 非空、发生时间合法且不得是未来月份、同值同时间只留一条。 */
    private List<SurgeryEntry> normalizeSurgeryEntries(List<SurgeryEntry> raw, int max) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<SurgeryEntry> result = new ArrayList<>();
        for (SurgeryEntry entry : raw) {
            if (entry == null) {
                continue;
            }
            String value = requireValue(entry.value(), "手术名称");
            String occurredOn = normalizeMonth(entry.occurredOn(), "手术发生时间");
            String key = value + "|" + occurredOn;
            if (seen.add(key)) {
                result.add(new SurgeryEntry(value, occurredOn));
            }
        }
        checkEntryCount(result.size(), "手术", max);
        return List.copyOf(result);
    }

    /** 条目值去掉首尾空白后不得为空（空条目不是「未填」，而是脏输入） */
    private String requireValue(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), label + "不能为空");
        }
        return raw.trim();
    }

    /**
     * 月份校验：空 = 未填；否则必须是 {@code YYYY-MM}（01–12），且不得晚于当前月份。
     * 开始 / 结束 / 发生时间同一口径——未来日期没有医学意义，只会让「近期」判断失真。
     */
    private String normalizeMonth(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        if (!MONTH_PATTERN.matcher(value).matches()) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    label + "格式应为 YYYY-MM（如 2024-03）");
        }
        YearMonth month = YearMonth.parse(value, MONTH_FORMAT);
        if (month.isAfter(YearMonth.now())) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), label + "不能是未来月份");
        }
        return month.format(MONTH_FORMAT);
    }

    private void checkEntryCount(int size, String label, int max) {
        if (size > max) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    label + "最多填写 " + max + " 项（当前 " + size + " 项）");
        }
    }

    private HealthProfileDTO.Limits limits() {
        HealthProfileDTO.Limits limits = new HealthProfileDTO.Limits();
        limits.setTagMax(tagMax());
        limits.setTextMax(textMax());
        limits.setTextTotalMax(textTotalMax());
        return limits;
    }

    private int tagMax() {
        return sysConfigService.getInt(SysConfigService.KEY_PROFILE_TAG_MAX,
                SysConfigService.DEFAULT_PROFILE_TAG_MAX);
    }

    private int textMax() {
        return sysConfigService.getInt(SysConfigService.KEY_PROFILE_TEXT_MAX,
                SysConfigService.DEFAULT_PROFILE_TEXT_MAX);
    }

    private int textTotalMax() {
        return sysConfigService.getInt(SysConfigService.KEY_PROFILE_TEXT_TOTAL_MAX,
                SysConfigService.DEFAULT_PROFILE_TEXT_TOTAL_MAX);
    }

    /** 三框合计校验：每框都不超时不代表合计不超——总量闸单独一道，超限拒绝、绝不静默裁剪 */
    private void checkTextTotal(String medicationOther, String allergyOther, String surgeryOther) {
        int total = textLength(medicationOther) + textLength(allergyOther) + textLength(surgeryOther);
        int max = textTotalMax();
        if (total > max) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    "三框自由文本合计最多 " + max + " 字（当前 " + total + " 字）");
        }
    }

    private int textLength(String text) {
        return text == null ? 0 : text.length();
    }

    private HealthProfileDTO.Options options() {
        HealthProfileDTO.Options options = new HealthProfileDTO.Options();
        List<HealthProfileDTO.Option> genders = new ArrayList<>();
        for (Gender gender : Gender.values()) {
            HealthProfileDTO.Option option = new HealthProfileDTO.Option();
            option.setValue(gender.getCode());
            option.setLabel(gender.getLabel());
            genders.add(option);
        }
        List<HealthProfileDTO.Option> ageRanges = new ArrayList<>();
        for (AgeRange range : AgeRange.values()) {
            HealthProfileDTO.Option option = new HealthProfileDTO.Option();
            option.setValue(range.getCode());
            option.setLabel(range.getLabel());
            ageRanges.add(option);
        }
        options.setGenders(genders);
        options.setAgeRanges(ageRanges);
        return options;
    }

    /** 性别编码校验：空 = 未填；非法值直接拒绝（前端下拉不该发出来，但不信任前端） */
    private Gender parseGender(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String trimmed = code.trim();
        return Arrays.stream(Gender.values())
                .filter(g -> g.getCode().equals(trimmed))
                .findFirst()
                .orElseThrow(() -> new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "性别取值不合法：" + trimmed));
    }

    /** 出生年校验：空 = 未填；1900–当前年，越界直接拒绝 */
    private Integer parseBirthYear(Integer birthYear) {
        if (birthYear == null) {
            return null;
        }
        int current = Year.now().getValue();
        if (birthYear < MIN_BIRTH_YEAR || birthYear > current) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    "出生年需在 " + MIN_BIRTH_YEAR + " 到 " + current + " 之间");
        }
        return birthYear;
    }

    /**
     * 出生日期三段校验（2026-11-29）：**年必填、月/日可空**，逐格校验、错误文案指出是哪一格。
     *
     * <p>规则：
     * <ol>
     *   <li>三项全空 = 未填（三列都写 null）；</li>
     *   <li>填了月或日却没填年 → 拒绝（年份是年龄的锚点）；</li>
     *   <li>年 1900–今年；月 1–12；日按当月天数（含闰年）；填了日必须填月；</li>
     *   <li>日期不得晚于今天；只有年月时，今年不能晚于本月。</li>
     * </ol>
     */
    private BirthParts parseBirthParts(Integer birthYear, Integer birthMonth, Integer birthDay) {
        if (birthYear == null && birthMonth == null && birthDay == null) {
            return new BirthParts(null, null, null);
        }
        if (birthYear == null) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "请先填写出生年");
        }
        Integer year = parseBirthYear(birthYear);
        if (birthDay != null && birthMonth == null) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "填写出生日之前请先填写出生月");
        }
        if (birthMonth == null) {
            return new BirthParts(year, null, null);
        }
        if (birthMonth < 1 || birthMonth > 12) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "出生月需在 1 到 12 之间");
        }
        int maxDay = YearMonth.of(year, birthMonth).lengthOfMonth();
        if (birthDay != null && (birthDay < 1 || birthDay > maxDay)) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    "出生日需在 1 到 " + maxDay + " 之间（" + year + " 年 " + birthMonth + " 月）");
        }
        LocalDate now = LocalDate.now();
        if (birthDay == null) {
            // 只到月：今年不能晚于本月（日期精度不够时用月份做上界）
            if (year == now.getYear() && birthMonth > now.getMonthValue()) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "出生日期不能晚于今天");
            }
        } else if (LocalDate.of(year, birthMonth, birthDay).isAfter(now)) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), "出生日期不能晚于今天");
        }
        return new BirthParts(year, birthMonth, birthDay);
    }

    /** 出生日期三段（月/日可为空；全空时三项都是 null） */
    private record BirthParts(Integer birthYear, Integer birthMonth, Integer birthDay) {
    }

    /** 标签清洗：去空白、去空串、去重（保序）；去重后仍超上限即拒绝 */
    private List<String> normalizeTags(List<String> raw, String label, int max) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String tag : raw) {
            if (tag != null && !tag.isBlank()) {
                normalized.add(tag.trim());
            }
        }
        if (normalized.size() > max) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    label + "最多选择 " + max + " 项（当前 " + normalized.size() + " 项）");
        }
        return List.copyOf(normalized);
    }

    /** 自由文本清洗：去首尾空白；空串归一为 null（可清空）；超字数即拒绝 */
    private String normalizeText(String raw, String label, int max) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > max) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    label + "最多 " + max + " 字（当前 " + trimmed.length() + " 字）");
        }
        return trimmed;
    }

    /** JSON 数组 → 列表；解析失败按空处理（读路径不因脏数据崩，记 WARN 可追） */
    private List<String> parseTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = OBJECT_MAPPER.readValue(json, new TypeReference<>() {
            });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            log.warn("健康档案标签 JSON 解析失败，按空处理：{}", json);
            return List.of();
        }
    }

    /**
     * 用药列 → 条目列表，**同时兼容两种形态**：
     * <ul>
     *   <li>老字符串数组 {@code ["二甲双胍"]}（工单 02 及以前写入）⇒ 时间字段为空；</li>
     *   <li>新对象数组 {@code [{"value":"二甲双胍","startedOn":"2024-03","endedOn":null}]}。</li>
     * </ul>
     * 解析失败按空处理并记 WARN——读路径不能因一列脏 JSON 打不开档案。
     */
    private List<MedicationEntry> parseMedicationEntries(String json) {
        JsonNode array = readArray(json, "用药");
        if (array == null) {
            return List.of();
        }
        List<MedicationEntry> entries = new ArrayList<>();
        for (JsonNode node : array) {
            if (node.isTextual()) {
                // 老格式：字符串就是药名，时间未知
                if (!node.asText().isBlank()) {
                    entries.add(new MedicationEntry(node.asText().trim(), null, null));
                }
            } else if (node.isObject()) {
                String value = textOrNull(node, "value");
                if (value != null && !value.isBlank()) {
                    entries.add(new MedicationEntry(value.trim(),
                            textOrNull(node, "startedOn"), textOrNull(node, "endedOn")));
                }
            }
        }
        return List.copyOf(entries);
    }

    /** 手术列 → 条目列表，兼容老字符串数组与新对象数组（同上）。 */
    private List<SurgeryEntry> parseSurgeryEntries(String json) {
        JsonNode array = readArray(json, "手术");
        if (array == null) {
            return List.of();
        }
        List<SurgeryEntry> entries = new ArrayList<>();
        for (JsonNode node : array) {
            if (node.isTextual()) {
                if (!node.asText().isBlank()) {
                    entries.add(new SurgeryEntry(node.asText().trim(), null));
                }
            } else if (node.isObject()) {
                String value = textOrNull(node, "value");
                if (value != null && !value.isBlank()) {
                    entries.add(new SurgeryEntry(value.trim(), textOrNull(node, "occurredOn")));
                }
            }
        }
        return List.copyOf(entries);
    }

    /** 读 JSON 数组；空 / 非数组 / 坏 JSON 一律 null（调用方按空处理） */
    private JsonNode readArray(String json, String label) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(json);
            if (node != null && node.isArray()) {
                return node;
            }
            log.warn("健康档案{} JSON 不是数组，按空处理：{}", label, json);
            return null;
        } catch (Exception e) {
            log.warn("健康档案{} JSON 解析失败，按空处理：{}", label, json);
            return null;
        }
    }

    /** 取对象里的字符串字段；缺失 / null / 空白一律 null（空时间合法） */
    private String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text.isBlank() ? null : text.trim();
    }

    private String toJson(Object value) {
        try {
            return OBJECT_MAPPER.writeValueAsString(value == null ? List.of() : value);
        } catch (Exception e) {
            // 只可能是不可序列化的对象，字符串数组 / 条目记录不会走到这里
            throw new IllegalStateException("健康档案 JSON 序列化失败", e);
        }
    }
}

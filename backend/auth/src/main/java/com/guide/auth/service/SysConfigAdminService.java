package com.guide.auth.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.dto.SysConfigAdminDTO;
import com.guide.auth.entity.SysConfig;
import com.guide.auth.mapper.SysConfigMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运行时参数管理（管理端 LLM 配置页的「检索与聚合参数」面板，链路 5 参数维护）。
 *
 * <p>设计取舍：**参数项由代码侧白名单决定**（键、类型、取值范围、默认值、说明都在 {@link ParamSpec} 里），
 * 管理端只能改这些键的值——不让前端决定可以写哪些配置，避免字典表被塞进任意键、
 * 也避免「页面上有输入框但没有任何代码读它」的假配置。
 *
 * <p>写入后调 {@link SysConfigService#refresh()} 让进程内缓存立即失效，不依赖 60s TTL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysConfigAdminService {

    /** 参数类型：决定后端校验口径与前端控件 */
    public enum ParamType {
        /** 整数 */
        INT,
        /** 小数（阈值类一律 0–1） */
        DECIMAL,
        /** 布尔（true/false） */
        BOOL
    }

    /**
     * 参数分组：决定它出现在管理端哪个面板。
     * 分组只是呈现归属，写入校验一律走同一份白名单——分组不是权限边界。
     */
    public enum ParamGroup {
        /** 链路参数：检索/追问/档案上限（LLM 配置页「检索与对话参数」） */
        LINK,
        /** 敏感词处置：统计窗口与警告/禁言阈值（用户管理页「敏感词库 → 处置规则」） */
        SENSITIVE,
        /**
         * 知识库页参数：文档切分三档与父块长度上限。
         */
        KB
    }

    /**
     * 参数白名单项。
     *
     * @param range 取值范围的展示文案（bool 为空）
     */
    private record ParamSpec(String key, String label, ParamType type,
                             double min, double max, String defaultValue,
                             String range, String remark, ParamGroup group) {
    }

    private static final List<ParamSpec> SPECS = List.of(
            new ParamSpec(SysConfigService.KEY_RETRIEVE_TOP_K, "向量召回 Top-K", ParamType.INT, 1, 50,
                    String.valueOf(SysConfigService.DEFAULT_RETRIEVE_TOP_K),
                    "1–50", "pgvector 与 ES 各召回条数", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_RETRIEVE_TOP_N, "重排后 Top-N", ParamType.INT, 1, 20,
                    String.valueOf(SysConfigService.DEFAULT_RETRIEVE_TOP_N),
                    "1–20", "送入 Prompt 的切片数", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_ASK_MAX_ROUNDS, "追问轮数上限", ParamType.INT, 1, 10, "3",
                    "1–10", "超限后强制出低置信度结论", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_LOW_CONFIDENCE, "低置信度分流阈值", ParamType.DECIMAL, 0, 1, "0.5",
                    "0–1", "低于此值标记为低置信度盲区，不参与采纳率统计", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_PROFILE_TAG_MAX, "档案标签条数上限", ParamType.INT, 1, 50,
                    String.valueOf(SysConfigService.DEFAULT_PROFILE_TAG_MAX),
                    "1–50", "健康档案每类标签（既往病史/长期用药/过敏史）最多可选条数", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_PROFILE_TEXT_MAX, "档案自由文本字数上限", ParamType.INT, 1, 200,
                    String.valueOf(SysConfigService.DEFAULT_PROFILE_TEXT_MAX),
                    "1–200", "健康档案每个「其他」自由文本框最多字数", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_PROFILE_TEXT_TOTAL_MAX, "档案自由文本合计上限", ParamType.INT, 1, 600,
                    String.valueOf(SysConfigService.DEFAULT_PROFILE_TEXT_TOTAL_MAX),
                    "1–600", "健康档案三个「其他」自由文本框合计最多字数", ParamGroup.LINK),
            new ParamSpec(SysConfigService.KEY_SENSITIVE_WINDOW_MINUTES, "统计窗口（分钟）", ParamType.INT, 1, 1440, "60",
                    "1–1440", "滑动窗口：只看最近这段时间内的命中词次", ParamGroup.SENSITIVE),
            new ParamSpec(SysConfigService.KEY_SENSITIVE_BANNED_WARN, "禁止词警告阈值（词次）", ParamType.INT, 1, 1000, "10",
                    "1–1000", "窗口内禁止词命中达此值 → 警告", ParamGroup.SENSITIVE),
            new ParamSpec(SysConfigService.KEY_SENSITIVE_BANNED_MUTE, "禁止词禁言阈值（词次）", ParamType.INT, 1, 1000, "30",
                    "1–1000", "窗口内禁止词命中达此值 → 禁言；须大于警告阈值", ParamGroup.SENSITIVE),
            new ParamSpec(SysConfigService.KEY_SENSITIVE_WATCH_WARN, "观察词警告阈值（词次）", ParamType.INT, 1, 1000, "25",
                    "1–1000", "窗口内观察词命中达此值 → 警告（观察词不禁言）", ParamGroup.SENSITIVE),
            new ParamSpec(SysConfigService.KEY_SENSITIVE_MUTE_MINUTES, "禁言时长（分钟）", ParamType.INT, 1, 1440, "60",
                    "1–1440", "到期自动解除，无需人工操作", ParamGroup.SENSITIVE),
            new ParamSpec(SysConfigService.KEY_CHUNK_STRUCTURE_ENABLED, "启用结构分块", ParamType.BOOL, 0, 1,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_STRUCTURE_ENABLED),
                    "", "开启后按标题划分小节边界，父块在小节内聚合；关闭后按父块窗口连续打包", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_SEMANTIC_ENABLED, "启用语义分块", ParamType.BOOL, 0, 1,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_SEMANTIC_ENABLED),
                    "", "开启后按句间词汇重合度寻找主题断点，切完不补重叠", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_LLM_ENABLED, "启用大模型智能切块", ParamType.BOOL, 0, 1,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_LLM_ENABLED),
                    "", "开启后无标题超长正文会先调用模型给出分段边界", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_TARGET_LENGTH, "目标切片长度（字）", ParamType.INT, 50, 4000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_TARGET_LENGTH),
                    "50–4000", "递归切尽量往它靠；也是产出校验的基准（下限为其 1/4）", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_MAX_LENGTH, "递归子块最大长度（字）", ParamType.INT, 100, 8000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_MAX_LENGTH),
                    "100–8000", "超过它必走递归切；须不小于目标长度", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_RECURSIVE_OVERLAP_CHARS, "递归子块重叠长度（字）", ParamType.INT, 0, 7999,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_RECURSIVE_OVERLAP_CHARS),
                    "0–7999", "递归切分时相邻子块保留的尾部重叠字数；须小于递归子块最大长度", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_SEMANTIC_MIN_CHARS, "语义子块最小长度（字）", ParamType.INT, 80, 8000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_SEMANTIC_MIN_CHARS),
                    "80–8000", "语义分块触发与允许断句的最小字数；须不大于语义子块最大长度", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_SEMANTIC_MAX_CHARS, "语义子块最大长度（字）", ParamType.INT, 100, 8000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_SEMANTIC_MAX_CHARS),
                    "100–8000", "语义分块时单个子块的硬上限字数", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_SEMANTIC_SIMILARITY_THRESHOLD, "语义合并阈值", ParamType.DECIMAL, 0, 1,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_SEMANTIC_SIMILARITY_THRESHOLD),
                    "0–1", "当前块与下一句词汇重合度低于该值时断开语义块", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MIN_CHARS, "父块语义最小长度（字）", ParamType.INT, 120, 20000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_PARENT_SEMANTIC_MIN_CHARS),
                    "120–20000", "父块语义分块时的最小字数；须不大于父块语义最大长度", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MAX_CHARS, "父块语义最大长度（字）", ParamType.INT, 300, 20000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_PARENT_SEMANTIC_MAX_CHARS),
                    "300–20000", "父块语义分块时的最大字数", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_KB_PARENT_MAX_LENGTH, "父块最大长度（字）", ParamType.INT, 400, 20000,
                    String.valueOf(SysConfigService.DEFAULT_KB_PARENT_MAX_LENGTH),
                    "400–20000", "聚合父块的最大字数，超过则拆分为多个父块窗口", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_PARENT_OVERLAP_CHARS, "父块重叠长度（字）", ParamType.INT, 0, 19999,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_PARENT_OVERLAP_CHARS),
                    "0–19999", "超长正文父块递归切分时保留的重叠字数；须小于父块最大长度", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_MODEL_MIN_LENGTH, "模型切触发长度（字）", ParamType.INT, 200, 20000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_MODEL_MIN_LENGTH),
                    "200–20000", "无标题的连续文本达到它才调模型切；须不小于上限", ParamGroup.KB),
            new ParamSpec(SysConfigService.KEY_CHUNK_LLM_MAX_CHARS, "智能切块输入长度（字）", ParamType.INT, 300, 50000,
                    String.valueOf(SysConfigService.DEFAULT_CHUNK_LLM_MAX_CHARS),
                    "300–50000", "单次送给智能切块模型的最大字符数，超过先递归预拆", ParamGroup.KB));

    /** 校验通过、待写入的一项（校验阶段产出，写入阶段消费） */
    private record Resolved(ParamSpec spec, String value) {
    }

    private static final Map<String, ParamSpec> SPEC_MAP = buildSpecMap();

    private final SysConfigMapper sysConfigMapper;
    private final SysConfigService sysConfigService;

    /**
     * 指定分组的受管参数（白名单顺序即页面顺序），值缺失时回落到代码侧默认值。
     * 分组决定它出现在哪个面板，不影响写入校验——校验一律走全量白名单。
     */
    public List<SysConfigAdminDTO.ParamVO> listParams(ParamGroup group) {
        List<SysConfigAdminDTO.ParamVO> result = new ArrayList<>();
        for (ParamSpec spec : SPECS) {
            if (group != null && spec.group() != group) {
                continue;
            }
            SysConfigAdminDTO.ParamVO vo = new SysConfigAdminDTO.ParamVO();
            vo.setKey(spec.key());
            vo.setLabel(spec.label());
            vo.setValue(sysConfigService.get(spec.key(), spec.defaultValue()));
            vo.setDefaultValue(spec.defaultValue());
            vo.setType(spec.type().name().toLowerCase());
            vo.setRange(spec.range());
            vo.setRemark(spec.remark());
            result.add(vo);
        }
        return result;
    }

    /**
     * 批量保存：**先全量校验、再统一写入**，最后失效缓存。
     *
     * <p>为什么不是「边校验边写 + 事务回滚」：分两步走让「有一项非法则一项都不落库」成为
     * 校验阶段的自然结果，不依赖回滚；也让 {@link SysConfigService#refresh()} 一定发生在
     * 所有写操作之后——否则清缓存可能先于提交，别的线程会在窗口期用旧值把缓存重新填上。
     */
    public void updateParams(List<SysConfigAdminDTO.ParamItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<Resolved> resolved = new ArrayList<>(items.size());
        for (SysConfigAdminDTO.ParamItem item : items) {
            ParamSpec spec = SPEC_MAP.get(item.getKey());
            if (spec == null) {
                throw new BizException(ErrorCode.CONFIG_KEY_UNKNOWN.getCode(),
                        "不支持的配置项：" + item.getKey());
            }
            resolved.add(new Resolved(spec, normalize(spec, item.getValue())));
        }
        checkSensitiveThresholds(resolved);
        checkChunkLengths(resolved);
        for (Resolved item : resolved) {
            // 原值取自本次 selectOne（不走 SysConfigService 的缓存，否则日志可能把新值当旧值打出来）
            String before = upsert(item.spec(), item.value());
            log.info("运行时参数更新：{} {} → {}（默认 {}）", item.spec().key(),
                    before == null ? "(未设置)" : before, item.value(), item.spec().defaultValue());
        }
        sysConfigService.refresh();
    }

    /**
     * 跨项校验：禁止词的禁言阈值必须**大于**警告阈值。
     *
     * <p>为什么必须拦：两个阈值是分开的输入框，配成「禁言 ≤ 警告」时不会报任何错——
     * 判定顺序是「先看禁言线」，于是警告这一档**永远不会触发**，页面上却一切正常。
     * 这类静默失效只能靠校验挡住。
     *
     * <p>只在本次提交涉及这两个键时才校验：否则保存一个无关参数会因历史配置被拒，让人摸不着头脑。
     */
    private void checkSensitiveThresholds(List<Resolved> resolved) {
        boolean touched = resolved.stream().anyMatch(item ->
                SysConfigService.KEY_SENSITIVE_BANNED_WARN.equals(item.spec().key())
                        || SysConfigService.KEY_SENSITIVE_BANNED_MUTE.equals(item.spec().key()));
        if (!touched) {
            return;
        }
        int warn = effectiveInt(resolved, SysConfigService.KEY_SENSITIVE_BANNED_WARN);
        int mute = effectiveInt(resolved, SysConfigService.KEY_SENSITIVE_BANNED_MUTE);
        if (mute <= warn) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    "禁止词禁言阈值（" + mute + "）必须大于警告阈值（" + warn + "），否则警告永远不会触发");
        }
    }

    /**
     * 跨项校验：切分长度必须**层层不降**（目标 ≤ 上限 ≤ 模型切触发）。
     *
     * <p>与敏感词阈值同一类问题：三个数配反了不会报任何错，只会让某一层的条件永远不成立——
     * 上限 < 目标时「尽量靠近目标」与「不得超过上限」直接打架；模型触发 < 上限时，
     * 模型切会给「本来就该被机械切掉」的文本花冤枉钱。
     *
     * <p>同样只在本次提交涉及这三个键时才校验。
     */
    private void checkChunkLengths(List<Resolved> resolved) {
        boolean touchedCore = resolved.stream().anyMatch(item ->
                SysConfigService.KEY_CHUNK_TARGET_LENGTH.equals(item.spec().key())
                        || SysConfigService.KEY_CHUNK_MAX_LENGTH.equals(item.spec().key())
                        || SysConfigService.KEY_CHUNK_MODEL_MIN_LENGTH.equals(item.spec().key()));
        if (touchedCore) {
            int target = effectiveInt(resolved, SysConfigService.KEY_CHUNK_TARGET_LENGTH);
            int max = effectiveInt(resolved, SysConfigService.KEY_CHUNK_MAX_LENGTH);
            int modelMin = effectiveInt(resolved, SysConfigService.KEY_CHUNK_MODEL_MIN_LENGTH);
            if (max < target) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "递归子块最大长度（" + max + "）不能小于目标切片长度（" + target + "）");
            }
            if (modelMin < max) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "模型切触发长度（" + modelMin + "）不能小于递归子块最大长度（" + max + "），否则模型切会给本该机械切掉的文本花钱");
            }
        }
        boolean touchedOverlap = resolved.stream().anyMatch(item ->
                SysConfigService.KEY_CHUNK_RECURSIVE_OVERLAP_CHARS.equals(item.spec().key())
                        || SysConfigService.KEY_CHUNK_MAX_LENGTH.equals(item.spec().key()));
        if (touchedOverlap) {
            int max = effectiveInt(resolved, SysConfigService.KEY_CHUNK_MAX_LENGTH);
            int overlap = effectiveInt(resolved, SysConfigService.KEY_CHUNK_RECURSIVE_OVERLAP_CHARS);
            if (overlap >= max) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "递归子块重叠长度（" + overlap + "）必须小于递归子块最大长度（" + max + "）");
            }
        }
        boolean touchedSemantic = resolved.stream().anyMatch(item ->
                SysConfigService.KEY_CHUNK_SEMANTIC_MIN_CHARS.equals(item.spec().key())
                        || SysConfigService.KEY_CHUNK_SEMANTIC_MAX_CHARS.equals(item.spec().key()));
        if (touchedSemantic) {
            int min = effectiveInt(resolved, SysConfigService.KEY_CHUNK_SEMANTIC_MIN_CHARS);
            int max = effectiveInt(resolved, SysConfigService.KEY_CHUNK_SEMANTIC_MAX_CHARS);
            if (min > max) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "语义子块最小长度（" + min + "）不能大于语义子块最大长度（" + max + "）");
            }
        }
        boolean touchedParentSemantic = resolved.stream().anyMatch(item ->
                SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MIN_CHARS.equals(item.spec().key())
                        || SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MAX_CHARS.equals(item.spec().key()));
        if (touchedParentSemantic) {
            int min = effectiveInt(resolved, SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MIN_CHARS);
            int max = effectiveInt(resolved, SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MAX_CHARS);
            if (min > max) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "父块语义最小长度（" + min + "）不能大于父块语义最大长度（" + max + "）");
            }
        }
        boolean touchedParentOverlap = resolved.stream().anyMatch(item ->
                SysConfigService.KEY_CHUNK_PARENT_OVERLAP_CHARS.equals(item.spec().key())
                        || SysConfigService.KEY_KB_PARENT_MAX_LENGTH.equals(item.spec().key()));
        if (touchedParentOverlap) {
            int parentMax = effectiveInt(resolved, SysConfigService.KEY_KB_PARENT_MAX_LENGTH);
            int parentOverlap = effectiveInt(resolved, SysConfigService.KEY_CHUNK_PARENT_OVERLAP_CHARS);
            if (parentOverlap >= parentMax) {
                throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                        "父块重叠长度（" + parentOverlap + "）必须小于父块最大长度（" + parentMax + "）");
            }
        }
    }

    /** 本次提交里改了就用新值，没改就用当前生效值（读缓存，与运行时判定同源） */
    private int effectiveInt(List<Resolved> resolved, String key) {
        for (Resolved item : resolved) {
            if (item.spec().key().equals(key)) {
                return Integer.parseInt(item.value());
            }
        }
        return sysConfigService.getInt(key, Integer.parseInt(SPEC_MAP.get(key).defaultValue()));
    }

    /** 按类型解析并做范围校验，返回规范化后的存储值 */
    private String normalize(ParamSpec spec, String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.PARAM_INVALID.getCode(), spec.label() + " 不能为空");
        }
        String text = raw.trim();
        switch (spec.type()) {
            case INT -> {
                int value;
                try {
                    value = Integer.parseInt(text);
                } catch (NumberFormatException e) {
                    throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                            spec.label() + " 需为整数（" + spec.range() + "）");
                }
                if (value < spec.min() || value > spec.max()) {
                    throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                            spec.label() + " 需在 " + spec.range() + " 之间");
                }
                return String.valueOf(value);
            }
            case DECIMAL -> {
                double value;
                try {
                    value = Double.parseDouble(text);
                } catch (NumberFormatException e) {
                    throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                            spec.label() + " 需为小数（" + spec.range() + "）");
                }
                if (Double.isNaN(value) || value < spec.min() || value > spec.max()) {
                    throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                            spec.label() + " 需在 " + spec.range() + " 之间");
                }
                return String.valueOf(value);
            }
            case BOOL -> {
                if (!"true".equalsIgnoreCase(text) && !"false".equalsIgnoreCase(text)) {
                    throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                            spec.label() + " 只接受 true / false");
                }
                return text.toLowerCase();
            }
            default -> throw new BizException(ErrorCode.PARAM_INVALID.getCode(),
                    "未知的参数类型：" + spec.type());
        }
    }

    /**
     * 存在则更新值与其说明，不存在则插入（键唯一，靠 uk_cfg_key 兜底）。
     *
     * @return 原值；原先没有该行时返回 null
     */
    private String upsert(ParamSpec spec, String value) {
        SysConfig existing = sysConfigMapper.selectOne(Wrappers.<SysConfig>lambdaQuery()
                .eq(SysConfig::getConfigKey, spec.key()).last("LIMIT 1"));
        if (existing == null) {
            SysConfig entity = new SysConfig();
            entity.setConfigKey(spec.key());
            entity.setConfigValue(value);
            entity.setRemark(spec.remark());
            sysConfigMapper.insert(entity);
            return null;
        }
        String before = existing.getConfigValue();
        existing.setConfigValue(value);
        existing.setRemark(spec.remark());
        sysConfigMapper.updateById(existing);
        return before;
    }

    private static Map<String, ParamSpec> buildSpecMap() {
        Map<String, ParamSpec> map = new LinkedHashMap<>();
        for (ParamSpec spec : SPECS) {
            map.put(spec.key(), spec);
        }
        return Map.copyOf(map);
    }
}

package com.guide.memory.support;

import com.guide.memory.dto.MemoryReconcileResult.ProfileAdd;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateRelation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 档案候选 add 的纯函数校验：白名单、患者原话溯源、置信度、长度、发生月份、否定句、关系兜底与去重。
 */
class CandidateValidatorTest {

    private static final YearMonth NOW = YearMonth.of(2026, 11);
    private static final double MIN = 0.6;
    private static final String DIALOGUE =
            "患者：我对青霉素过敏，我长期吃二甲双胍，做过阑尾切除术，做过胆囊切除术，做过胃部手术，做过疝气手术，青霉素过敏很多年了";

    @Test
    @DisplayName("三类合法候选都保留，值与原话去首尾空白，月份空 = 未填")
    void keepsValidCandidates() {
        List<ProfileAdd> kept = CandidateValidator.validAdds(List.of(
                add(CandidateField.ALLERGY, " 青霉素 ", CandidateRelation.NEW, null, "我对青霉素过敏", "0.9"),
                add(CandidateField.MEDICATION, "二甲双胍", CandidateRelation.SUPPLEMENT, "2024-03", "我长期吃二甲双胍", "0.8"),
                add(CandidateField.SURGERY, "阑尾切除术", CandidateRelation.CONFLICT, "2023-10", "做过阑尾切除术", "0.95")
        ), MIN, DIALOGUE, false, NOW);

        assertThat(kept).extracting(ProfileAdd::field)
                .containsExactly(CandidateField.ALLERGY, CandidateField.MEDICATION, CandidateField.SURGERY);
        assertThat(kept).extracting(ProfileAdd::value)
                .containsExactly("青霉素", "二甲双胍", "阑尾切除术");
        assertThat(kept.get(0).occurredOn()).isNull();
        assertThat(kept.get(1).occurredOn()).isEqualTo("2024-03");
        assertThat(kept.get(1).relation()).isEqualTo(CandidateRelation.SUPPLEMENT);
    }

    @Test
    @DisplayName("空档案强制归 new；非空档案缺 relation 直接跳过（绝不降级成 new）")
    void enforcesRelationRules() {
        List<ProfileAdd> whenEmpty = CandidateValidator.validAdds(List.of(
                add(CandidateField.ALLERGY, "青霉素", null, null, "我对青霉素过敏", "0.9")
        ), MIN, DIALOGUE, true, NOW);
        assertThat(whenEmpty).hasSize(1);
        assertThat(whenEmpty.get(0).relation()).isEqualTo(CandidateRelation.NEW);

        List<ProfileAdd> whenNonEmpty = CandidateValidator.validAdds(List.of(
                add(CandidateField.ALLERGY, "青霉素", null, null, "我对青霉素过敏", "0.9")
        ), MIN, DIALOGUE, false, NOW);
        assertThat(whenNonEmpty).isEmpty();
    }

    @Test
    @DisplayName("缺字段 / 缺原话 / 原话不在患者发言 / 置信度不足 / 值超长：一律丢弃")
    void dropsInvalidInputs() {
        String mixed = "患者：我对青霉素过敏\n助手：您做过阑尾切除术吗？";
        List<ProfileAdd> kept = CandidateValidator.validAdds(List.of(
                add(null, "青霉素", CandidateRelation.NEW, null, "我对青霉素过敏", "0.9"),
                add(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW, null, "", "0.9"),
                add(CandidateField.SURGERY, "阑尾切除术", CandidateRelation.NEW, null, "您做过阑尾切除术吗？", "0.9"),
                add(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW, null, "我对青霉素过敏", "0.59"),
                add(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW, null, "我对青霉素过敏", null),
                add(CandidateField.SURGERY, "手".repeat(61), CandidateRelation.NEW, null, "我对青霉素过敏", "0.9")
        ), MIN, mixed, true, NOW);

        assertThat(kept).isEmpty();
    }

    @Test
    @DisplayName("发生月份：合法 YYYY-MM 保留；格式非法或未来月份丢弃")
    void validatesOccurredOn() {
        List<ProfileAdd> kept = CandidateValidator.validAdds(List.of(
                add(CandidateField.SURGERY, "阑尾切除术", CandidateRelation.NEW, "2023-10", "做过阑尾切除术", "0.9"),
                add(CandidateField.SURGERY, "胆囊切除术", CandidateRelation.NEW, "2023-1", "做过胆囊切除术", "0.9"),
                add(CandidateField.SURGERY, "胃部手术", CandidateRelation.NEW, "2023-13", "做过胃部手术", "0.9"),
                add(CandidateField.SURGERY, "疝气手术", CandidateRelation.NEW, "2026-12", "做过疝气手术", "0.9")
        ), MIN, DIALOGUE, true, NOW);

        assertThat(kept).extracting(ProfileAdd::value).containsExactly("阑尾切除术");
    }

    @Test
    @DisplayName("否定句：原话里值紧邻否定词时丢弃（「我没有青霉素过敏」不是过敏）")
    void dropsNegatedCandidate() {
        String negDialogue = "患者：我没有青霉素过敏，我没做过阑尾切除术";
        List<ProfileAdd> kept = CandidateValidator.validAdds(List.of(
                add(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW, null, "我没有青霉素过敏", "0.9"),
                add(CandidateField.SURGERY, "阑尾切除术", CandidateRelation.NEW, null, "我没做过阑尾切除术", "0.9")
        ), MIN, negDialogue, true, NOW);

        assertThat(kept).isEmpty();
    }

    @Test
    @DisplayName("同一次模型输出里重复的 (field,value) 只留第一条")
    void deduplicatesByFieldAndValue() {
        List<ProfileAdd> kept = CandidateValidator.validAdds(List.of(
                add(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW, null, "我对青霉素过敏", "0.9"),
                add(CandidateField.ALLERGY, "青霉素", CandidateRelation.NEW, null, "青霉素过敏很多年了", "0.8")
        ), MIN, DIALOGUE, true, NOW);

        assertThat(kept).hasSize(1);
        assertThat(kept.get(0).quote()).isEqualTo("我对青霉素过敏");
    }

    private ProfileAdd add(CandidateField field, String value, CandidateRelation relation,
                           String occurredOn, String quote, String confidence) {
        return new ProfileAdd(field, value, relation, occurredOn, null, quote,
                confidence == null ? null : new BigDecimal(confidence));
    }
}

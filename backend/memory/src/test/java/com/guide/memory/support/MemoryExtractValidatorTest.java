package com.guide.memory.support;

import com.guide.memory.dto.MemoryReconcileResult.MemoryAdd;
import com.guide.memory.enums.MemoryType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 单次对账记忆侧与公共防线的纯函数单测：不 mock 模型、不碰数据库。
 */
class MemoryExtractValidatorTest {

    private static final double MIN = 0.6;
    private static final BigDecimal OK = new BigDecimal("0.9");
    private static final String DIALOGUE = "患者：我希望你讲慢一点，叫我老王就行\n助手：好的，我讲慢一些";

    @Test
    @DisplayName("合法偏好与背景 add 都保留：带患者原话、置信度达标")
    void keepsValidAdds() {
        String dialogue = "患者：我希望你讲慢一点，我有2型糖尿病，我一直上夜班\n助手：好的";
        List<MemoryAdd> kept = MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "讲慢一点", "我希望你讲慢一点", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "我有2型糖尿病", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_OTHER, "生活", "长期夜班", "我一直上夜班", OK, null)
        ), MIN, dialogue);

        assertThat(kept).extracting(MemoryAdd::value).containsExactly("讲慢一点", "2型糖尿病", "长期夜班");
        assertThat(kept).extracting(MemoryAdd::type)
                .containsExactly(MemoryType.PREFERENCE, MemoryType.BACKGROUND_HEALTH, MemoryType.BACKGROUND_OTHER);
    }

    @Test
    @DisplayName("偏好允许改写表述，但原话必须出自患者发言；助手提问不算患者发言")
    void preferenceAllowsParaphraseButRejectsAssistantQuote() {
        String dialogue = "患者：你讲话不要太慢了\n助手：好的，请问您对海鲜过敏吗？";

        List<MemoryAdd> kept = MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.PREFERENCE, "语速", "语速要慢", "你讲话不要太慢了", OK, null),
                new MemoryAdd(MemoryType.PREFERENCE, "提问", "海鲜", "请问您对海鲜过敏吗？", OK, null)
        ), MIN, dialogue);

        assertThat(kept).extracting(MemoryAdd::value).containsExactly("语速要慢");
    }

    @Test
    @DisplayName("extractPatientDialogue 仅提取患者行；无角色前缀视为纯患者文本")
    void extractsOnlyPatientLines() {
        assertThat(MemoryExtractValidator.extractPatientDialogue("患者：我头晕\n补充说明\n助手：多久了\n患者：三天了"))
                .isEqualTo("我头晕\n补充说明\n三天了");
        assertThat(MemoryExtractValidator.extractPatientDialogue("纯文本患者发言"))
                .isEqualTo("纯文本患者发言");
        assertThat(MemoryExtractValidator.quoteInPatientDialogue("多久了", "患者：我头晕\n助手：多久了"))
                .isFalse();
        assertThat(MemoryExtractValidator.quoteInPatientDialogue("我头晕", "患者：我头晕\n助手：多久了"))
                .isTrue();
    }

    @Test
    @DisplayName("isPureQuestion 拦截反问/疑问句，放行明确否认或停药陈述")
    void pureQuestionGuard() {
        assertThat(MemoryExtractValidator.isPureQuestion("我是不是对海鲜过敏？")).isTrue();
        assertThat(MemoryExtractValidator.isPureQuestion("我之前做过心脏手术吗")).isTrue();
        assertThat(MemoryExtractValidator.isPureQuestion("我对海鲜过不过敏")).isTrue();
        assertThat(MemoryExtractValidator.isPureQuestion("我吃没吃过二甲双胍")).isTrue();

        assertThat(MemoryExtractValidator.isPureQuestion("我对海鲜不过敏")).isFalse();
        assertThat(MemoryExtractValidator.isPureQuestion("我没有做过心脏手术，你是不是记错了")).isFalse();
        assertThat(MemoryExtractValidator.isPureQuestion("二甲双胍我已经停了")).isFalse();
    }

    @Test
    @DisplayName("对话原文为空、缺原话、置信度不足或字段超长：一律丢弃")
    void dropsMissingOrInvalidFields() {
        assertThat(MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "讲慢一点", "我希望你讲慢一点", OK, null)
        ), MIN, null)).isEmpty();

        assertThat(MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "讲慢一点", "  ", OK, null),
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "讲慢一点", "我希望你讲慢一点", new BigDecimal("0.59"), null),
                new MemoryAdd(MemoryType.PREFERENCE, "这是一个超过八个字的键", "讲慢一点", "我希望你讲慢一点", OK, null),
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "一".repeat(61), "我希望你讲慢一点", OK, null)
        ), MIN, DIALOGUE)).isEmpty();
    }

    @Test
    @DisplayName("否定句、无稳定标记推断、本次主诉与档案事实关键字：从背景中拦截")
    void dropsNegationInferenceComplaintAndProfileFactsFromBackground() {
        String dialogue = "患者：我没有糖尿病，每天吃二甲双胍两片，今天胸口有点闷，我对青霉素过敏，做过阑尾切除术，我有慢性头痛";
        List<MemoryAdd> kept = MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "慢病", "糖尿病", "我没有糖尿病", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病", "每天吃二甲双胍两片", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "症状", "胸闷", "今天胸口有点闷", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "过敏", "青霉素", "我对青霉素过敏", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "手术", "阑尾切除术", "做过阑尾切除术", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "用药", "二甲双胍", "每天吃二甲双胍两片", OK, null),
                new MemoryAdd(MemoryType.BACKGROUND_HEALTH, "慢病", "慢性头痛", "我有慢性头痛", OK, null)
        ), MIN, dialogue);

        assertThat(kept).extracting(MemoryAdd::value).containsExactly("慢性头痛");
    }

    @Test
    @DisplayName("同批去重与检索扩展文本清理")
    void dedupesWithinBatchAndCleansRetrievalText() {
        List<MemoryAdd> kept = MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "讲慢一点", "我希望讲慢一点", OK, null),
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "讲慢一点", "讲慢一点吧", OK, null)
        ), MIN, "患者：我希望讲慢一点，讲慢一点吧");
        assertThat(kept).hasSize(1);

        assertThat(MemoryExtractValidator.cleanRetrievalText("   ")).isNull();
        assertThat(MemoryExtractValidator.cleanRetrievalText("无")).isNull();
        assertThat(MemoryExtractValidator.cleanRetrievalText("糖")).isNull();
        assertThat(MemoryExtractValidator.cleanRetrievalText(
                "长".repeat(MemoryExtractValidator.MAX_RETRIEVAL_TEXT_LENGTH + 1))).isNull();
        assertThat(MemoryExtractValidator.cleanRetrievalText("  血糖高  ")).isEqualTo("血糖高");
    }

    @Test
    @DisplayName("负向/避雷类沟通偏好：直接保留或正向改写均可通过 preference add 校验")
    void allowsNegativePreferenceConstraints() {
        String dialogue = "患者：我不喜欢语速慢点，别用太多专业术语\n助手：好的，我会调整";
        List<MemoryAdd> kept = MemoryExtractValidator.validAdds(List.of(
                new MemoryAdd(MemoryType.PREFERENCE, "语速", "不喜欢语速慢点", "我不喜欢语速慢点", OK, null),
                new MemoryAdd(MemoryType.PREFERENCE, "回答方式", "语速不要太慢", "我不喜欢语速慢点", OK, null),
                new MemoryAdd(MemoryType.PREFERENCE, "表达", "少用专业术语", "别用太多专业术语", OK, null)
        ), MIN, dialogue);

        assertThat(kept).extracting(MemoryAdd::value)
                .containsExactly("不喜欢语速慢点", "语速不要太慢", "少用专业术语");
    }
}

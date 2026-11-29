package com.guide.memory.support;

import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 字面预去重的纯逻辑：生产（{@code MemoryExtractionService}）与评估（{@code MemoryGoldSetEvalTest}）
 * 共用同一个函数，这里钉住它的三类行为。
 *
 * <p><b>为什么单独钉</b>：这层只挡「同一句话被说两遍」的字面重复，与 P2 的语义判重是两层防线。
 * 两层若口径漂移，P2 的 item 序号会错位（去重后的列表才是编号依据），表现为改错行或漏写。
 */
class MemoryDraftDeduperTest {

    @Test
    @DisplayName("与生效旧偏好全等：丢弃草稿，不进待判清单")
    void preferenceEqualToOldMemoryIsDropped() {
        PreferenceDraft draft = pref("回答方式", "讲慢一点");

        MemoryDraftDeduper.Outcome<PreferenceDraft> outcome = MemoryDraftDeduper.dedupePreferences(
                List.of(row(MemoryType.PREFERENCE, "回答方式", "讲慢一点")), List.of(draft));

        assertThat(outcome.kept()).isEmpty();
        assertThat(outcome.dropped()).containsExactly(draft);
    }

    @Test
    @DisplayName("同批两条偏好完全相同：只留第一条，第二条丢弃")
    void sameBatchDuplicatePreferenceKeepsFirst() {
        PreferenceDraft first = pref("称呼", "叫我老王");
        PreferenceDraft second = pref("称呼", "叫我老王");

        MemoryDraftDeduper.Outcome<PreferenceDraft> outcome = MemoryDraftDeduper.dedupePreferences(
                List.of(), List.of(first, second));

        assertThat(outcome.kept()).containsExactly(first);
        assertThat(outcome.dropped()).containsExactly(second);
    }

    @Test
    @DisplayName("背景的 type 参与键：同 key/value 但 health 与 other 视为不同事实")
    void backgroundTypeParticipatesInKey() {
        Memory healthRow = row(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病");
        BackgroundDraft other = background("慢病", "2型糖尿病", "other");

        MemoryDraftDeduper.Outcome<BackgroundDraft> differentType = MemoryDraftDeduper.dedupeBackgrounds(
                List.of(healthRow), List.of(other));
        assertThat(differentType.kept()).containsExactly(other);
        assertThat(differentType.dropped()).isEmpty();

        BackgroundDraft health = background("慢病", "2型糖尿病", "health");
        MemoryDraftDeduper.Outcome<BackgroundDraft> sameType = MemoryDraftDeduper.dedupeBackgrounds(
                List.of(healthRow), List.of(health));
        assertThat(sameType.kept()).isEmpty();
        assertThat(sameType.dropped()).containsExactly(health);
    }

    @Test
    @DisplayName("偏好与背景互不影响：旧偏好不挡背景草稿，旧背景也不挡偏好草稿")
    void preferencesAndBackgroundsDoNotInterfere() {
        BackgroundDraft background = background("慢病", "2型糖尿病", "health");
        MemoryDraftDeduper.Outcome<BackgroundDraft> backgroundOutcome =
                MemoryDraftDeduper.dedupeBackgrounds(
                        List.of(row(MemoryType.PREFERENCE, "慢病", "2型糖尿病")), List.of(background));
        assertThat(backgroundOutcome.kept()).containsExactly(background);

        PreferenceDraft preference = pref("慢病", "2型糖尿病");
        MemoryDraftDeduper.Outcome<PreferenceDraft> preferenceOutcome =
                MemoryDraftDeduper.dedupePreferences(
                        List.of(row(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病")),
                        List.of(preference));
        assertThat(preferenceOutcome.kept()).containsExactly(preference);
    }

    private PreferenceDraft pref(String key, String value) {
        return new PreferenceDraft(key, value, "我希望你讲慢一点", new BigDecimal("0.9"));
    }

    private BackgroundDraft background(String key, String value, String type) {
        return new BackgroundDraft(key, value, type, "我有2型糖尿病", new BigDecimal("0.9"), null);
    }

    private Memory row(MemoryType type, String key, String value) {
        Memory memory = new Memory();
        memory.setType(type);
        memory.setMkey(key);
        memory.setMvalue(value);
        return memory;
    }
}

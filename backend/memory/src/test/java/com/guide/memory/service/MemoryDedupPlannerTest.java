package com.guide.memory.service;

import com.guide.memory.dto.MemoryExtractionResult.BackgroundDraft;
import com.guide.memory.dto.MemoryExtractionResult.PreferenceDraft;
import com.guide.memory.entity.Memory;
import com.guide.memory.enums.MemoryDedupAction;
import com.guide.memory.enums.MemoryStatus;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.service.MemoryExtractor.DedupDecision;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 判重分派的纯逻辑：给定「模型给的 item / action / target」与「送进提示词的旧记忆清单」，
 * 决定改哪一条、插哪几条、跳哪几条。
 *
 * <p><b>为什么单独钉</b>：{@code item} 是**待判总清单**（偏好在前、背景在后）里的序号，
 * {@code target} 是**同一份生效旧记忆清单**里的序号；它到具体记忆行之间隔着
 * 「序号 → 位置 → 类型是否一致 → 行是否还生效 → 同批是否重复指向」几道换算。
 * 这一段算错的表现是**改错了别人的记忆**，而患者只会看到自己的一条偏好莫名其妙变了。
 *
 * <p><b>失败一律跳过</b>：序号越界、跨组、目标失效、同批重复、没有结论——
 * 都不降级为新增（spec「失败与冲突一律不写」）。
 *
 * <p>零 mock：不碰模型、不碰数据库，只吃草稿、结论与行对象。
 */
class MemoryDedupPlannerTest {

    @Test
    @DisplayName("action=new：进新增，不碰任何旧行")
    void newDecisionGoesToInsert() {
        PreferenceDraft draft = pref("语速要慢");
        List<DedupDecision> decisions = List.of(decision(1, MemoryDedupAction.NEW, null));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(draft), 0, decisions,
                        List.of(row("m1", preference("讲慢一点"))));

        assertThat(plan.updates()).isEmpty();
        assertThat(plan.news()).containsExactly(draft);
    }

    @Test
    @DisplayName("没有该条的结论（模型漏回 / 单条非法被解析层丢弃）：跳过，不补 new")
    void missingDecisionIsSkipped() {
        PreferenceDraft draft = pref("语速要慢");

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(draft), 0, List.of(),
                        List.of(row("m1", preference("讲慢一点"))));

        assertThat(plan.updates()).isEmpty();
        assertThat(plan.news()).isEmpty();
    }

    @Test
    @DisplayName("action=skip：零写入（值没变就不该刷新观察时间，否则这条会无理由跳到列表最前）")
    void skipDecisionWritesNothing() {
        PreferenceDraft draft = pref("讲慢一点");
        List<DedupDecision> decisions = List.of(decision(1, MemoryDedupAction.SKIP, null));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(draft), 0, decisions,
                        List.of(row("m1", preference("讲慢一点"))));

        assertThat(plan.updates()).isEmpty();
        assertThat(plan.news()).isEmpty();
    }

    @Test
    @DisplayName("action=update + target 指到偏好行：原地改那一行（序号从 1 起）")
    void updateResolvesTarget() {
        Memory first = row("m1", preference("讲慢一点"));
        Memory second = row("m2", preference("别用专业词"));
        PreferenceDraft draft = pref("语速要慢");
        List<DedupDecision> decisions = List.of(decision(1, MemoryDedupAction.UPDATE, 2));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(draft), 0, decisions, List.of(first, second));

        assertThat(plan.news()).isEmpty();
        assertThat(plan.updates()).hasSize(1);
        assertThat(plan.updates().get(0).row().getId()).isEqualTo("m2");
        assertThat(plan.updates().get(0).draft()).isSameAs(draft);
    }

    @Test
    @DisplayName("target 越界 / 为空：跳过，不降级为新增")
    void unresolvableTargetIsSkipped() {
        List<DedupDecision> decisions = List.of(
                decision(1, MemoryDedupAction.UPDATE, 9),
                decision(2, MemoryDedupAction.UPDATE, null));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan = MemoryDedupPlanner.plan(
                List.of(pref("甲"), pref("乙")), 0, decisions,
                List.of(row("m1", preference("讲慢一点"))));

        assertThat(plan.updates()).isEmpty();
        assertThat(plan.news()).isEmpty();
    }

    @Test
    @DisplayName("target 指向背景行：跨组 ⇒ 跳过（偏好是「怎么回答我」，背景是「我是谁」）")
    void crossGroupTargetIsSkipped() {
        PreferenceDraft draft = pref("语速要慢");
        List<DedupDecision> decisions = List.of(decision(1, MemoryDedupAction.UPDATE, 1));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(draft), 0, decisions,
                        List.of(row("b1", background("2型糖尿病"))));

        assertThat(plan.updates()).isEmpty();
        assertThat(plan.news()).isEmpty();
    }

    @Test
    @DisplayName("target 行已失效：跳过，不覆盖、不复活")
    void expiredTargetIsSkipped() {
        Memory expired = row("m1", preference("讲慢一点"));
        expired.setStatus(MemoryStatus.EXPIRED);
        List<DedupDecision> decisions = List.of(decision(1, MemoryDedupAction.UPDATE, 1));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(pref("语速要慢")), 0, decisions, List.of(expired));

        assertThat(plan.updates()).isEmpty();
        assertThat(plan.news()).isEmpty();
    }

    @Test
    @DisplayName("同批两条指向同一行：只改第一条，第二条跳过（不新增）")
    void secondUpdateOnSameRowIsSkipped() {
        Memory only = row("m1", preference("讲慢一点"));
        PreferenceDraft first = pref("甲");
        PreferenceDraft second = pref("乙");
        List<DedupDecision> decisions = List.of(
                decision(1, MemoryDedupAction.UPDATE, 1),
                decision(2, MemoryDedupAction.UPDATE, 1));

        MemoryDedupPlanner.Plan<PreferenceDraft> plan =
                MemoryDedupPlanner.plan(List.of(first, second), 0, decisions, List.of(only));

        assertThat(plan.updates()).hasSize(1);
        assertThat(plan.updates().get(0).draft()).isSameAs(first);
        assertThat(plan.news()).isEmpty();
    }

    @Test
    @DisplayName("背景组按总清单序号定位：itemOffset = 偏好条数，item 3 对应背景草稿第 1 条")
    void backgroundUsesCombinedItemOffset() {
        Memory old = row("b1", background("2型糖尿病"));
        BackgroundDraft first = backgroundDraft("2型糖尿病，控制良好");
        BackgroundDraft second = backgroundDraft("长期夜班");
        List<DedupDecision> decisions = List.of(
                decision(3, MemoryDedupAction.UPDATE, 1),
                decision(4, MemoryDedupAction.NEW, null));

        MemoryDedupPlanner.Plan<BackgroundDraft> plan =
                MemoryDedupPlanner.plan(List.of(first, second), 2, decisions, List.of(old));

        assertThat(plan.updates()).hasSize(1);
        assertThat(plan.updates().get(0).row().getId()).isEqualTo("b1");
        assertThat(plan.news()).containsExactly(second);
    }

    @Test
    @DisplayName("旧清单为空 / 为空草稿 / 无结论：安全返回空计划")
    void emptyInputs() {
        assertThat(MemoryDedupPlanner.plan(null, 0, null, null).news()).isEmpty();
        assertThat(MemoryDedupPlanner.plan(List.of(), 0, List.of(), List.of()).updates()).isEmpty();
        assertThat(MemoryDedupPlanner.plan(
                List.of(pref("慢点")), 0, List.of(), List.of()).news()).isEmpty();
    }

    private DedupDecision decision(int item, MemoryDedupAction action, Integer target) {
        return new DedupDecision(item, action, target);
    }

    private PreferenceDraft pref(String value) {
        return new PreferenceDraft("语速", value, "我希望你讲慢一点", new BigDecimal("0.9"));
    }

    private BackgroundDraft backgroundDraft(String value) {
        return new BackgroundDraft("慢病", value, "health", "我有2型糖尿病，控制良好",
                new BigDecimal("0.9"), null);
    }

    private Memory preference(String value) {
        return memory(MemoryType.PREFERENCE, "回答方式", value);
    }

    private Memory background(String value) {
        return memory(MemoryType.BACKGROUND_HEALTH, "慢病", value);
    }

    private Memory memory(MemoryType type, String key, String value) {
        Memory memory = new Memory();
        memory.setId("tmp");
        memory.setUserId("u1");
        memory.setType(type);
        memory.setMkey(key);
        memory.setMvalue(value);
        memory.setStatus(MemoryStatus.ACTIVE);
        memory.setObservedAt(LocalDateTime.now());
        return memory;
    }

    private Memory row(String id, Memory memory) {
        memory.setId(id);
        return memory;
    }
}

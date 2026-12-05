package com.guide.memory.service;

import com.guide.auth.service.SysConfigService;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatModel;
import com.guide.llm.client.ChatMsg;
import com.guide.memory.dto.MemoryReconcileResult;
import com.guide.memory.enums.CandidateField;
import com.guide.memory.enums.CandidateRelation;
import com.guide.memory.enums.MemoryType;
import com.guide.memory.service.MemoryExtractor.ExistingMemory;
import com.guide.memory.service.MemoryExtractor.MergedPreference;
import com.guide.memory.service.MemoryExtractor.PreferenceItem;
import com.guide.memory.service.ProfileCandidateService.ProfileFactItem;
import com.guide.memory.service.ProfileCandidateService.ProfileSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单次状态对账（reconcile）的解析与五道代码级硬防线单测：只 mock {@link ChatModel}。
 */
class MemoryExtractorTest {

    private static final YearMonth NOW = YearMonth.of(2026, 12);

    private ChatModel chatModel;
    private PromptProperties prompts;
    private SysConfigService sysConfigService;
    private MemoryExtractor extractor;

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
        prompts = new PromptProperties();
        prompts.getMemoryReconcile().setSystem("SYS");
        prompts.getMemoryReconcile().setUserTemplate("D={dialogue}\nM={memories}\nP={profile}");
        prompts.getMemoryMerge().setSystem("MERGE_SYS");
        prompts.getMemoryMerge().setUserTemplate("E={existing}\nI={incoming}");

        sysConfigService = mock(SysConfigService.class);
        when(sysConfigService.getDouble(
                SysConfigService.KEY_MEMORY_EXTRACT_CONFIDENCE_MIN,
                SysConfigService.DEFAULT_MEMORY_EXTRACT_CONFIDENCE_MIN))
                .thenReturn(0.6);

        extractor = new MemoryExtractor(chatModel, prompts, sysConfigService);
    }

    @Test
    @DisplayName("单次对账正常解析：同时输出 memory_ops(add/update/expire) 与 profile_ops(add/remove)，三份清单完整渲染")
    @SuppressWarnings("unchecked")
    void reconcilesMemoryAndProfileOpsInSingleCall() {
        String dialogue = "患者：讲慢一点吧，另外我没有2型糖尿病，我对花生过敏，海鲜不过敏\n助手：好的，明白";
        List<ExistingMemory> existing = List.of(
                new ExistingMemory(MemoryType.PREFERENCE, "回答方式", "简洁一点"),
                new ExistingMemory(MemoryType.BACKGROUND_HEALTH, "慢病", "2型糖尿病"));
        ProfileSnapshot profile = new ProfileSnapshot(
                List.of(new ProfileFactItem(CandidateField.ALLERGY, "海鲜", "[过敏] 海鲜")),
                List.of());

        when(chatModel.chat(anyList())).thenReturn("""
                ```json
                {
                  "memory_ops": [
                    {"op":"update","target":1,"key":"回答方式","value":"讲慢一点","quote":"讲慢一点吧","confidence":0.9},
                    {"op":"expire","target":2,"quote":"我没有2型糖尿病","confidence":0.95},
                    {"op":"add","type":"background_other","key":"习惯","value":"讲慢一点","quote":"讲慢一点吧","confidence":0.5}
                  ],
                  "profile_ops": [
                    {"op":"add","field":"allergy","value":"花生","relation":"new","occurredOn":null,"reason":null,"quote":"我对花生过敏","confidence":0.95},
                    {"op":"remove","target":1,"reason":"患者明确否认海鲜过敏","quote":"海鲜不过敏","confidence":0.95}
                  ]
                }
                ```
                """);

        MemoryReconcileResult result = extractor.reconcile(dialogue, existing, profile, NOW);

        ArgumentCaptor<List<ChatMsg>> msgCaptor = ArgumentCaptor.forClass(List.class);
        verify(chatModel).chat(msgCaptor.capture());
        String userPrompt = msgCaptor.getValue().get(1).content();
        assertThat(userPrompt)
                .contains("1. [偏好] 回答方式：简洁一点")
                .contains("2. [背景] 慢病：2型糖尿病")
                .contains("1. [过敏] 海鲜");

        assertThat(result.memoryUpdates()).hasSize(1);
        assertThat(result.memoryUpdates().get(0).target()).isEqualTo(1);
        assertThat(result.memoryUpdates().get(0).value()).isEqualTo("讲慢一点");
        assertThat(result.memoryExpires()).hasSize(1);
        assertThat(result.memoryExpires().get(0).target()).isEqualTo(2);
        assertThat(result.memoryAdds()).isEmpty();

        assertThat(result.profileAdds()).hasSize(1);
        assertThat(result.profileAdds().get(0).value()).isEqualTo("花生");
        assertThat(result.profileAdds().get(0).relation()).isEqualTo(CandidateRelation.NEW);
        assertThat(result.profileRemoves()).hasSize(1);
        assertThat(result.profileRemoves().get(0).field()).isEqualTo(CandidateField.ALLERGY);
        assertThat(result.profileRemoves().get(0).value()).isEqualTo("海鲜");
    }

    @Test
    @DisplayName("防线 1：原话不在患者发言或冒充助手追问时全量拦截；跨空白患者原话放行")
    void dropsQuotesNotFromPatientSpeech() {
        String dialogue = "患者：我 最 近 吃 氨 氯 地 平\n助手：请问您对海鲜过敏吗？没有高血压吧？";
        List<ExistingMemory> existing = List.of(
                new ExistingMemory(MemoryType.BACKGROUND_HEALTH, "慢病", "高血压"));
        ProfileSnapshot profile = new ProfileSnapshot(
                List.of(new ProfileFactItem(CandidateField.ALLERGY, "海鲜", "[过敏] 海鲜")),
                List.of());

        when(chatModel.chat(anyList())).thenReturn("""
                {
                  "memory_ops": [
                    {"op":"expire","target":1,"quote":"没有高血压吧？","confidence":0.95},
                    {"op":"add","type":"preference","key":"回答","value":"精简","quote":"患者编造的原话","confidence":0.95}
                  ],
                  "profile_ops": [
                    {"op":"add","field":"medication","value":"氨氯地平","relation":"new","occurredOn":null,"reason":null,"quote":"我最近吃氨氯地平","confidence":0.9},
                    {"op":"remove","target":1,"reason":"追问误判","quote":"请问您对海鲜过敏吗","confidence":0.95}
                  ]
                }
                """);

        MemoryReconcileResult result = extractor.reconcile(dialogue, existing, profile, NOW);

        assertThat(result.memoryExpires()).isEmpty();
        assertThat(result.memoryAdds()).isEmpty();
        assertThat(result.profileRemoves()).isEmpty();
        assertThat(result.profileAdds()).hasSize(1);
        assertThat(result.profileAdds().get(0).value()).isEqualTo("氨氯地平");
    }

    @Test
    @DisplayName("防线 2：正负物理隔离——add 拦截否定句，remove/expire 拦截纯疑问句，remove 锁死档案原值且截断 40 字")
    void enforcesPolarityAndQuestionGuardsAndLocksProfileRemoveTarget() {
        String dialogue = "患者：我对海鲜不过敏，我是不是对芒果过敏？我没有做过心脏病手术，我有高血压吗？";
        List<ExistingMemory> existing = List.of(
                new ExistingMemory(MemoryType.BACKGROUND_HEALTH, "慢病", "高血压"));
        ProfileSnapshot profile = new ProfileSnapshot(
                List.of(
                        new ProfileFactItem(CandidateField.ALLERGY, "芒果", "[过敏] 芒果"),
                        new ProfileFactItem(CandidateField.SURGERY, "心脏手术", "[手术] 心脏手术")),
                List.of());

        String longReason = "理".repeat(55);
        when(chatModel.chat(anyList())).thenReturn("""
                {
                  "memory_ops": [
                    {"op":"expire","target":1,"quote":"我有高血压吗？","confidence":0.95}
                  ],
                  "profile_ops": [
                    {"op":"add","field":"allergy","value":"海鲜","relation":"new","occurredOn":null,"reason":null,"quote":"我对海鲜不过敏","confidence":0.95},
                    {"op":"remove","target":1,"reason":"纯疑问误判","quote":"我是不是对芒果过敏？","confidence":0.95},
                    {"op":"remove","target":2,"field":"allergy","value":"模型篡改的值","reason":"%s","quote":"我没有做过心脏病手术","confidence":0.95}
                  ]
                }
                """.formatted(longReason));

        MemoryReconcileResult result = extractor.reconcile(dialogue, existing, profile, NOW);

        assertThat(result.memoryExpires()).isEmpty();
        assertThat(result.profileAdds()).isEmpty();
        assertThat(result.profileRemoves()).hasSize(1);
        assertThat(result.profileRemoves().get(0).field()).isEqualTo(CandidateField.SURGERY);
        assertThat(result.profileRemoves().get(0).value()).isEqualTo("心脏手术");
        assertThat(result.profileRemoves().get(0).reason()).hasSize(40);
    }

    @Test
    @DisplayName("防线 3 & 边界：模型异常 / 坏 JSON / 缺少顶层数组一律抛异常触发零写入")
    void throwsWhenCallFailsOrTopLevelArraysMissing() {
        when(chatModel.chat(anyList())).thenThrow(new RuntimeException("timeout"));
        assertThatThrownBy(() -> extractor.reconcile("患者：你好", List.of(), ProfileSnapshot.empty(), NOW))
                .isInstanceOf(IllegalStateException.class);

        org.mockito.Mockito.reset(chatModel);
        when(chatModel.chat(anyList())).thenReturn("not json");
        assertThatThrownBy(() -> extractor.reconcile("患者：你好", List.of(), ProfileSnapshot.empty(), NOW))
                .isInstanceOf(IllegalStateException.class);

        org.mockito.Mockito.reset(chatModel);
        when(chatModel.chat(anyList())).thenReturn("{\"memory_ops\":[]}");
        assertThatThrownBy(() -> extractor.reconcile("患者：你好", List.of(), ProfileSnapshot.empty(), NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("profile_ops");
    }

    @Test
    @DisplayName("防线：越界序号、跨组更新、非空档案缺 relation、profile_ops update 一律丢弃不降级")
    void dropsOutOfBoundsCrossGroupMissingRelationAndProfileUpdate() {
        String dialogue = "患者：我对青霉素过敏，讲慢一点，我一直血糖高";
        List<ExistingMemory> existing = List.of(
                new ExistingMemory(MemoryType.PREFERENCE, "回答方式", "简洁"));
        ProfileSnapshot nonEmptyProfile = new ProfileSnapshot(
                List.of(new ProfileFactItem(CandidateField.ALLERGY, "海鲜", "[过敏] 海鲜")),
                List.of());

        when(chatModel.chat(anyList())).thenReturn("""
                {
                  "memory_ops": [
                    {"op":"update","target":9,"key":"回答方式","value":"讲慢一点","quote":"讲慢一点","confidence":0.9},
                    {"op":"update","target":1,"type":"background_health","key":"慢病","value":"高血糖","quote":"我一直血糖高","confidence":0.9}
                  ],
                  "profile_ops": [
                    {"op":"add","field":"allergy","value":"青霉素","occurredOn":null,"reason":null,"quote":"我对青霉素过敏","confidence":0.9},
                    {"op":"update","target":1,"value":"海鲜类","quote":"我对青霉素过敏","confidence":0.9},
                    {"op":"remove","target":5,"reason":"越界","quote":"我对青霉素过敏","confidence":0.9}
                  ]
                }
                """);

        MemoryReconcileResult result = extractor.reconcile(dialogue, existing, nonEmptyProfile, NOW);
        assertThat(result.isEmpty()).isTrue();

        // 空档案时即使缺 relation 也强制归为 new
        when(chatModel.chat(anyList())).thenReturn("""
                {
                  "memory_ops": [],
                  "profile_ops": [
                    {"op":"add","field":"allergy","value":"青霉素","occurredOn":null,"reason":null,"quote":"我对青霉素过敏","confidence":0.9}
                  ]
                }
                """);
        MemoryReconcileResult emptyProfileResult =
                extractor.reconcile(dialogue, existing, ProfileSnapshot.empty(), NOW);
        assertThat(emptyProfileResult.profileAdds()).hasSize(1);
        assertThat(emptyProfileResult.profileAdds().get(0).relation()).isEqualTo(CandidateRelation.NEW);
    }

    @Test
    @DisplayName("空对话直接返回空变更单且不调模型")
    void blankDialogueSkipsModelCall() {
        MemoryReconcileResult result = extractor.reconcile("   ", List.of(), ProfileSnapshot.empty(), NOW);
        assertThat(result.isEmpty()).isTrue();
        verifyNoInteractions(chatModel);
    }

    @Test
    @DisplayName("偏好合并（兜底）：正常解析并保留输入 key，失败抛异常")
    void mergesPreferences() {
        when(chatModel.chat(anyList())).thenReturn("""
                {"preferences":[{"key":"随便编的键","value":"讲慢一点"}]}
                """);
        List<MergedPreference> merged = extractor.merge(
                List.of(new PreferenceItem("旧键", "短一点")),
                List.of(new PreferenceItem("回答方式", "讲慢一点")));
        assertThat(merged).containsExactly(new MergedPreference("回答方式", "讲慢一点"));

        when(chatModel.chat(anyList())).thenThrow(new RuntimeException("503"));
        assertThatThrownBy(() -> extractor.merge(List.of(), List.of()))
                .isInstanceOf(IllegalStateException.class);
    }
}

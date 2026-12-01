package com.guide.rag.support;

import com.guide.common.config.PromptProperties;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.dto.RagTurn;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Prompt 拼装（链路 A 第 ④ 步末）：模板取自 prompts.yml（{@link PromptProperties}），
 * 此处只负责把「知识片段 / 候选科室 / 分隔符 / 轮次约束」填进占位符。
 * 知识片段带注号与精排分数（分数作为模型自报置信度的客观锚点），
 * 结论输出协议见 {@link AnswerParser}；判定与生成合并为一次 LLM 调用，零额外成本。
 */
@Slf4j
@Component
public class PromptBuilder {

    /** 背景 / 偏好各自的字数上限（spec §5 的固定口径；总块上限走 {@code memory.block.chars} 配置） */
    private static final int BACKGROUND_MAX_CHARS = 300;
    private static final int PREFERENCE_MAX_CHARS = 200;

    private final PromptProperties prompts;

    public PromptBuilder(PromptProperties prompts) {
        this.prompts = prompts;
    }

    /**
     * 旧链路 Prompt：知识片段来自本轮检索，工具规则传空串（模板里那一行随占位符一起消失）。
     */
    public List<ChatMsg> build(RagRequest request, RagContext context) {
        return build(request, context, "");
    }

    /**
     * 带工具规则的 Prompt（agent 降级/对比时也走同一模板）。
     *
     * @param toolRules agent 工具规则；旧链路传空串
     */
    public List<ChatMsg> build(RagRequest request, RagContext context, String toolRules) {
        List<ChatMsg> messages = new ArrayList<>();
        messages.add(ChatMsg.system(systemPrompt(request, context, toolRules)));
        addHistoryAndUser(messages, request);
        return messages;
    }

    /**
     * agent 模式的 Prompt：知识片段不在 system 里（由 {@code rag_search} 工具返回），
     * 其余档案 / 偏好 / 部位 / 候选科室 / 轮次约束与旧链路完全同源。
     *
     * <p>只渲染偏好、不渲染背景召回：稳定背景由工具结果带回，避免不检索的轮次额外付 embedding。
     */
    public List<ChatMsg> buildAgent(RagRequest request, String toolRules) {
        List<ChatMsg> messages = new ArrayList<>();
        messages.add(agentSystem(request, toolRules));
        addHistoryAndUser(messages, request);
        return messages;
    }

    /**
     * agent 模式的 system 消息（单独暴露给上下文组装器）。
     *
     * <p>agent 链路的历史由 {@code SessionReplay} 全量重建（含历史工具轨迹），
     * 不再走 {@link #buildAgent} 里的文本历史窗口；调用方先取 system，再自行拼接回放与当前用户消息。
     */
    public ChatMsg agentSystem(RagRequest request, String toolRules) {
        return ChatMsg.system(agentSystemPrompt(request, toolRules));
    }

    private void addHistoryAndUser(List<ChatMsg> messages, RagRequest request) {
        for (RagTurn turn : request.history()) {
            messages.add(new ChatMsg(turn.role(), turn.content()));
        }
        messages.add(ChatMsg.user(request.query()));
    }

    private String systemPrompt(RagRequest request, RagContext context, String toolRules) {
        String prompt = PromptProperties.render(prompts.getDiagnosis().getSystemTemplate(),
                PromptProperties.PLACEHOLDER_KNOWLEDGE, knowledgeBlock(context));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_PROFILE, profileBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_MEMORY,
                memoryBlock(request, context.memoryHits()));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_PARTS, partsBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_DEPTS, deptBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_MARKER, AnswerParser.MARKER);
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_EXTRA, extraBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_TOOL_RULES, toolRulesBlock(toolRules));
        return prompt.stripTrailing();
    }

    /**
     * agent system：知识片段留一句"由工具返回"的占位，工具规则填进 {@code {tool_rules}}。
     * 其余占位符与旧链路同一套渲染方法，文案不会两处漂移。
     */
    private String agentSystemPrompt(RagRequest request, String toolRules) {
        String prompt = PromptProperties.render(prompts.getDiagnosis().getSystemTemplate(),
                PromptProperties.PLACEHOLDER_KNOWLEDGE,
                "（本轮知识片段由 rag_search 工具返回；未调用工具前不要凭记忆作答）");
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_PROFILE, profileBlock(request));
        // 背景记忆只随 rag_search 召回；此处只渲染偏好（memoryBlock 在无 hits 时只出偏好段）
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_MEMORY,
                memoryBlock(request, List.of()));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_PARTS, partsBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_DEPTS, deptBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_MARKER, AnswerParser.MARKER);
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_EXTRA, extraBlock(request));
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_TOOL_RULES, toolRulesBlock(toolRules));
        return prompt.stripTrailing();
    }

    /**
     * 工具规则是**可选整块**（与 {@code profileBlock}/{@code memoryBlock} 同构）：为空时整段消失，
     * 模板里不留空行；非空时补上「空行 + 内容」，拼在 {@code {depts}} 之后。
     */
    private String toolRulesBlock(String toolRules) {
        return toolRules == null || toolRules.isBlank() ? "" : "\n\n" + toolRules.strip();
    }

    /** 知识片段：注号 + 精排相关度 + 标题 + 正文（注号即推荐卡溯源引用的注号） */
    private String knowledgeBlock(RagContext context) {
        if (context.isEmpty()) {
            return "（本次未检索到相关知识片段，请依据候选科室范围谨慎判断，并把置信度调低）";
        }
        StringBuilder sb = new StringBuilder();
        List<ChunkHit> chunks = context.chunks();
        for (int i = 0; i < chunks.size(); i++) {
            ChunkHit chunk = chunks.get(i);
            sb.append("注").append(i + 1)
                    .append("（相关度 ").append(String.format("%.2f", chunk.score())).append("）")
                    .append(chunk.title() == null ? "" : "《" + chunk.title() + "》")
                    .append("：").append(chunk.content()).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    /**
     * 患者健康档案（可选背景）：**标题 + 内容 + 前后换行作为一个整体块**参与占位符替换。
     *
     * <p>模板里 {@code {profile}} 紧贴 {@code {knowledge}}（{@code {knowledge}{profile}}），档案非空时
     * 本方法补上「空行 + 【患者健康档案】标题 + 换行」，渲染出与知识片段平行的一节；档案为空时返回空串，
     * 模板中那条空行与标题随之一并消失——**prompt 与不含档案占位符时逐字一致**（回归保证），
     * 不会留下"标题没了、空行还在"的连续空行。
     *
     * <p>档案是患者自述的背景，**不是医学证据**——硬约束统一写在主模板里，此处只出内容，
     * 不写指令性文字（避免两处口径漂移）。
     */
    private String profileBlock(RagRequest request) {
        String profileText = request.profileText();
        if (profileText == null || profileText.isBlank()) {
            return "";
        }
        return "\n\n【患者健康档案】\n" + profileText;
    }

    /**
     * 长期记忆（可选）：**标题 + 内容 + 前后换行作为一个整体块**，与 {@link #profileBlock} 同构——
     * 没有偏好也没有背景命中时返回空串，模板里那条空行与标题随之一并消失，不留连续空行。
     *
     * <p>块内顺序固定：**稳定背景在前、偏好其后**。背景只来自本轮召回命中（按相似度降序，
     * 相似度本身不写进 prompt——它只是注入取舍依据，不是给模型看的数字）；偏好全量注入。
     *
     * <p>上限按条累加、超限停止加入后续条目并 WARN——**保留完整条目，不切半句**：
     * 半句话的偏好会让模型误读患者意图，比少注入一条更糟。上限是配置异常的信号，不是裁剪手段。
     *
     * <p><b>公开</b>：{@code RagService} 用它算出**本轮实际注入的文本**放进 {@link RagContext#memoryText()}，
     * 证据快照直接写那一份。prompt 与快照共用这一个实现，不会出现"模型看到的"与"回放显示的"两份口径。
     *
     * @param request 本轮请求（偏好取自 {@code preferences}）
     * @param hits    稳定背景召回命中（可为 null / 空）
     */
    public String memoryBlock(RagRequest request, List<MemoryHit> hits) {
        List<String> lines = new ArrayList<>();
        int totalChars = 0;

        List<MemoryHit> backgrounds = (hits == null ? List.<MemoryHit>of() : hits).stream()
                .filter(Objects::nonNull)
                .filter(hit -> hit.type() != null && hit.type().startsWith("background"))
                .filter(hit -> hit.value() != null && !hit.value().isBlank())
                .sorted(Comparator.comparingDouble(MemoryHit::score).reversed())
                .toList();
        int backgroundChars = 0;
        int backgroundCount = 0;
        boolean truncated = false;
        for (MemoryHit hit : backgrounds) {
            String value = hit.value().strip();
            if (backgroundCount >= request.memoryBackgroundMaxItems()
                    || backgroundChars + value.length() > BACKGROUND_MAX_CHARS
                    || totalChars + value.length() > request.memoryBlockChars()) {
                truncated = true;
                break;
            }
            lines.add("- 患者长期背景：" + value);
            backgroundChars += value.length();
            totalChars += value.length();
            backgroundCount++;
        }

        int preferenceChars = 0;
        int preferenceCount = 0;
        for (String preference : request.preferences()) {
            String value = preference == null ? "" : preference.strip();
            if (value.isEmpty()) {
                continue;
            }
            if (preferenceCount >= request.memoryPreferenceMax()
                    || preferenceChars + value.length() > PREFERENCE_MAX_CHARS
                    || totalChars + value.length() > request.memoryBlockChars()) {
                truncated = true;
                break;
            }
            lines.add("- 患者偏好：" + value);
            preferenceChars += value.length();
            totalChars += value.length();
            preferenceCount++;
        }

        if (truncated) {
            log.warn("长期记忆注入达到上限，已停止加入后续条目（保留完整条目、不切半句）："
                            + "背景 {} 条 / {} 字，偏好 {} 条 / {} 字，合计 {} 字",
                    backgroundCount, backgroundChars, preferenceCount, preferenceChars, totalChars);
        }
        if (lines.isEmpty()) {
            return "";
        }
        return "\n\n【长期记忆】\n" + String.join("\n", lines);
    }

    /**
     * 患者已标明的部位（部位声明，可选）：**标题 + 内容 + 前后换行作为一个整体块**，
     * 形态与 {@link #profileBlock} 一致——为空时整节连同换行一并消失，
     * 保证"没声明部位"的请求 prompt 与改动前**逐字一致**（回归保证）。
     *
     * <p>措辞刻意用「患者标明的位置是 X」而<b>不</b>用「患者的部位是 X」：
     * 患者随后可以改掉输入框里那句话（那句话才是主诉），但"他在图上标过 X"这个事实始终为真。
     * 写成后者会在患者改口后与主诉自相矛盾，模型可能去纠正患者——那正是本功能要省掉的一轮。
     *
     * <p>此处只出内容，"不必再追问部位"的指令写在主模板里（避免两处口径漂移）。
     */
    private String partsBlock(RagRequest request) {
        List<String> parts = request.parts();
        if (parts.isEmpty()) {
            return "";
        }
        return "\n\n【患者标明的位置】\n" + String.join("、", parts);
    }

    /**
     * 候选科室：模型只能从这里选。清单由 chat 层收敛为**可推荐科室**（启用且有切片）后传入，
     * 本层不感知业务状态；带简介则渲染「- 名称：简介」，**简介为空只渲染「- 名称」**（不出现孤零零的冒号）。
     */
    private String deptBlock(RagRequest request) {
        if (request.deptOptions().isEmpty()) {
            return "（无可用科室）";
        }
        StringBuilder sb = new StringBuilder();
        for (DeptOption dept : request.deptOptions()) {
            sb.append("- ").append(dept.name());
            if (dept.intro() != null && !dept.intro().isBlank()) {
                sb.append('：').append(dept.intro().strip());
            }
            sb.append('\n');
        }
        return sb.toString().stripTrailing();
    }

    /** 本轮附加约束：追问超限时强制出低置信度结论（verdict 也要相应给 RECOMMEND，否则会被当未声明降级） */
    private String extraBlock(RagRequest request) {
        if (!request.forceConclusion()) {
            return "";
        }
        return "【本轮约束】追问次数已达上限，本轮必须给出结论：即使信息仍不完整也要输出 "
                + AnswerParser.MARKER + " 与 verdict=RECOMMEND 的 JSON，并把置信度调低。";
    }
}

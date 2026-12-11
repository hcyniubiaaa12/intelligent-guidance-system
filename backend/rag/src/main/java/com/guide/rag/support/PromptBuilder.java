package com.guide.rag.support;

import com.guide.common.config.PromptProperties;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.DeptOption;
import com.guide.rag.dto.ParentContextHit;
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

    /**
     * 「必须检索」的安全下限提示：只在医疗/症状类轮次出现，因此属于**动态背景**，
     * 不能写进静态 system（写进去会让该轮与普通轮次的 system 前缀不一致）。
     *
     * <p>按方案 Y 的路由决策树分两种情形：准备推荐科室或回答医疗/流程资料（RECOMMEND / INFO）
     * 必须先检索；信息不足需要先追问（ASK）时可以直接提问，不被这条提示逼着检索。
     */
    public static final String MUST_RETRIEVE_HINT =
            "本轮属于医疗/症状类问题：若准备推荐科室（verdict=RECOMMEND）或回答医疗/流程资料"
                    + "（verdict=INFO），必须调用 rag_search 检索知识库后再作答，不得凭记忆直接回答；"
                    + "若信息不足、需要先做针对性追问（verdict=ASK），可以直接提问，不必调用 rag_search。";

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
     * agent 模式的**静态 system**（工单 09）：只含身份、硬约束、输出格式与工具规则，
     * **不含任何按请求变化的值**（科室 / 档案 / 记忆 / 部位 / 检索要求 / 强制结论）。
     *
     * <p>DeepSeek 按前缀缓存：静态 system 必须逐字节稳定，工具定义又固定传在顶层 {@code tools}，
     * 两者构成每次请求都能命中的公共前缀。动态内容见 {@link #agentContext}。
     */
    public ChatMsg agentSystem(String toolRules) {
        String prompt = PromptProperties.render(prompts.getDiagnosis().getAgentSystemTemplate(),
                PromptProperties.PLACEHOLDER_MARKER, AnswerParser.MARKER);
        // 静态模板里 {tool_rules} 自占一行（前有空行），这里只填内容，不再补前导换行
        prompt = PromptProperties.render(prompt, PromptProperties.PLACEHOLDER_TOOL_RULES,
                toolRules == null ? "" : toolRules.strip());
        return ChatMsg.system(prompt.stripTrailing());
    }

    /**
     * agent 终态工具模式（{@code agent.terminal-mode=tool}）的**静态 system**：
     * 逐字节稳定，只填充 {@code {tool_rules}}；测试桩未配置专用模板时安全回落 {@link #agentSystem}。
     */
    public ChatMsg agentToolSystem(String terminalToolRules) {
        String template = prompts.getDiagnosis().getAgentToolSystemTemplate();
        if (template == null || template.isBlank()) {
            return agentSystem(terminalToolRules);
        }
        String prompt = PromptProperties.render(template, PromptProperties.PLACEHOLDER_TOOL_RULES,
                terminalToolRules == null ? "" : terminalToolRules.strip());
        return ChatMsg.system(prompt.stripTrailing());
    }

    /**
     * agent 终态工具模式（{@code agent.terminal-mode=tool}）的**本轮背景消息**：
     * 承载全部动态内容并在末尾提醒调用三个终态工具之一；未配置专用模板时回落 {@link #agentContext}。
     */
    public ChatMsg agentToolContext(RagRequest request, boolean mustRetrieve, boolean forceConclusion) {
        return agentToolContext(request, mustRetrieve, forceConclusion, null);
    }

    /**
     * agent 终态工具模式的本轮背景消息（带当前会话最新结论卡摘要，供代挂工具决策使用）。
     */
    public ChatMsg agentToolContext(RagRequest request, boolean mustRetrieve, boolean forceConclusion,
                                    String latestCardSummary) {
        String template = prompts.getDiagnosis().getAgentToolContextTemplate();
        if (template == null || template.isBlank()) {
            return agentContext(request, mustRetrieve, forceConclusion, latestCardSummary);
        }
        String context = PromptProperties.render(template, PromptProperties.PLACEHOLDER_DEPTS, deptBlock(request));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_PROFILE, profileBlock(request));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_MEMORY,
                memoryBlock(request, List.of()));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_PARTS, partsBlock(request));
        context = renderLatestCard(context, latestCardSummary);
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_MUST_RETRIEVE,
                mustRetrieveBlock(mustRetrieve));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_EXTRA,
                agentExtraBlock(forceConclusion));
        String rendered = context.stripTrailing();
        return rendered.isBlank() ? null : ChatMsg.system(rendered);
    }

    /**
     * agent 模式的**本轮背景消息**：候选科室 / 健康档案 / 长期记忆偏好 / 已标部位 /
     * 最新结论卡摘要 / 必须检索提示 / 强制结论约束。放在全量历史之后、当前用户消息之前。
     *
     * <p>角色是独立的 system 消息：真实探针确认 DeepSeek 接受「历史之后再来一条 system」，
     * 且模型能正确区分「系统背景」与「患者发言」。显式声明「不是患者本轮发言」，
     * 防止模型把档案或部位当成主诉。
     *
     * <p>只渲染偏好、不渲染背景召回：稳定背景由 {@code rag_search} 工具结果带回，
     * 避免不检索的轮次额外付 embedding。
     */
    public ChatMsg agentContext(RagRequest request, boolean mustRetrieve, boolean forceConclusion) {
        return agentContext(request, mustRetrieve, forceConclusion, null);
    }

    /**
     * agent 模式的本轮背景消息（带当前会话最新结论卡摘要，供代挂工具决策使用）。
     */
    public ChatMsg agentContext(RagRequest request, boolean mustRetrieve, boolean forceConclusion,
                                String latestCardSummary) {
        String context = PromptProperties.render(prompts.getDiagnosis().getAgentContextTemplate(),
                PromptProperties.PLACEHOLDER_DEPTS, deptBlock(request));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_PROFILE, profileBlock(request));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_MEMORY,
                memoryBlock(request, List.of()));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_PARTS, partsBlock(request));
        context = renderLatestCard(context, latestCardSummary);
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_MUST_RETRIEVE,
                mustRetrieveBlock(mustRetrieve));
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_EXTRA,
                agentExtraBlock(forceConclusion));
        // 协议收尾提醒里的 {marker} 与静态 system 同源（AnswerParser.MARKER），不硬编码分隔符
        context = PromptProperties.render(context, PromptProperties.PLACEHOLDER_MARKER, AnswerParser.MARKER);
        String rendered = context.stripTrailing();
        return rendered.isBlank() ? null : ChatMsg.system(rendered);
    }

    /** 最新结论卡可代挂摘要：模板含 {@code {latest_card}} 时原地替换；精简测试模板缺失占位符时非空追加 */
    private String renderLatestCard(String context, String latestCardSummary) {
        String block = latestCardBlock(latestCardSummary);
        if (context.contains(PromptProperties.PLACEHOLDER_LATEST_CARD)) {
            return PromptProperties.render(context, PromptProperties.PLACEHOLDER_LATEST_CARD, block);
        }
        return block.isEmpty() ? context : context + block;
    }

    private String latestCardBlock(String latestCardSummary) {
        if (latestCardSummary == null || latestCardSummary.isBlank()) {
            return "";
        }
        return "\n\n【当前会话最新结论卡】\n" + latestCardSummary.strip();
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
     * 必须检索提示：可选整块，为空时不出现；非空时补「空行 + 【检索要求】标题」。
     * 它是安全下限的提示侧，但只在医疗/症状类轮次出现，因此必须落在动态背景里。
     */
    private String mustRetrieveBlock(boolean mustRetrieve) {
        return mustRetrieve ? "\n\n【检索要求】\n" + MUST_RETRIEVE_HINT : "";
    }

    /** agent 动态背景里的强制结论约束：与旧链路 {@link #extraBlock(RagRequest)} 同源，补前导空行。 */
    private String agentExtraBlock(boolean forceConclusion) {
        String block = extraBlock(forceConclusion);
        return block.isEmpty() ? "" : "\n\n" + block;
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
        List<ParentContextHit> parents = context.parentContexts();
        if (!parents.isEmpty()) {
            sb.append("\n【背景上下文（仅助理解，不作引用注号）】\n");
            for (ParentContextHit parent : parents) {
                sb.append("- ");
                if (parent.title() != null && !parent.title().isBlank()) {
                    sb.append("《").append(parent.title().strip()).append("》：");
                }
                sb.append(parent.content()).append('\n');
            }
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
        return extraBlock(request.forceConclusion());
    }

    private String extraBlock(boolean forceConclusion) {
        if (!forceConclusion) {
            return "";
        }
        return "【本轮约束】追问次数已达上限，本轮必须给出结论：即使信息仍不完整也要输出 "
                + AnswerParser.MARKER + " 与 verdict=RECOMMEND 的 JSON，并把置信度调低。";
    }
}

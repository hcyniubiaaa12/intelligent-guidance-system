package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.entity.ChatMessage;
import com.guide.chat.entity.ChatToolTrace;
import com.guide.chat.entity.GuideRecord;
import com.guide.chat.mapper.ChatMessageMapper;
import com.guide.chat.mapper.ChatToolTraceMapper;
import com.guide.chat.mapper.GuideRecordMapper;
import com.guide.chat.support.EvidenceAlertExtractor;
import com.guide.chat.support.SessionReplay;
import com.guide.common.config.PromptProperties;
import com.guide.llm.client.ChatMsg;
import com.guide.rag.dto.RagRequest;
import com.guide.rag.support.PromptBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * agent 的上下文组装：每次模型调用前重建完整消息列表。
 *
 * <p><b>本轮起为全量回放</b>（工单 04）：不再使用旧链路的 8 条文本窗口，而是读本会话**全部**
 * {@code chat_message}（user / ai / question / info / notice）与 {@code chat_tool_trace}，
 * 按「用户消息 → 该轮工具轨迹（assistant.tool_calls + tool 结果，按 seq）→ 该轮回复」重建
 * （{@link SessionReplay}）。历史工具结果逐字回放，不截断、不摘要、不做窗口裁剪；
 * 只有当前轮新检索的证据受 {@code EvidenceBudget} 的 7k 预算与注号约束。
 *
 * <p>当前用户消息与当前轮工具消息由循环负责追加，本类按 {@code currentUserMessageId} 排除，
 * 保证不重复。首轮（会话只有当前消息）回放为空，模型只看到 system + 当前原文。
 */
@Slf4j
@Component
public class AgentContextBuilder {

    private final PromptBuilder promptBuilder;
    private final PromptProperties prompts;
    private final ChatMessageMapper messageMapper;
    private final ChatToolTraceMapper traceMapper;
    private final GuideRecordMapper guideRecordMapper;
    private final ObjectMapper objectMapper;

    @Autowired
    public AgentContextBuilder(PromptBuilder promptBuilder, PromptProperties prompts,
                               ChatMessageMapper messageMapper, ChatToolTraceMapper traceMapper,
                               GuideRecordMapper guideRecordMapper, ObjectMapper objectMapper) {
        this.promptBuilder = promptBuilder;
        this.prompts = prompts;
        this.messageMapper = messageMapper;
        this.traceMapper = traceMapper;
        this.guideRecordMapper = guideRecordMapper;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    /** 兼容不涉及最新结论卡摘要的旧单测夹具 */
    public AgentContextBuilder(PromptBuilder promptBuilder, PromptProperties prompts,
                               ChatMessageMapper messageMapper, ChatToolTraceMapper traceMapper) {
        this(promptBuilder, prompts, messageMapper, traceMapper, null, new ObjectMapper());
    }

    /**
     * 基础消息：静态 system + 本会话全量回放 + 本轮背景（可选）+ 当前用户消息。
     *
     * <p>顺序刻意如此（工单 09）：静态 system 在最前、逐字节稳定，历史紧随其后，
     * 让 DeepSeek 的自动前缀缓存能命中「system + 历史」；所有按请求变化的内容
     * （候选科室 / 档案 / 记忆 / 部位 / 最新结论卡摘要 / 必须检索提示 / 强制结论）只出现在历史之后、
     * 当前用户消息之前的一条背景消息里。
     *
     * @param sessionId            当前会话 id
     * @param request              本轮装配参数（背景渲染用）
     * @param currentUserMessageId 本轮已落库的用户消息 id（从回放中排除，避免与循环追加重复）
     * @param mustRetrieve         本轮是否属于医疗/症状类（提示侧放进动态背景，不污染静态 system）
     */
    public List<ChatMsg> baseMessages(String sessionId, RagRequest request, String currentUserMessageId,
                                      boolean mustRetrieve) {
        return baseMessages(sessionId, request, currentUserMessageId, mustRetrieve, false);
    }

    /**
     * 基础消息（支持按终态模式切换静态 system 与动态背景协议提醒）：
     * {@code terminalToolMode=true} 时使用三分终态 Function Calling 模板；{@code false} 时使用传统分隔符模板。
     */
    public List<ChatMsg> baseMessages(String sessionId, RagRequest request, String currentUserMessageId,
                                      boolean mustRetrieve, boolean terminalToolMode) {
        List<ChatMsg> messages = new ArrayList<>();
        if (terminalToolMode) {
            String rules = prompts.getAgent().getTerminalToolRules();
            messages.add(promptBuilder.agentToolSystem(
                    rules != null && !rules.isBlank() ? rules : prompts.getAgent().getToolRules()));
        } else {
            messages.add(promptBuilder.agentSystem(prompts.getAgent().getToolRules()));
        }
        messages.addAll(replay(sessionId, currentUserMessageId));
        String latestCardSummary = buildLatestCardSummary(sessionId);
        ChatMsg context = terminalToolMode
                ? promptBuilder.agentToolContext(request, mustRetrieve, request.forceConclusion(), latestCardSummary)
                : promptBuilder.agentContext(request, mustRetrieve, request.forceConclusion(), latestCardSummary);
        if (context != null) {
            messages.add(context);
        }
        messages.add(ChatMsg.user(request.query()));
        return messages;
    }

    /** 兼容旧调用：默认非医疗/症状类（不注入必须检索提示）。 */
    public List<ChatMsg> baseMessages(String sessionId, RagRequest request, String currentUserMessageId) {
        return baseMessages(sessionId, request, currentUserMessageId, false);
    }

    /** 本会话全量历史（不含当前用户消息与当前轮工具轨迹） */
    public List<ChatMsg> replay(String sessionId, String currentUserMessageId) {
        List<ChatMessage> messages = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
        List<ChatToolTrace> traces = traceMapper.selectList(Wrappers.<ChatToolTrace>lambdaQuery()
                .eq(ChatToolTrace::getSessionId, sessionId)
                .orderByAsc(ChatToolTrace::getCreatedAt)
                .orderByAsc(ChatToolTrace::getId));
        return SessionReplay.rebuild(messages, traces, currentUserMessageId);
    }

    /** 查找触发断点轮次的原患者输入文本（优先按消息 id 精确读取，兼容测试桩按会话列表兜底） */
    public String findUserContent(String sessionId, String userMessageId) {
        if (userMessageId != null && !userMessageId.isBlank()) {
            ChatMessage exact = messageMapper.selectById(userMessageId);
            if (exact != null && exact.getContent() != null) {
                return exact.getContent();
            }
        }
        if (sessionId == null || sessionId.isBlank()) {
            return "";
        }
        List<ChatMessage> messages = messageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .orderByAsc(ChatMessage::getId));
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        if (userMessageId != null && !userMessageId.isBlank()) {
            for (ChatMessage msg : messages) {
                if (msg != null && userMessageId.equals(msg.getId()) && msg.getContent() != null) {
                    return msg.getContent();
                }
            }
        }
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage msg = messages.get(i);
            if (msg != null && msg.getRole() == com.guide.chat.enums.MessageRole.USER
                    && msg.getContent() != null) {
                return msg.getContent();
            }
        }
        return "";
    }

    /**
     * 拼装本会话最新导诊结论卡的可代挂摘要（供模型在调用 {@code register_dept} 前准确掌握卡态）。
     * 注入动态背景消息，不污染静态 system。
     */
    private String buildLatestCardSummary(String sessionId) {
        if (guideRecordMapper == null || sessionId == null || sessionId.isBlank()) {
            return null;
        }
        GuideRecord latest = guideRecordMapper.findLatestBySessionId(sessionId);
        if (latest == null) {
            return "尚无导诊结论卡（不可代挂）。";
        }
        StringBuilder sb = new StringBuilder();
        if (latest.getActualDeptId() != null) {
            sb.append("状态：已完成挂号（不可重复代挂）");
        } else if (Integer.valueOf(1).equals(latest.getLowConfidence())) {
            sb.append("状态：低置信度（禁止代挂，请引导患者点击结论卡「去挂号」自行确认）");
        } else {
            sb.append("状态：可代挂（仅限下方 Top3 科室；未指定科室默认挂 Top1）");
        }

        String top3Text = formatTop3(latest.getRecTop3());
        if (!top3Text.isEmpty()) {
            sb.append("\nTop3 推荐：").append(top3Text);
        }

        List<String> hardAlerts = EvidenceAlertExtractor.extractHardAlerts(objectMapper, latest.getEvidence());
        if (!hardAlerts.isEmpty()) {
            sb.append("\n硬警报（代挂成功回复中必须逐条复述）：").append(String.join("；", hardAlerts));
        }
        return sb.toString();
    }

    private String formatTop3(String recTop3) {
        if (recTop3 == null || recTop3.isBlank()) {
            return "";
        }
        try {
            JsonNode array = objectMapper.readTree(recTop3);
            if (!array.isArray() || array.isEmpty()) {
                return "";
            }
            List<String> items = new ArrayList<>();
            int rank = 1;
            for (JsonNode node : array) {
                String dept = node.path("dept").asText("").trim();
                if (dept.isEmpty()) {
                    continue;
                }
                JsonNode conf = node.get("confidence");
                String pct = (conf != null && conf.isNumber())
                        ? Math.round(conf.asDouble() * 100) + "%"
                        : "—";
                items.add(rank++ + ". " + dept + "（" + pct + "）");
            }
            return String.join("、", items);
        } catch (Exception e) {
            log.debug("最新结论卡 Top3 摘要解析失败：{}", e.getMessage());
            return "";
        }
    }
}

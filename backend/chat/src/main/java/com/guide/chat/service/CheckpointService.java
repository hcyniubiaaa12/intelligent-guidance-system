package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.entity.ChatCheckpoint;
import com.guide.chat.enums.CheckpointStatus;
import com.guide.chat.mapper.ChatCheckpointMapper;
import com.guide.chat.support.EvidenceBudget;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.llm.client.ToolCall;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 患者端 Agent 断点持久化与状态机服务（MySQL {@code chat_checkpoint}）。
 */
@Slf4j
@Service
public class CheckpointService {

    private static final Set<String> PURE_RESUME_PHRASES = Set.of(
            "继续", "继续吧", "继续说", "继续讲", "继续回答", "继续回复", "继续生成", "继续查",
            "接着", "接着说", "接着讲", "接着查", "接着来", "接着回答", "continue"
    );

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final TypeReference<List<ToolCall>> TOOL_CALL_LIST = new TypeReference<>() {};

    private final ChatCheckpointMapper checkpointMapper;
    private final ObjectMapper objectMapper;

    @Autowired
    public CheckpointService(ChatCheckpointMapper checkpointMapper, ObjectMapper objectMapper) {
        this.checkpointMapper = checkpointMapper;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    /** 判断用户输入是否为纯续跑短指令（如「继续」「接着说」） */
    public boolean isPureResumeIntent(String content) {
        if (content == null || content.isBlank()) {
            return false;
        }
        String normalized = content.trim()
                .replaceAll("[\\s\\p{Punct}，。！？、；：~～]+$", "")
                .toLowerCase(Locale.ROOT);
        return PURE_RESUME_PHRASES.contains(normalized);
    }

    /** 构造按会话查询最新 {@code paused} 断点的条件 */
    public static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ChatCheckpoint> latestPausedQuery(
            String sessionId) {
        return Wrappers.<ChatCheckpoint>lambdaQuery()
                .eq(ChatCheckpoint::getSessionId, sessionId)
                .eq(ChatCheckpoint::getStatus, CheckpointStatus.PAUSED)
                .orderByDesc(ChatCheckpoint::getUpdatedAt)
                .orderByDesc(ChatCheckpoint::getId)
                .last("LIMIT 1");
    }

    /** 查询会话当前最新处于 {@code paused} 状态的断点 */
    public ChatCheckpoint findLatestPaused(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        return checkpointMapper.selectOne(latestPausedQuery(sessionId));
    }

    /** 按主键查询并校验归属（非本人或不属于该会话一律返回 null） */
    public ChatCheckpoint findByIdForUser(String checkpointId, String userId, String sessionId) {
        if (checkpointId == null || checkpointId.isBlank() || userId == null || userId.isBlank()) {
            return null;
        }
        ChatCheckpoint checkpoint = checkpointMapper.selectById(checkpointId);
        if (checkpoint == null || !userId.equals(checkpoint.getUserId())) {
            return null;
        }
        if (sessionId != null && !sessionId.isBlank() && !sessionId.equals(checkpoint.getSessionId())) {
            return null;
        }
        return checkpoint;
    }

    /**
     * 保存新暂停断点或原地更新恢复过程中再次暂停的断点。
     * 新建前自动废弃同一会话下的历史残留活跃断点。
     */
    @Transactional
    public ChatCheckpoint saveOrUpdatePaused(ChatCheckpoint checkpoint) {
        checkpoint.setStatus(CheckpointStatus.PAUSED);
        if (checkpoint.getId() != null && !checkpoint.getId().isBlank()) {
            if (checkpointMapper.pauseResuming(checkpoint) == 0) {
                throw new BizException(ErrorCode.CHECKPOINT_CONFLICT);
            }
            return checkpoint;
        }
        checkpointMapper.discardActiveBySession(checkpoint.getSessionId());
        checkpoint.setId(IdWorker.getIdStr());
        checkpointMapper.insert(checkpoint);
        return checkpoint;
    }

    /** CAS 原子抢占断点准备恢复（paused → resuming） */
    public boolean tryClaimForResume(String checkpointId, String sessionId) {
        if (checkpointId == null || checkpointId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        return checkpointMapper.tryTransitionStatus(checkpointId, sessionId,
                CheckpointStatus.PAUSED.getCode(), CheckpointStatus.RESUMING.getCode()) > 0;
    }

    /** 恢复完成收尾（resuming / paused → completed） */
    public void markCompleted(String checkpointId, String sessionId) {
        if (checkpointId == null || checkpointId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return;
        }
        int updated = checkpointMapper.tryTransitionStatus(checkpointId, sessionId,
                CheckpointStatus.RESUMING.getCode(), CheckpointStatus.COMPLETED.getCode());
        if (updated == 0) {
            checkpointMapper.tryTransitionStatus(checkpointId, sessionId,
                    CheckpointStatus.PAUSED.getCode(), CheckpointStatus.COMPLETED.getCode());
        }
    }

    /** CAS 废弃暂停中的断点（paused → discarded） */
    public boolean tryDiscardPaused(String checkpointId, String sessionId) {
        if (checkpointId == null || checkpointId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        return checkpointMapper.tryTransitionStatus(checkpointId, sessionId,
                CheckpointStatus.PAUSED.getCode(), CheckpointStatus.DISCARDED.getCode()) > 0;
    }

    /** 恢复过程中途异常中断未形成终答时，将状态安全退回 {@code paused} 防止断点永久卡死在 {@code resuming} */
    public boolean releaseResumingToPaused(String checkpointId, String sessionId) {
        if (checkpointId == null || checkpointId.isBlank() || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        return checkpointMapper.tryTransitionStatus(checkpointId, sessionId,
                CheckpointStatus.RESUMING.getCode(), CheckpointStatus.PAUSED.getCode()) > 0;
    }

    // —— JSON 快照编解码 ——

    public String writeParts(List<String> parts) {
        return parts == null || parts.isEmpty() ? null : writeJson(parts);
    }

    public List<String> readParts(String json) {
        return readJson(json, STRING_LIST, List.of());
    }

    public String writeToolCalls(List<ToolCall> calls) {
        return calls == null || calls.isEmpty() ? null : writeJson(calls);
    }

    public List<ToolCall> readToolCalls(String json) {
        return readJson(json, TOOL_CALL_LIST, List.of());
    }

    public String writeEvidence(EvidenceBudget.Snapshot snapshot) {
        return snapshot == null ? null : writeJson(snapshot);
    }

    public EvidenceBudget.Snapshot readEvidence(String json) {
        return readJson(json, new TypeReference<>() {}, null);
    }

    public String writeTurnState(TurnStateSnapshot snapshot) {
        return snapshot == null ? null : writeJson(snapshot);
    }

    public TurnStateSnapshot readTurnState(String json) {
        return readJson(json, new TypeReference<>() {}, null);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("断点快照序列化失败：" + e.getMessage(), e);
        }
    }

    private <T> T readJson(String json, TypeReference<T> type, T fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("断点快照反序列化失败，回落默认值：{}", e.getMessage());
            return fallback;
        }
    }

    /** {@link AgentLoopService} 轮次预算与工具视图快照 */
    public record TurnStateSnapshot(
            int llmCalls,
            int toolCalls,
            int executedToolCalls,
            int retrievals,
            int seq,
            Integer promptTokens,
            Integer completionTokens,
            Integer promptCacheHitTokens,
            boolean toolsAllowed,
            boolean wrapUpInjected,
            boolean emptyRetried,
            boolean callRetried,
            Map<String, String> resultsBySignature,
            long accumulatedActiveMs,
            Map<String, String> toolMessageByCallId) {
    }
}

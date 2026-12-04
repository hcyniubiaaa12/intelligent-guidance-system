package com.guide.chat.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.guide.chat.dto.ChatDTO;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;

/**
 * 导诊证据快照（{@code guide_record.evidence}）硬警报抽取工具。
 *
 * <p>统一服务于动态背景摘要（{@code AgentContextBuilder}）、对话内代挂透出（{@code GuideService}）
 * 与会话回放代挂卡重建（{@code RecordService}），确保三处对「仅取 {@code level == "hard"}、
 * 忽略 {@code advisory} 记忆提醒与空白文本」的口径完全一致。
 */
@Slf4j
public final class EvidenceAlertExtractor {

    private EvidenceAlertExtractor() {
    }

    /** 抽取证据快照中的全部硬警报原文（trim 后非空，忽略 advisory 提醒） */
    public static List<String> extractHardAlerts(ObjectMapper objectMapper, String evidenceJson) {
        List<ChatDTO.AlertVO> items = extractHardAlertItems(objectMapper, evidenceJson);
        if (items.isEmpty()) {
            return List.of();
        }
        List<String> texts = new ArrayList<>(items.size());
        for (ChatDTO.AlertVO item : items) {
            texts.add(item.text().trim());
        }
        return texts;
    }

    /** 抽取证据快照中的全部硬警报结构化对象（保留 anchor / source / memoryId，供回放卡片复用） */
    public static List<ChatDTO.AlertVO> extractHardAlertItems(ObjectMapper objectMapper, String evidenceJson) {
        if (objectMapper == null || evidenceJson == null || evidenceJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode alertsNode = objectMapper.readTree(evidenceJson).path("alerts");
            if (!alertsNode.isArray() || alertsNode.isEmpty()) {
                return List.of();
            }
            List<ChatDTO.AlertVO> hard = new ArrayList<>();
            for (JsonNode alert : alertsNode) {
                String level = alert.path("level").asText(null);
                if (!"hard".equalsIgnoreCase(level)) {
                    continue;
                }
                String text = alert.path("text").asText("");
                if (text.isBlank()) {
                    continue;
                }
                hard.add(new ChatDTO.AlertVO(
                        level,
                        text,
                        alert.path("anchor").asText(null),
                        alert.path("source").asText(null),
                        alert.path("memoryId").asText(null)));
            }
            return hard;
        } catch (Exception e) {
            log.warn("证据快照硬警报解析失败：{}", e.getMessage());
            return List.of();
        }
    }
}

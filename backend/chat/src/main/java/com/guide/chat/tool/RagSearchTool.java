package com.guide.chat.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.guide.chat.support.EvidenceBudget;
import com.guide.common.model.ChunkHit;
import com.guide.common.model.MemoryHit;
import com.guide.llm.client.ToolDefinition;
import com.guide.rag.RagService;
import com.guide.rag.dto.ParentContextHit;
import com.guide.rag.dto.RagContext;
import com.guide.rag.dto.RagRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code rag_search} 工具：把「每轮固定前置检索」变成模型可调用的只读动作。
 *
 * <p>执行时用工具参数 {@code query} 替换当前轮原文，其余上下文（档案 / 偏好 / 部位 /
 * 可推荐科室 / 记忆召回端口 / topK·topN）原样复用已装配的 {@link RagRequest}。
 * 本类**不做**注号分配与 7k 截断——那是循环侧 {@link com.guide.chat.service.EvidenceBudget}
 * 的职责，保证多次调用号不冲突、跨调用去重。
 */
@Slf4j
@Component
public class RagSearchTool implements AgentTool {

    public static final String NAME = "rag_search";

    /** 单次检索最多返回的片段数（与 retrieve.top.n 默认值对齐；spec 规定硬上限 5） */
    private static final int MAX_RESULTS = 5;

    private final RagService ragService;
    private final ObjectMapper objectMapper;

    public RagSearchTool(RagService ragService, ObjectMapper objectMapper) {
        this.ragService = ragService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("query", Map.of(
                "type", "string",
                "description", "独立、可检索的症状/问题描述，补全指代（它/那个/还有）"));
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", List.of("query"));
        return ToolDefinition.function(NAME,
                "检索医院知识库中的分诊知识片段。症状、科室、就诊流程相关问题必须调用。", parameters);
    }

    @Override
    public ToolExecution execute(AgentToolContext context, String argumentsJson) {
        String query;
        try {
            JsonNode args = objectMapper.readTree(argumentsJson == null ? "" : argumentsJson);
            query = args.path("query").asText("").strip();
        } catch (Exception e) {
            return ToolExecution.error("参数非法：arguments 不是合法 JSON");
        }
        if (query.isEmpty()) {
            return ToolExecution.error("参数非法：query 不能为空");
        }
        RagRequest template = context.ragRequest();
        RagRequest request = new RagRequest(query, template.history(), template.deptOptions(),
                template.forceConclusion(), template.topK(), template.topN(), template.profileText(),
                template.parts(), template.preferences(), template.memoryRecallPort(),
                template.memoryThreshold(), template.memoryBlockChars(), template.memoryPreferenceMax(),
                template.memoryBackgroundMaxItems(), template.includeParentContexts());

        RagContext rag = ragService.retrieve(request);
        List<RagSearchResult.RagHit> hits = new ArrayList<>();
        for (ChunkHit chunk : rag.chunks()) {
            if (hits.size() >= MAX_RESULTS) {
                break;
            }
            hits.add(new RagSearchResult.RagHit(chunk.chunkId(), chunk.deptId(), chunk.title(),
                    chunk.score(), chunk.content()));
        }
        List<RagSearchResult.MemoryItem> memory = new ArrayList<>();
        for (MemoryHit hit : rag.memoryHits()) {
            if (hit == null || hit.type() == null || !hit.type().startsWith("background")
                    || hit.value() == null || hit.value().isBlank()) {
                continue;
            }
            memory.add(new RagSearchResult.MemoryItem(hit.id(), hit.type(), hit.key(),
                    hit.value().strip(), hit.score()));
        }
        List<RagSearchResult.ParentContextItem> parentContexts = new ArrayList<>();
        for (ParentContextHit parent : rag.parentContexts()) {
            if (parent == null || parent.content() == null || parent.content().isBlank()) {
                continue;
            }
            parentContexts.add(new RagSearchResult.ParentContextItem(
                    parent.parentId(), parent.docId(), parent.title(), parent.content(), parent.score()));
        }
        RagSearchResult result = new RagSearchResult(query, hits, memory, parentContexts, rag);
        String json = fullResultJson(result, false);
        log.info("[tool={}] 检索完成：query={}｜命中 {} 条｜父块 {} 条｜背景 {} 条｜候选 {}｜改写 {}｜耗时取证阈值 {}",
                NAME, abbreviate(query, 60), hits.size(), parentContexts.size(), memory.size(),
                rag.chunks().size(), abbreviate(rag.rewrittenQuery(), 60), rag.memoryThreshold());
        return ToolExecution.okRag(json, result);
    }

    /**
     * 完整结果 JSON（轨迹与工具消息共用结构）。
     *
     * @param truncated 是否被当前轮证据预算截断；轨迹里恒为 false（保存完整结果）
     */
    public String fullResultJson(RagSearchResult result, boolean truncated) {
        return serializeResultJson(objectMapper, result, truncated);
    }

    /** 完整结果 JSON（轨迹与工具消息共用结构）：不传独立父块截断状态 */
    public static String serializeResultJson(ObjectMapper mapper, RagSearchResult result, boolean truncated) {
        ObjectNode root = mapper.createObjectNode();
        root.put("query", result.query());
        ArrayNode results = root.putArray("results");
        for (RagSearchResult.RagHit hit : result.hits()) {
            ObjectNode node = results.addObject();
            node.put("chunkId", hit.chunkId());
            node.put("title", hit.title());
            node.put("score", hit.score());
            node.put("content", hit.content());
        }
        ArrayNode memory = root.putArray("memory");
        for (RagSearchResult.MemoryItem item : result.memory()) {
            memory.add(item.value());
        }
        writeParentContexts(root, result.parentContexts());
        root.put("truncated", truncated);
        return root.toString();
    }

    /** 向工具结果 JSON 追加独立父块背景分区（轨迹与回放共用口径，空集合不写字段） */
    public static void writeParentContexts(ObjectNode root, List<RagSearchResult.ParentContextItem> parents) {
        writeParentContexts(root, parents, false);
    }

    /** 向工具结果 JSON 追加独立父块背景分区（空集合不写任何背景字段，可选带出截断标记） */
    public static void writeParentContexts(ObjectNode root, List<RagSearchResult.ParentContextItem> parents,
                                           boolean parentTruncated) {
        if (parents == null || parents.isEmpty()) {
            return;
        }
        root.put("backgroundNote", EvidenceBudget.PARENT_CONTEXT_NOTICE);
        ArrayNode backgrounds = root.putArray("backgroundContexts");
        for (RagSearchResult.ParentContextItem parent : parents) {
            ObjectNode node = backgrounds.addObject();
            node.put("parentId", parent.parentId());
            node.put("title", parent.title());
            node.put("content", parent.content());
        }
        if (parentTruncated) {
            root.put("backgroundTruncated", true);
        }
    }

    private String abbreviate(String text, int max) {
        if (text == null) {
            return "";
        }
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }
}

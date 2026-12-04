package com.guide.chat.tool;

/**
 * 一次工具执行的结果。
 *
 * @param ok           是否成功；false 时 {@code resultJson} 为空，由循环统一生成错误 JSON
 * @param resultJson   工具完整结果 JSON（原样进轨迹；给模型的版本可能被 7k 预算截断）
 * @param ragSearch    rag_search 的结构化结果（其他工具为 null）；循环据此去重/编号/截断
 * @param errorMessage 失败原因（进轨迹 error_msg 与错误 tool 消息）
 */
public record ToolExecution(boolean ok, String resultJson, RagSearchResult ragSearch, String errorMessage) {

    public static ToolExecution ok(String resultJson) {
        return new ToolExecution(true, resultJson, null, null);
    }

    public static ToolExecution okRag(String resultJson, RagSearchResult ragSearch) {
        return new ToolExecution(true, resultJson, ragSearch, null);
    }

    public static ToolExecution error(String message) {
        return new ToolExecution(false, null, null, message);
    }

    /** 带结构化错误 JSON 的失败结果（如代挂业务硬拒绝，模型需读取 errorCode / top3 等结构化字段） */
    public static ToolExecution error(String message, String resultJson) {
        return new ToolExecution(false, resultJson, null, message);
    }
}

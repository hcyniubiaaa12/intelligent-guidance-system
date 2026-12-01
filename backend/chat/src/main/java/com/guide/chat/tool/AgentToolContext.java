package com.guide.chat.tool;

import com.guide.rag.dto.RagRequest;

/**
 * 工具执行上下文（每轮一份）：工具实现只读它需要的东西，不从全局取用户/会话。
 *
 * @param userId     当前登录用户（recent_visits 之类工具由服务端注入，模型不能指定）
 * @param sessionId  当前会话
 * @param ragRequest 已装配好的检索上下文模板（档案 / 偏好 / 部位 / 候选科室 / 记忆端口 / topK·topN）；
 *                   rag_search 只替换其中的 query，其余原样复用
 */
public record AgentToolContext(String userId, String sessionId, RagRequest ragRequest) {
}

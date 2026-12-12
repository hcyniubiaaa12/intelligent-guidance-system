package com.guide.chat.dto;

/**
 * SSE 事件协议载荷（链路 A）：session → delta → (question | info | result) → done，异常走 error。
 * notice（处置提示）可出现在任意位置，不改变主流程形态；muted（进入禁言）是终态分支，
 * 只发 session → muted → done，不再生成助手回复。
 * 形态见 `docs/architecture/链路A-导诊对话.md` 对齐点；前端按事件名分发渲染。
 */
public final class SseEvents {

    private SseEvents() {
    }

    /** 事件名常量（与前端 sse 客户端一一对应） */
    public static final String SESSION = "session";
    public static final String DELTA = "delta";
    public static final String QUESTION = "question";
    public static final String INFO = "info";
    public static final String RESULT = "result";
    public static final String NOTICE = "notice";
    public static final String MUTED = "muted";
    public static final String DONE = "done";
    public static final String ERROR = "error";

    // —— agent 工具循环新增事件（旧八事件语义不变；前端未知事件静默忽略） ——
    /** 阶段提示：analyzing（分析）/ tool（调用工具）/ answering（生成回答）；不展示思维链 */
    public static final String STATUS = "status";
    /** 工具调用开始（评测与排障用，前端可忽略） */
    public static final String TOOL_CALL = "tool_call";
    /** 工具调用结束（ok=false 表示工具错误或预算拒绝） */
    public static final String TOOL_RESULT = "tool_result";
    /** 本轮元信息：模型往返数 / 工具数 / 检索数 / token / 耗时 / 是否降级 / 解析是否成功 */
    public static final String META = "meta";
    /** 患者主动暂停：断点已持久化至 MySQL，后续可从断点继续执行 */
    public static final String PAUSED = "paused";

    /**
     * 建流即发：本轮流所属会话 id（前端续聊时回传）+ **本轮是否该会话的首条主诉**。
     *
     * <p>{@code firstTurn} 是**后端对会话状态的判定结果**，前端据此对齐"是不是新的一次就诊"，
     * 不必自己拿 {@code sessionId} 有没有来推。
     *
     * <p>注意它的边界：事件是**服务端 → 客户端**，所以它<strong>无法</strong>决定同一轮请求体里要不要带
     * {@code parts}（顺序上不可能）。带不带声明由前端按自己的状态决定，**接不接纳**由后端裁决
     * （{@code ChatService.resolveParts}：非首轮一律丢弃，有日志）。
     */
    public record SessionEvent(String sessionId, boolean firstTurn) {
    }

    /** 流式增量文本（逐字渲染同一气泡） */
    public record DeltaEvent(String sessionId, String text) {
    }

    /** 信息不足的追问（不产生 result） */
    public record QuestionEvent(String sessionId, String content, int askRound) {
    }

    /**
     * 资料回答（2026-09-30 加）：患者问的是知识库内容而不是描述症状，系统如实复述片段作答。
     * 它不是追问（不占追问轮次、不推进会话状态），也不是结论（不推荐科室、无 result）。
     *
     * <p>与 {@link QuestionEvent} 同构：内容已随 delta 流进气泡，本事件只是「这条气泡属资料回答」
     * 的定性标记——前端据此换标签，**不重复渲染**。
     */
    public record InfoEvent(String sessionId, String content) {
    }

    /**
     * 处置提示（敏感词累计触发的警告）：
     * 前端**单独成一条气泡**——混进回答的 delta 里会被读成诊断结论的一部分。
     * 注意它本身不是拦截开关：禁止词命中本就拦下本轮（观察词命中不拦，见 SensitiveGuard）。
     */
    public record NoticeEvent(String sessionId, String content) {
    }

    /**
     * 发言限制（临时禁言）：本轮不进入导诊，前端把输入区切换为禁用态并倒计时。
     *
     * <p>载荷带**剩余秒数**而不是让前端解析文案或自行比较时钟：服务端是唯一事实源，
     * 前端按本地时钟递减，到期再查 {@code GET /api/chat/restriction} 确认。
     * {@code message} 是输入栏的说明文案（{@code prompts.chat.mute-reply}），不是助手气泡。
     */
    public record MutedEvent(String sessionId, String muteUntil, long remainingSeconds, String message) {
    }

    /** 收尾（正常结束；error 时也可能收到 done 以便前端收尾） */
    public record DoneEvent(String sessionId, boolean hasResult) {
    }

    /** 兜底错误：文案说清原因与下一步，不道歉不模糊 */
    public record ErrorEvent(String sessionId, String message) {
    }

    /**
     * 阶段提示（agent）。
     *
     * @param stage analyzing / tool / answering
     * @param tool  仅 stage=tool 时有值：正在调用的工具名；其余为 null
     */
    public record StatusEvent(String sessionId, String stage, String tool) {
    }

    /** 工具调用开始 */
    public record ToolCallEvent(String sessionId, String callId, String tool) {
    }

    /**
     * 工具调用结束（ok=false 表示工具错误或预算拒绝）。
     * {@code payload} 仅对需要面向患者做结构化卡片展示的轻量只读工具（如 {@code recent_visits}）填值；
     * {@code rag_search} 等内部大结果一律为 {@code null}，不把召回片段灌进 SSE。
     */
    public record ToolResultEvent(String sessionId, String callId, String tool, boolean ok,
                                  long latencyMs, Object payload) {

        /** 兼容不带结构化载荷的既有构造 */
        public ToolResultEvent(String sessionId, String callId, String tool, boolean ok, long latencyMs) {
            this(sessionId, callId, tool, ok, latencyMs, null);
        }
    }

    /**
     * 本轮元信息（agent）。{@code fallback=true} 表示本轮已降级旧链路（矩阵见
     * {@link com.guide.chat.service.AgentLoopService}）；token 与缓存命中数缺失时为 null
     * （服务端未返回 usage 字段），不编造。每轮恰好发一次。
     */
    public record MetaEvent(String sessionId, int llmCalls, int toolCalls, int retrievals,
                            Integer promptTokens, Integer completionTokens, Integer promptCacheHitTokens,
                            long latencyMs, boolean fallback, boolean parseOk) {

        /** 兼容不带缓存命中数的既有构造 */
        public MetaEvent(String sessionId, int llmCalls, int toolCalls, int retrievals,
                         Integer promptTokens, Integer completionTokens, long latencyMs,
                         boolean fallback, boolean parseOk) {
            this(sessionId, llmCalls, toolCalls, retrievals, promptTokens, completionTokens, null,
                    latencyMs, fallback, parseOk);
        }
    }

    /** 断点暂停事件：携带断点编号、暂停阶段、已向患者展示的半段正文及是否可续跑 */
    public record PausedEvent(String sessionId, String checkpointId, String stage,
                              String partialReply, boolean resumable) {
    }
}

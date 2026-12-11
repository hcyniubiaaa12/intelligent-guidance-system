package com.guide.chat.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Agent 工具循环的运行参数（配置文件，**不进 sys_config、不占管理端白名单**）。
 *
 * <p>为什么走 application.yml 而不是 {@code sys_config}：这些是"整个链路怎么跑"的形态开关
 * （开关、预算、超时），改一次要重启；它们不是管理端可调的问答口径，也没有管理端页面。
 * 回滚/基线评测用启动参数 {@code --agent.enabled=false} 或改 local 配置后重启。
 *
 * <p>默认值与 spec/design 一致：最多 5 次工具、3 次检索、6 次模型往返，
 * 当前轮子块证据 5000 token、父块背景上下文 8000 token，软 20s、硬 30s。
 */
@Data
@Component
@ConfigurationProperties(prefix = "agent")
public class AgentProperties {

    /** 总开关：false 时完全走旧链路（LegacyGuidePipeline），行为与今天一致 */
    private boolean enabled = true;

    /**
     * 终态结构化输出模式：
     * <ul>
     *   <li>{@code tool}（默认，工单 D8）：三分终态 Function Calling（{@code ask_followup} /
     *       {@code answer_info} / {@code submit_recommendation}）+ 首字段 {@code reply} 实时流式提取，
     *       偶发未调终态工具或参数异常时无缝回落既有 JSON Mode 补判与无错降级；</li>
     *   <li>{@code marker}：传统 {@code ---RESULT---} 文本分隔符模式，用于回滚与基线对比评测。</li>
     * </ul>
     */
    private String terminalMode = "tool";

    /** 是否启用终态 Function Calling 工具模式 */
    public boolean isTerminalToolMode() {
        return !"marker".equalsIgnoreCase(terminalMode);
    }

    /** 单轮最多工具调用次数（含未知工具/参数非法等错误调用） */
    private int maxToolCalls = 5;

    /** 单轮最多 rag_search 次数 */
    private int maxRetrievals = 3;

    /** 单轮最多模型往返次数（含决策调用与最终回答调用） */
    private int maxLlmRounds = 6;

    /** 当前轮新检索子块证据的 token 预算（只约束本轮，历史不计入） */
    private int evidenceTokenBudget = 5000;

    /** Agent 链路是否启用父块背景上下文（可在不重切文档的前提下独立关闭用于对比评测） */
    private boolean parentContextEnabled = true;

    /** 当前轮父块背景上下文的独立 token 预算（不挤占子块主预算，触顶不阻断后续检索） */
    private int parentContextTokenBudget = 8000;

    /** 软超时：到达后注入"请收尾"，下一次调用不再带工具 */
    private long timeSoftMs = 20_000L;

    /** 硬超时：到达后强制结束，本轮无最终回答则 error + done */
    private long timeHardMs = 30_000L;

    /** 写工具执行前硬超时余量门槛（毫秒）：剩余硬超时低于该值时直接拒绝执行写库并短路提示 */
    private long writeToolMinRemainingMs = 2_000L;
}

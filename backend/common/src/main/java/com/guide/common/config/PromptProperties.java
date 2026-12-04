package com.guide.common.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 提示词配置（prompts.yml，随应用启动加载：见 application.yml 的 spring.config.import）。
 *
 * <p>提示词外置的理由：它是导诊质量的直接杠杆（改一句话就影响推荐与追问质量），
 * 迭代时不应该改 Java 代码、重新编译；同时让「输出协议」这类约定集中在一处可审。
 *
 * <p>模板占位符用 {xxx}，由各调用方替换；启动时校验必填项与占位符，配错立即失败而不是等第一次导诊。
 */
@Slf4j
@Data
@Component
@ConfigurationProperties(prefix = "prompts")
public class PromptProperties {

    /** 结论分隔符占位符：实际值取自 AnswerParser.MARKER（协议由代码固定，提示词只引用） */
    public static final String PLACEHOLDER_MARKER = "{marker}";
    public static final String PLACEHOLDER_KNOWLEDGE = "{knowledge}";
    public static final String PLACEHOLDER_DEPTS = "{depts}";
    public static final String PLACEHOLDER_EXTRA = "{extra}";
    /** 患者健康档案（待注入背景，可选；为空时整段不出现） */
    public static final String PLACEHOLDER_PROFILE = "{profile}";
    /** 长期记忆（偏好 + 按需召回的稳定背景，可选；为空时整段不出现） */
    public static final String PLACEHOLDER_MEMORY = "{memory}";
    /** 患者在人体图上标明的部位（部位声明，可选；为空时整段不出现） */
    public static final String PLACEHOLDER_PARTS = "{parts}";
    /** agent 工具规则（旧链路传空串；agent 链路传 prompts.agent.tool-rules） */
    public static final String PLACEHOLDER_TOOL_RULES = "{tool_rules}";
    /** agent 动态背景里的「必须检索」安全下限提示（仅医疗/症状类轮次出现） */
    public static final String PLACEHOLDER_MUST_RETRIEVE = "{must_retrieve}";
    /** agent 动态背景里的「当前会话最新结论卡」可代挂摘要（可选；为空时整段消失） */
    public static final String PLACEHOLDER_LATEST_CARD = "{latest_card}";
    public static final String PLACEHOLDER_DIALOGUE = "{dialogue}";
    /** 禁言话术里的剩余分钟数 */
    public static final String PLACEHOLDER_MINUTES = "{minutes}";
    /** 模型切（链路 B）的片段分隔符——与结论分隔符同理，是代码侧协议常量 */
    public static final String PLACEHOLDER_SEPARATOR = "{separator}";
    /** 模型切的目标长度 */
    public static final String PLACEHOLDER_TARGET = "{target}";
    /** 模型切的单片段上限 */
    public static final String PLACEHOLDER_MAX = "{max}";
    /** 待处理的长文本（模型切 / 术语抽取共用同一占位符） */
    public static final String PLACEHOLDER_TEXT = "{text}";
    /** 回流合成 chunk：症状原文 */
    public static final String PLACEHOLDER_SYMPTOM = "{symptom}";
    /** 回流合成 chunk：主科室名 */
    public static final String PLACEHOLDER_MAIN_DEPT = "{mainDept}";
    /** 回流合成 chunk：交叉科室说明（可为空） */
    public static final String PLACEHOLDER_CROSS_DEPTS = "{crossDepts}";
    /** 记忆合并：既有偏好清单 */
    public static final String PLACEHOLDER_EXISTING = "{existing}";
    /** 记忆合并：本批新偏好清单 */
    public static final String PLACEHOLDER_INCOMING = "{incoming}";
    /** 记忆扩写：背景的键 / 值 / 患者原话 / 对话上下文（上下文只用于理解说法，不得新增事实） */
    public static final String PLACEHOLDER_ENRICH_KEY = "{key}";
    public static final String PLACEHOLDER_ENRICH_VALUE = "{value}";
    public static final String PLACEHOLDER_ENRICH_QUOTE = "{quote}";
    public static final String PLACEHOLDER_ENRICH_CONTEXT = "{context}";
    /** 记忆判重：待判条目清单（1..N，带 [偏好] / [背景] 分组标注） */
    public static final String PLACEHOLDER_DEDUP_ITEMS = "{items}";
    /** 记忆判重：生效旧记忆清单（1..M，带 [偏好] / [背景] 分组标注） */
    public static final String PLACEHOLDER_DEDUP_MEMORIES = "{memories}";

    private Diagnosis diagnosis = new Diagnosis();

    /** agent 工具循环的提示词片段（与主模板同源；旧链路不渲染它） */
    private Agent agent = new Agent();

    private Rewrite rewrite = new Rewrite();

    private Chat chat = new Chat();

    private Split split = new Split();

    private Feedback feedback = new Feedback();

    private TermExtract termExtract = new TermExtract();

    private MemoryExtract memoryExtract = new MemoryExtract();

    private MemoryMerge memoryMerge = new MemoryMerge();

    private MemoryEnrich memoryEnrich = new MemoryEnrich();

    private MemoryDedup memoryDedup = new MemoryDedup();

    /** 导诊主提示词（rag 检索层拼装） */
    @Data
    public static class Diagnosis {
        /**
         * 旧链路主模板（{@code agent.enabled=false} 与 agent 降级共用）。
         * 必含 {knowledge} {profile} {memory} {parts} {depts} {marker} {extra} {tool_rules}；
         * **保持逐字不变**，它是回滚与基线评测的锚点。
         */
        private String systemTemplate;

        /**
         * agent 链路的静态 system 模板：身份 + 硬约束 + 输出格式。
         *
         * <p>只允许两个常量占位符：{marker} 与 {tool_rules}；**不得**出现任何按请求变化的值
         * （科室清单、档案、记忆、部位、检索要求）。启动校验会直接拒绝动态占位符——
         * 一旦混进来，DeepSeek 的前缀缓存会整段失效，而且没有任何报错。
         */
        private String agentSystemTemplate;

        /**
         * agent 链路的动态背景模板：放在历史之后、当前用户消息之前的一条普通消息。
         *
         * <p>承载候选科室 / 健康档案 / 长期记忆 / 已标部位 / 必须检索提示 / 强制结论约束；
         * 每个可选块为空时连同标题与前后换行整体消失。
         */
        private String agentContextTemplate;

        /**
         * agent 终态工具模式（{@code agent.terminal-mode=tool}）的静态 system 模板：
         * 逐字节稳定，只允许常量占位符 {@code {tool_rules}}，严禁混入动态占位符或结论分隔符。
         */
        private String agentToolSystemTemplate;

        /**
         * agent 终态工具模式（{@code agent.terminal-mode=tool}）的动态背景模板：
         * 与 {@code agentContextTemplate} 同构，末尾提醒调用三个终态工具之一结束本轮。
         */
        private String agentToolContextTemplate;
    }

    /**
     * agent 工具规则：只有 agent 链路把它填进 {@code {tool_rules}}，旧链路传空串——
     * 主模板只有一份，两条路不会各维护一套措辞。
     */
    @Data
    public static class Agent {
        private String toolRules;

        /** 终态工具模式（{@code agent.terminal-mode=tool}）下的路由与结束工具规则 */
        private String terminalToolRules;

        /**
         * 漏协议补判指令：终答有可见正文但漏写结论 JSON 时，后台 JSON Mode 只补结构化尾巴。
         *
         * <p>放在配置里而不是 Java 常量：它与主提示词同属导诊质量杠杆，改措辞不该改代码。
         * **不得包含结论分隔符占位符**——正文已经展示给患者，补判只回 JSON。启动校验保证非空。
         */
        private String repairInstruction;
    }

    /** 多轮查询改写提示词 */
    @Data
    public static class Rewrite {
        private String system;
        /** 必含 {dialogue} */
        private String userTemplate;
    }

    /** 对话链路话术（chat 层） */
    @Data
    public static class Chat {
        /** 规则硬门槛的模板追问（主诉连部位+症状都没有时） */
        private String templateQuestion;
        /**
         * 第二档模板追问（本会话已经回过一次模板追问之后改用）：
         * 连发无效输入时别让患者看到同一句话复读，换成带示例的引导。**必填**——
         * 缺省会静默退回第一档、复读机照旧，正是这条配置要治的症状。
         */
        private String templateQuestionRepeat;
        /** 敏感词拦截话术：固定引导，不道歉不模糊 */
        private String blockedReply;
        /** 敏感词累计触发的警告（不阻断本轮，另起一条气泡） */
        private String warnReply;
        /** 禁言提示：必含 {minutes} */
        private String muteReply;
    }

    /**
     * 文档切分·模型切（链路 B）：给一段**没有标题块**的长文本，让模型只给**边界**。
     *
     * <p>与导诊提示词同源的理由一样——切分质量直接就是检索质量（`chunk_broken` 是根因表里
     * 第一项），迭代时不该改 Java 代码。
     */
    @Data
    public static class Split {
        /** 必含 {separator} {target} {max} */
        private String system;
        /** 必含 {text} */
        private String userTemplate;
    }

    /**
     * 回流合成 chunk（链路 C）：管理员 approve 前生成的鉴别诊断文本。
     *
     * <p>与导诊提示词同源——它会进知识库、被 RAG 检索到，改一句话就影响同类主诉的推荐，
     * 迭代时不该改 Java 代码。
     */
    @Data
    public static class Feedback {
        private String system;
        /** 必含 {symptom} {mainDept} {crossDepts} */
        private String userTemplate;
        /** LLM 失败时的兜底，必含同样三个占位符 */
        private String fallbackTemplate;
    }

    /**
     * 术语抽取（链路 B 入库即抽取）：给一批切片，要它只给**部位 / 症状**术语与类型。
     *
     * <p>与切分提示词同理——抽取口径（收哪些词、怎么判 part / symptom）直接决定白名单候选池的质量，
     * 迭代时不该改 Java 代码。输出协议由 {@code TermExtractor} 解析，提示词只负责说清要求。
     */
    @Data
    public static class TermExtract {
        private String system;
        /** 必含 {text} */
        private String userTemplate;
    }

    /**
     * 长期记忆抽取（memory 模块，P1）：给一段对话，只抽**偏好 / 稳定背景 / 档案候选**。
     *
     * <p>提示词只收 {@code {dialogue}}——旧记忆不再进入抽取，判重是独立的 {@code memory-dedup} 调用。
     * 输出协议由 {@code MemoryExtractor} 解析；校验（原话、置信度、否定句、禁止推断）
     * 在代码侧统一做，提示词只负责说清口径——两边都做，是因为模型不遵守协议时代码要能兜住。
     */
    @Data
    public static class MemoryExtract {
        private String system;
        /** 必含 {dialogue} */
        private String userTemplate;
    }

    /** 偏好满额时的合并去重提示词：输入既有与新抽到的偏好（均为「键：值」），只要合并后的清单 */
    @Data
    public static class MemoryMerge {
        private String system;
        /** 必含 {existing} {incoming} */
        private String userTemplate;
    }

    /**
     * 稳定背景的检索扩展文本（患者手动改值后异步补一次）。
     *
     * <p>只给条目本身的 key / value / quote，不给整段对话——扩写的职责是「同一件事的别的说法」，
     * 不是「补充背景」，看整段对话只会把当次主诉的病程、用药写进检索文本。
     */
    @Data
    public static class MemoryEnrich {
        private String system;
        /** 必含 {key} {value} {quote} */
        private String userTemplate;
    }

    /**
     * 记忆判重（独立于抽取的一次调用）：输入「待判条目」与「生效旧记忆」两份分开编号的清单，
     * 每条只回 {@code item} / {@code action} / {@code target} 三个结论字段。
     *
     * <p>与抽取拆开，是为了改判重口径时不改变抽取输出的 value；提示词不回写内容，
     * 让 value 只有一个来源（抽取）。
     */
    @Data
    public static class MemoryDedup {
        private String system;
        /** 必含 {items} {memories} */
        private String userTemplate;
    }

    @PostConstruct
    void validate() {
        require(diagnosis.getSystemTemplate(), "prompts.diagnosis.system-template",
                List.of(PLACEHOLDER_KNOWLEDGE, PLACEHOLDER_PROFILE, PLACEHOLDER_MEMORY, PLACEHOLDER_PARTS,
                        PLACEHOLDER_DEPTS, PLACEHOLDER_MARKER, PLACEHOLDER_EXTRA, PLACEHOLDER_TOOL_RULES));
        require(diagnosis.getAgentSystemTemplate(), "prompts.diagnosis.agent-system-template",
                List.of(PLACEHOLDER_MARKER, PLACEHOLDER_TOOL_RULES));
        forbid(diagnosis.getAgentSystemTemplate(), "prompts.diagnosis.agent-system-template",
                List.of(PLACEHOLDER_KNOWLEDGE, PLACEHOLDER_PROFILE, PLACEHOLDER_MEMORY, PLACEHOLDER_PARTS,
                        PLACEHOLDER_DEPTS, PLACEHOLDER_EXTRA, PLACEHOLDER_MUST_RETRIEVE, PLACEHOLDER_LATEST_CARD));
        require(diagnosis.getAgentContextTemplate(), "prompts.diagnosis.agent-context-template",
                List.of(PLACEHOLDER_DEPTS, PLACEHOLDER_PROFILE, PLACEHOLDER_MEMORY, PLACEHOLDER_PARTS,
                        PLACEHOLDER_LATEST_CARD, PLACEHOLDER_MUST_RETRIEVE, PLACEHOLDER_EXTRA));
        require(diagnosis.getAgentToolSystemTemplate(), "prompts.diagnosis.agent-tool-system-template",
                List.of(PLACEHOLDER_TOOL_RULES));
        forbid(diagnosis.getAgentToolSystemTemplate(), "prompts.diagnosis.agent-tool-system-template",
                List.of(PLACEHOLDER_KNOWLEDGE, PLACEHOLDER_PROFILE, PLACEHOLDER_MEMORY, PLACEHOLDER_PARTS,
                        PLACEHOLDER_DEPTS, PLACEHOLDER_EXTRA, PLACEHOLDER_MUST_RETRIEVE, PLACEHOLDER_LATEST_CARD));
        require(diagnosis.getAgentToolContextTemplate(), "prompts.diagnosis.agent-tool-context-template",
                List.of(PLACEHOLDER_DEPTS, PLACEHOLDER_PROFILE, PLACEHOLDER_MEMORY, PLACEHOLDER_PARTS,
                        PLACEHOLDER_LATEST_CARD, PLACEHOLDER_MUST_RETRIEVE, PLACEHOLDER_EXTRA));
        require(agent.getToolRules(), "prompts.agent.tool-rules", List.of());
        require(agent.getTerminalToolRules(), "prompts.agent.terminal-tool-rules", List.of());
        require(agent.getRepairInstruction(), "prompts.agent.repair-instruction", List.of());
        require(rewrite.getSystem(), "prompts.rewrite.system", List.of());
        require(rewrite.getUserTemplate(), "prompts.rewrite.user-template", List.of(PLACEHOLDER_DIALOGUE));
        require(chat.getTemplateQuestion(), "prompts.chat.template-question", List.of());
        require(chat.getTemplateQuestionRepeat(), "prompts.chat.template-question-repeat", List.of());
        require(chat.getBlockedReply(), "prompts.chat.blocked-reply", List.of());
        require(chat.getWarnReply(), "prompts.chat.warn-reply", List.of());
        require(chat.getMuteReply(), "prompts.chat.mute-reply", List.of(PLACEHOLDER_MINUTES));
        require(split.getSystem(), "prompts.split.system",
                List.of(PLACEHOLDER_SEPARATOR, PLACEHOLDER_TARGET, PLACEHOLDER_MAX));
        require(split.getUserTemplate(), "prompts.split.user-template", List.of(PLACEHOLDER_TEXT));
        List<String> feedbackPlaceholders = List.of(
                PLACEHOLDER_SYMPTOM, PLACEHOLDER_MAIN_DEPT, PLACEHOLDER_CROSS_DEPTS);
        require(feedback.getSystem(), "prompts.feedback.system", List.of());
        require(feedback.getUserTemplate(), "prompts.feedback.user-template", feedbackPlaceholders);
        require(feedback.getFallbackTemplate(), "prompts.feedback.fallback-template", feedbackPlaceholders);
        require(termExtract.getSystem(), "prompts.term-extract.system", List.of());
        require(termExtract.getUserTemplate(), "prompts.term-extract.user-template", List.of(PLACEHOLDER_TEXT));
        require(memoryExtract.getSystem(), "prompts.memory-extract.system", List.of());
        require(memoryExtract.getUserTemplate(), "prompts.memory-extract.user-template",
                List.of(PLACEHOLDER_DIALOGUE));
        require(memoryMerge.getSystem(), "prompts.memory-merge.system", List.of());
        require(memoryMerge.getUserTemplate(), "prompts.memory-merge.user-template",
                List.of(PLACEHOLDER_EXISTING, PLACEHOLDER_INCOMING));
        require(memoryEnrich.getSystem(), "prompts.memory-enrich.system", List.of());
        require(memoryEnrich.getUserTemplate(), "prompts.memory-enrich.user-template",
                List.of(PLACEHOLDER_ENRICH_KEY, PLACEHOLDER_ENRICH_VALUE,
                        PLACEHOLDER_ENRICH_QUOTE, PLACEHOLDER_ENRICH_CONTEXT));
        require(memoryDedup.getSystem(), "prompts.memory-dedup.system", List.of());
        require(memoryDedup.getUserTemplate(), "prompts.memory-dedup.user-template",
                List.of(PLACEHOLDER_DEDUP_ITEMS, PLACEHOLDER_DEDUP_MEMORIES));
        log.info("提示词配置已加载：{}", "prompts.yml");
    }

    private void require(String template, String key, List<String> placeholders) {
        if (!StringUtils.hasText(template)) {
            throw new IllegalStateException("提示词未配置：" + key + "（检查 resources/prompts.yml）");
        }
        for (String placeholder : placeholders) {
            if (!template.contains(placeholder)) {
throw new IllegalStateException("提示词 " + key + " 缺少占位符 " + placeholder
                        + "——该占位符承载的内容（知识片段/档案背景/已标部位/科室范围/结论分隔符/轮次约束）会静默丢失");
            }
        }
    }

    /**
     * 静态模板禁止出现的动态占位符：混进来会让逐字节稳定性失效（缓存整段 miss），
     * 且渲染时该段会静默丢失或漏填，必须在启动时就失败。
     */
    private void forbid(String template, String key, List<String> placeholders) {
        for (String placeholder : placeholders) {
            if (template.contains(placeholder)) {
                throw new IllegalStateException("提示词 " + key + " 不得包含动态占位符 " + placeholder
                        + "——该模板必须逐字节稳定，动态内容请放进 prompts.diagnosis.agent-context-template");
            }
        }
    }

    /** 替换占位符（模板里的 JSON 花括号不含这些关键字，不会被误替换） */
    public static String render(String template, String placeholder, String value) {
        return template.replace(placeholder, value == null ? "" : value);
    }
}

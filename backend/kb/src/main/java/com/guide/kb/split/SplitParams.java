package com.guide.kb.split;

import com.guide.auth.service.SysConfigService;

/**
 * 切分参数（走 `sys_config`，管理端可调）。
 *
 * <p>对齐参考项目（{@code DocumentStrategyServiceImpl}）的四类策略参数：
 * <ul>
 *   <li><b>结构切</b>（{@code structureEnabled}）：按标题划分小节边界，父块在小节内聚合</li>
 *   <li><b>语义切</b>（{@code semanticEnabled} + {@code semanticMinChars}/{@code semanticMaxChars}/
 *       {@code semanticSimilarityThreshold} + 父块区间）：按句间词汇 Jaccard 重合度找主题断点，切完不补重叠</li>
 *   <li><b>递归切</b>（{@code targetLength}/{@code maxLength}/{@code overlapLength}）：四级分隔符降级 + 尾部重叠（无条件兜底）</li>
 *   <li><b>模型切</b>（{@code llmEnabled}/{@code modelMinLength}/{@code llmMaxChars}）：无标题超长正文先按上限预拆再调模型给边界</li>
 * </ul>
 */
public record SplitParams(
        int targetLength,
        int maxLength,
        int modelMinLength,
        boolean parentEnabled,
        int parentMaxLength,
        int overlapLength,
        boolean structureEnabled,
        boolean semanticEnabled,
        int semanticMinChars,
        int semanticMaxChars,
        double semanticSimilarityThreshold,
        int parentSemanticMinChars,
        int parentSemanticMaxChars,
        int parentOverlapChars,
        boolean llmEnabled,
        int llmMaxChars
) {

    public static final int DEFAULT_TARGET_LENGTH = SysConfigService.DEFAULT_CHUNK_TARGET_LENGTH;
    public static final int DEFAULT_MAX_LENGTH = SysConfigService.DEFAULT_CHUNK_MAX_LENGTH;
    public static final int DEFAULT_MODEL_MIN_LENGTH = SysConfigService.DEFAULT_CHUNK_MODEL_MIN_LENGTH;
    public static final boolean DEFAULT_PARENT_ENABLED = true;
    public static final int DEFAULT_PARENT_MAX_LENGTH = SysConfigService.DEFAULT_KB_PARENT_MAX_LENGTH;
    public static final int DEFAULT_OVERLAP_LENGTH = SysConfigService.DEFAULT_CHUNK_RECURSIVE_OVERLAP_CHARS;
    public static final boolean DEFAULT_STRUCTURE_ENABLED = SysConfigService.DEFAULT_CHUNK_STRUCTURE_ENABLED;
    public static final boolean DEFAULT_SEMANTIC_ENABLED = SysConfigService.DEFAULT_CHUNK_SEMANTIC_ENABLED;
    public static final int DEFAULT_SEMANTIC_MIN_CHARS = SysConfigService.DEFAULT_CHUNK_SEMANTIC_MIN_CHARS;
    public static final int DEFAULT_SEMANTIC_MAX_CHARS = SysConfigService.DEFAULT_CHUNK_SEMANTIC_MAX_CHARS;
    public static final double DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD =
            SysConfigService.DEFAULT_CHUNK_SEMANTIC_SIMILARITY_THRESHOLD;
    public static final int DEFAULT_PARENT_SEMANTIC_MIN_CHARS = SysConfigService.DEFAULT_CHUNK_PARENT_SEMANTIC_MIN_CHARS;
    public static final int DEFAULT_PARENT_SEMANTIC_MAX_CHARS = SysConfigService.DEFAULT_CHUNK_PARENT_SEMANTIC_MAX_CHARS;
    public static final int DEFAULT_PARENT_OVERLAP_CHARS = SysConfigService.DEFAULT_CHUNK_PARENT_OVERLAP_CHARS;
    public static final boolean DEFAULT_LLM_ENABLED = SysConfigService.DEFAULT_CHUNK_LLM_ENABLED;
    public static final int DEFAULT_LLM_MAX_CHARS = SysConfigService.DEFAULT_CHUNK_LLM_MAX_CHARS;

    public SplitParams(int targetLength, int maxLength, int modelMinLength) {
        this(targetLength, maxLength, modelMinLength,
                DEFAULT_PARENT_ENABLED, DEFAULT_PARENT_MAX_LENGTH, 0,
                true, false, DEFAULT_SEMANTIC_MIN_CHARS, DEFAULT_SEMANTIC_MAX_CHARS,
                DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD,
                DEFAULT_PARENT_SEMANTIC_MIN_CHARS, DEFAULT_PARENT_SEMANTIC_MAX_CHARS,
                0, true, DEFAULT_LLM_MAX_CHARS);
    }

    public SplitParams(int targetLength, int maxLength, int modelMinLength,
                       boolean parentEnabled, int parentMaxLength) {
        this(targetLength, maxLength, modelMinLength,
                parentEnabled, parentMaxLength, 0,
                true, false, DEFAULT_SEMANTIC_MIN_CHARS, DEFAULT_SEMANTIC_MAX_CHARS,
                DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD,
                DEFAULT_PARENT_SEMANTIC_MIN_CHARS, DEFAULT_PARENT_SEMANTIC_MAX_CHARS,
                0, true, DEFAULT_LLM_MAX_CHARS);
    }

    public SplitParams(int targetLength, int maxLength, int modelMinLength,
                       boolean parentEnabled, int parentMaxLength, int overlapLength) {
        this(targetLength, maxLength, modelMinLength,
                parentEnabled, parentMaxLength, overlapLength,
                true, false, DEFAULT_SEMANTIC_MIN_CHARS, DEFAULT_SEMANTIC_MAX_CHARS,
                DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD,
                DEFAULT_PARENT_SEMANTIC_MIN_CHARS, DEFAULT_PARENT_SEMANTIC_MAX_CHARS,
                0, true, DEFAULT_LLM_MAX_CHARS);
    }

    public SplitParams {
        targetLength = Math.max(1, targetLength);
        maxLength = Math.max(targetLength, maxLength);
        modelMinLength = Math.max(maxLength, modelMinLength);
        parentMaxLength = Math.max(1, parentMaxLength);
        overlapLength = Math.max(0, Math.min(overlapLength, Math.max(0, maxLength - 1)));
        semanticMinChars = Math.max(1, semanticMinChars);
        semanticMaxChars = Math.max(semanticMinChars, semanticMaxChars);
        if (Double.isNaN(semanticSimilarityThreshold)) {
            semanticSimilarityThreshold = DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD;
        }
        semanticSimilarityThreshold = Math.max(0.0, Math.min(1.0, semanticSimilarityThreshold));
        parentSemanticMinChars = Math.max(1, parentSemanticMinChars);
        parentSemanticMaxChars = Math.max(parentSemanticMinChars, parentSemanticMaxChars);
        parentOverlapChars = Math.max(0, Math.min(parentOverlapChars, Math.max(0, parentMaxLength - 1)));
        llmMaxChars = Math.max(1, llmMaxChars);
    }

    public static SplitParams defaults() {
        return new SplitParams(
                DEFAULT_TARGET_LENGTH,
                DEFAULT_MAX_LENGTH,
                DEFAULT_MODEL_MIN_LENGTH,
                DEFAULT_PARENT_ENABLED,
                DEFAULT_PARENT_MAX_LENGTH,
                DEFAULT_OVERLAP_LENGTH,
                DEFAULT_STRUCTURE_ENABLED,
                DEFAULT_SEMANTIC_ENABLED,
                DEFAULT_SEMANTIC_MIN_CHARS,
                DEFAULT_SEMANTIC_MAX_CHARS,
                DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD,
                DEFAULT_PARENT_SEMANTIC_MIN_CHARS,
                DEFAULT_PARENT_SEMANTIC_MAX_CHARS,
                DEFAULT_PARENT_OVERLAP_CHARS,
                DEFAULT_LLM_ENABLED,
                DEFAULT_LLM_MAX_CHARS);
    }

    /**
     * 从 `sys_config` 读全量四策略参数（管理端可调，保存即失效缓存）。
     */
    public static SplitParams from(SysConfigService config) {
        return new SplitParams(
                config.getInt(SysConfigService.KEY_CHUNK_TARGET_LENGTH, DEFAULT_TARGET_LENGTH),
                config.getInt(SysConfigService.KEY_CHUNK_MAX_LENGTH, DEFAULT_MAX_LENGTH),
                config.getInt(SysConfigService.KEY_CHUNK_MODEL_MIN_LENGTH, DEFAULT_MODEL_MIN_LENGTH),
                true,
                config.getInt(SysConfigService.KEY_KB_PARENT_MAX_LENGTH, DEFAULT_PARENT_MAX_LENGTH),
                config.getInt(SysConfigService.KEY_CHUNK_RECURSIVE_OVERLAP_CHARS, DEFAULT_OVERLAP_LENGTH),
                config.getBoolean(SysConfigService.KEY_CHUNK_STRUCTURE_ENABLED, DEFAULT_STRUCTURE_ENABLED),
                config.getBoolean(SysConfigService.KEY_CHUNK_SEMANTIC_ENABLED, DEFAULT_SEMANTIC_ENABLED),
                config.getInt(SysConfigService.KEY_CHUNK_SEMANTIC_MIN_CHARS, DEFAULT_SEMANTIC_MIN_CHARS),
                config.getInt(SysConfigService.KEY_CHUNK_SEMANTIC_MAX_CHARS, DEFAULT_SEMANTIC_MAX_CHARS),
                config.getDouble(SysConfigService.KEY_CHUNK_SEMANTIC_SIMILARITY_THRESHOLD,
                        DEFAULT_SEMANTIC_SIMILARITY_THRESHOLD),
                config.getInt(SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MIN_CHARS,
                        DEFAULT_PARENT_SEMANTIC_MIN_CHARS),
                config.getInt(SysConfigService.KEY_CHUNK_PARENT_SEMANTIC_MAX_CHARS,
                        DEFAULT_PARENT_SEMANTIC_MAX_CHARS),
                config.getInt(SysConfigService.KEY_CHUNK_PARENT_OVERLAP_CHARS, DEFAULT_PARENT_OVERLAP_CHARS),
                config.getBoolean(SysConfigService.KEY_CHUNK_LLM_ENABLED, DEFAULT_LLM_ENABLED),
                config.getInt(SysConfigService.KEY_CHUNK_LLM_MAX_CHARS, DEFAULT_LLM_MAX_CHARS));
    }

    /** 产出校验的下限：目标长度的四分之一。低于它说明这段被切碎了，语义已经断了 */
    public int minChunkLength() {
        return Math.max(1, targetLength / 4);
    }
}

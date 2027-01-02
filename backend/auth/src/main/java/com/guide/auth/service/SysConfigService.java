package com.guide.auth.service;

import com.guide.auth.entity.SysConfig;
import com.guide.auth.mapper.SysConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行时可调配置（sys_config 字典表，管理端可改）。
 * 链路参数统一从这里读，避免魔法值散落：检索 Top-K/Top-N、追问上限、低置信度阈值等。
 * 读多写少 → 进程内缓存，管理端改参数后调用 {@link #refresh()} 失效重建。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysConfigService {

    public static final String KEY_RETRIEVE_TOP_K = "retrieve.top.k";
    public static final String KEY_RETRIEVE_TOP_N = "retrieve.top.n";
    public static final String KEY_ASK_MAX_ROUNDS = "chat.ask.max.rounds";
    public static final String KEY_LOW_CONFIDENCE = "guide.low.confidence";

    /** 敏感词违规的统计窗口（分钟，滑动窗口） */
    public static final String KEY_SENSITIVE_WINDOW_MINUTES = "sensitive.window.minutes";
    /** 窗口内禁止词命中词次达此值 → 警告 */
    public static final String KEY_SENSITIVE_BANNED_WARN = "sensitive.banned.warn.count";
    /** 窗口内禁止词命中词次达此值 → 禁言 */
    public static final String KEY_SENSITIVE_BANNED_MUTE = "sensitive.banned.mute.count";
    /** 窗口内观察词命中词次达此值 → 警告（观察词不禁言） */
    public static final String KEY_SENSITIVE_WATCH_WARN = "sensitive.watch.warn.count";
    /** 禁言时长（分钟，到期自动解除） */
    public static final String KEY_SENSITIVE_MUTE_MINUTES = "sensitive.mute.minutes";

    /** 切分：目标切片长度（字符），递归切尽量往它靠 */
    public static final String KEY_CHUNK_TARGET_LENGTH = "chunk.target.length";
    /** 切分：单切片上限（字符），超过它必走递归切 */
    public static final String KEY_CHUNK_MAX_LENGTH = "chunk.max.length";
    /** 切分：递归子块尾部重叠长度（字符） */
    public static final String KEY_CHUNK_RECURSIVE_OVERLAP_CHARS = "chunk.recursive.overlap_chars";
    /** 切分：是否启用结构切块（标题分节与父块按小节聚合） */
    public static final String KEY_CHUNK_STRUCTURE_ENABLED = "chunk.structure.enabled";
    /** 切分：是否启用语义切块（句子词汇相似度断点） */
    public static final String KEY_CHUNK_SEMANTIC_ENABLED = "chunk.semantic.enabled";
    /** 切分：语义子块最小长度（字符） */
    public static final String KEY_CHUNK_SEMANTIC_MIN_CHARS = "chunk.semantic.min_chars";
    /** 切分：语义子块最大长度（字符） */
    public static final String KEY_CHUNK_SEMANTIC_MAX_CHARS = "chunk.semantic.max_chars";
    /** 切分：语义合并相似度阈值（0–1） */
    public static final String KEY_CHUNK_SEMANTIC_SIMILARITY_THRESHOLD = "chunk.semantic.similarity_threshold";
    /** 切分：父块语义最小长度（字符） */
    public static final String KEY_CHUNK_PARENT_SEMANTIC_MIN_CHARS = "chunk.parent.semantic_min_chars";
    /** 切分：父块语义最大长度（字符） */
    public static final String KEY_CHUNK_PARENT_SEMANTIC_MAX_CHARS = "chunk.parent.semantic_max_chars";
    /** 切分：父块递归裁切时的重叠长度（字符） */
    public static final String KEY_CHUNK_PARENT_OVERLAP_CHARS = "chunk.parent.overlap_chars";
    /** 切分：是否启用大模型智能切块 */
    public static final String KEY_CHUNK_LLM_ENABLED = "chunk.llm.enabled";
    /** 切分：模型切触发长度（字符），无标题的连续文本达到它才值得花一次模型调用 */
    public static final String KEY_CHUNK_MODEL_MIN_LENGTH = "chunk.model.min.length";
    /** 切分：单次送给智能切块模型的最大字符数 */
    public static final String KEY_CHUNK_LLM_MAX_CHARS = "chunk.llm.max_chars";
    /** 父子块：同一小节内聚合父块的长度上限（字符） */
    public static final String KEY_KB_PARENT_MAX_LENGTH = "kb.parent.max_length";
    /** 入库轮询间隔（秒）：定时任务扫到 running 的解析任务后，隔多久去问一次外部服务 */
    public static final String KEY_INGEST_POLL_INTERVAL_SECONDS = "ingest.poll.interval.seconds";
    /** 单次解析的总超时（分钟）：超了标 failed(retryable)，不无限等下去 */
    public static final String KEY_INGEST_PARSE_TIMEOUT_MINUTES = "ingest.parse.timeout.minutes";

    /** 健康档案：每类标签（既往病史 / 长期用药 / 过敏史）最多可选条数 */
    public static final String KEY_PROFILE_TAG_MAX = "profile.tag.max";
    /** 健康档案：每个「其他」自由文本框最多字数 */
    public static final String KEY_PROFILE_TEXT_MAX = "profile.text.max";
    /** 健康档案：三个「其他」自由文本框合计最多字数（每框上限之外再加一道总量闸） */
    public static final String KEY_PROFILE_TEXT_TOTAL_MAX = "profile.text.total.max";

    // ---------- 长期记忆（memory）----------
    // 本轮不上管理端页面（spec §11 只要求配置可读），因此不加入 SysConfigAdminService 白名单：
    // 白名单 = 管理端可改，加了却没有页面反而是死配置。改库即生效（60s TTL）。
    /** 偏好最多条数 */
    public static final String KEY_MEMORY_PREFERENCE_MAX = "memory.preference.max";
    /** 稳定背景最多条数（满了给页面 needsCleanup 提示，不静默淘汰） */
    public static final String KEY_MEMORY_BACKGROUND_MAX = "memory.background.max";
    /** 背景召回 top-K */
    public static final String KEY_MEMORY_BACKGROUND_RECALL_TOP_K = "memory.background.recall.top.k";
    /** 背景召回余弦阈值 */
    public static final String KEY_MEMORY_BACKGROUND_RECALL_THRESHOLD = "memory.background.recall.threshold";
    /** 抽取结果的最小置信度（低于它丢弃） */
    public static final String KEY_MEMORY_EXTRACT_CONFIDENCE_MIN = "memory.extract.confidence.min";
    /** 单会话最多抽取次数 */
    public static final String KEY_MEMORY_EXTRACT_SESSION_MAX = "memory.extract.session.max";
    /** 候选未处理自动失效天数 */
    public static final String KEY_MEMORY_CANDIDATE_EXPIRE_DAYS = "memory.candidate.expire.days";
    /** 记忆注入块总字数上限 */
    public static final String KEY_MEMORY_BLOCK_CHARS = "memory.block.chars";

    /**
     * 键位的**代码侧默认值**：库中该键缺失时回落（首次部署不灌 sys_config 也能开管理端页面）。
     * 与 SysConfigAdminService 白名单里的 ParamSpec 同源——改这里就够，别再散落第二份字面量。
     */
    public static final int DEFAULT_RETRIEVE_TOP_K = 10;
    public static final int DEFAULT_RETRIEVE_TOP_N = 5;

    /** 切分参数的代码侧默认值（与 SplitParams / 参考项目默认口径同源） */
    public static final int DEFAULT_CHUNK_TARGET_LENGTH = 400;
    public static final int DEFAULT_CHUNK_MAX_LENGTH = 800;
    public static final int DEFAULT_CHUNK_RECURSIVE_OVERLAP_CHARS = 120;
    public static final boolean DEFAULT_CHUNK_STRUCTURE_ENABLED = true;
    public static final boolean DEFAULT_CHUNK_SEMANTIC_ENABLED = true;
    public static final int DEFAULT_CHUNK_SEMANTIC_MIN_CHARS = 240;
    public static final int DEFAULT_CHUNK_SEMANTIC_MAX_CHARS = 700;
    public static final double DEFAULT_CHUNK_SEMANTIC_SIMILARITY_THRESHOLD = 0.18;
    public static final int DEFAULT_CHUNK_PARENT_SEMANTIC_MIN_CHARS = 480;
    public static final int DEFAULT_CHUNK_PARENT_SEMANTIC_MAX_CHARS = 1600;
    public static final int DEFAULT_CHUNK_PARENT_OVERLAP_CHARS = 180;
    public static final boolean DEFAULT_CHUNK_LLM_ENABLED = true;
    public static final int DEFAULT_CHUNK_MODEL_MIN_LENGTH = 1200;
    public static final int DEFAULT_CHUNK_LLM_MAX_CHARS = 3500;
    public static final int DEFAULT_KB_PARENT_MAX_LENGTH = 1400;
    /** 入库轮询的代码侧默认值 */
    public static final int DEFAULT_INGEST_POLL_INTERVAL_SECONDS = 3;
    public static final int DEFAULT_INGEST_PARSE_TIMEOUT_MINUTES = 30;

    /** 健康档案上限的代码侧默认值 */
    public static final int DEFAULT_PROFILE_TAG_MAX = 10;
    public static final int DEFAULT_PROFILE_TEXT_MAX = 50;
    /** 三框合计上限 < 3 × 单框上限，否则这道闸永远不生效（默认 120 < 150） */
    public static final int DEFAULT_PROFILE_TEXT_TOTAL_MAX = 120;

    /** 长期记忆的代码侧默认值（与 spec §11 同值） */
    public static final int DEFAULT_MEMORY_PREFERENCE_MAX = 5;
    public static final int DEFAULT_MEMORY_BACKGROUND_MAX = 10;
    public static final int DEFAULT_MEMORY_BACKGROUND_RECALL_TOP_K = 3;
    public static final double DEFAULT_MEMORY_BACKGROUND_RECALL_THRESHOLD = 0.70;
    public static final double DEFAULT_MEMORY_EXTRACT_CONFIDENCE_MIN = 0.6;
    public static final int DEFAULT_MEMORY_EXTRACT_SESSION_MAX = 3;
    public static final int DEFAULT_MEMORY_CANDIDATE_EXPIRE_DAYS = 30;
    public static final int DEFAULT_MEMORY_BLOCK_CHARS = 500;

    /** 进程内缓存存活时长：管理端改参数后无需重启，最长一分钟生效 */
    private static final long CACHE_TTL_MS = 60_000L;

    private final SysConfigMapper sysConfigMapper;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public String get(String key, String defaultValue) {
        long now = System.currentTimeMillis();
        CacheEntry entry = cache.compute(key, (k, old) -> {
            if (old != null && now - old.loadedAt() <= CACHE_TTL_MS) {
                return old;
            }
            SysConfig config = sysConfigMapper.selectOne(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<SysConfig>lambdaQuery()
                            .eq(SysConfig::getConfigKey, k).last("LIMIT 1"));
            return new CacheEntry(config == null ? "" : config.getConfigValue(), now);
        });
        String value = entry.value();
        return value == null || value.isBlank() ? defaultValue : value;
    }

    public int getInt(String key, int defaultValue) {
        try {
            return Integer.parseInt(get(key, String.valueOf(defaultValue)).trim());
        } catch (NumberFormatException e) {
            log.warn("配置 {} 不是合法整数，使用默认值 {}", key, defaultValue);
            return defaultValue;
        }
    }

    public double getDouble(String key, double defaultValue) {
        try {
            return Double.parseDouble(get(key, String.valueOf(defaultValue)).trim());
        } catch (NumberFormatException e) {
            log.warn("配置 {} 不是合法小数，使用默认值 {}", key, defaultValue);
            return defaultValue;
        }
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        return Boolean.parseBoolean(get(key, String.valueOf(defaultValue)).trim());
    }

    /** 管理端改参数后失效重建（不调也有 60s TTL 兜底） */
    public void refresh() {
        cache.clear();
    }

    private record CacheEntry(String value, long loadedAt) {
    }
}

package com.guide.chat.service;

import com.guide.common.config.PromptProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 信息充足性判定的第一层·规则硬门槛（链路 A 配套）：命中即模板追问，不调模型、不检索。
 *
 * <p>两类拦法：
 * <ol>
 *   <li><b>确定性无效输入</b>（{@link #noSignal}）：语气词、寒暄（中英文）、说不出、纯符号。不区分轮次——
 *       这类输入在任何上下文下都不含分诊信息，拦掉省一次模型调用。</li>
 *   <li><b>首条主诉过于笼统</b>（{@link #tooVague}）：单字主诉（如「疼」）或明确无具体部位/症状的
 *       笼统短句（如「我不舒服」「帮我看看」）；明确症状短词（如「胸痛」「发烧」）及挂号意图直接放行。</li>
 * </ol>
 *
 * <p><b>应答轮（追问之后）刻意不叠加内容门槛</b>：追问的回答天然是短句、且大量用口语
 * （"三天了""左边，按压更疼""还拉肚子""没有发烧"），应答轮的语义判断交给持有完整历史的第二层。
 */
@Service
@RequiredArgsConstructor
public class SufficiencyRule {

    /**
     * 确定性无效输入词表：整条消息（去尾部标点、大小写与空白归一后）精确等于其中一项时判为无效。
     */
    private static final Set<String> NOISE_WORDS = Set.of(
            // 语气词 / 无实义应答
            "嗯", "嗯嗯", "嗯哪", "哦", "哦哦", "噢", "啊", "呃", "额", "诶", "唉", "哈", "呀", "哎",
            // 寒暄 / 呼叫（还没说症状）
            "你好", "您好", "在吗", "在么", "在不在", "有人吗", "你好在吗",
            "hello", "hello there", "hi", "hi there", "hiya", "hey", "hey there", "yo",
            "good morning", "good afternoon", "good evening",
            // 明确表示说不出
            "不知道", "不知道啊", "不清楚", "不明白", "不晓得", "说不好", "我也说不清",
            "随便", "都行", "都可以", "你看着办", "你说呢");

    /**
     * 首条过于笼统短句：整条归一后精确匹配才拦，避免误伤「我肚子不舒服」「头有点疼」等真实主诉。
     */
    private static final Set<String> VAGUE_PHRASES = Set.of(
            "不舒服", "我不舒服", "难受", "我难受", "有点难受", "有点不舒服",
            "身体不舒服", "浑身不舒服", "不太舒服", "帮我看看", "看看病", "看病",
            "挂什么科", "看什么科", "去什么科", "我生病了", "生病了");

    /** 尾部标点/符号/空白：判无效前先剥掉，避免"在吗？"这类变体漏判 */
    private static final Pattern TRAILING_NOISE = Pattern.compile("[\\p{P}\\p{S}\\s]+$");

    /** 连续空白折叠："hi   there" 与 "hi there" 应当同判 */
    private static final Pattern INNER_SPACES = Pattern.compile("\\s+");

    /**
     * 明确挂号 / 代挂意愿（如「帮我挂号」「挂号」「预约挂号」「帮我挂个号」「帮我挂骨科」）：
     * 首轮直接放行交给 Agent 说明尚无结论卡，不落入「首条主诉过于笼统」模板追问，也不消耗追问轮次。
     */
    private static final Pattern BOOKING_INTENT = Pattern.compile("挂个?号|代挂|约个?号|挂个?\\p{IsHan}{1,4}科");

    private final PromptProperties prompts;

    /**
     * 是否为确定性无效输入（不区分轮次）：
     * 整条命中无效词表（大小写与空白归一后），或整条不含任何文字与数字（纯标点/表情/空白）。
     */
    public boolean noSignal(String content) {
        if (content == null) {
            return true;
        }
        String text = normalize(content);
        if (text.isEmpty() || NOISE_WORDS.contains(text)) {
            return true;
        }
        return text.codePoints().noneMatch(Character::isLetterOrDigit);
    }

    private String normalize(String content) {
        String text = TRAILING_NOISE.matcher(content).replaceAll("").trim();
        return INNER_SPACES.matcher(text).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    /** 是否为明确挂号 / 代挂意愿 */
    public boolean isBookingIntent(String content) {
        if (content == null) {
            return false;
        }
        return BOOKING_INTENT.matcher(content.trim()).find();
    }

    /** 是否为过于笼统的首条主诉：单字或明确笼统短句（明确挂号意愿除外） */
    public boolean tooVague(String content) {
        if (content == null) {
            return true;
        }
        String raw = content.trim();
        if (isBookingIntent(raw)) {
            return false;
        }
        String text = normalize(raw);
        if (text.isEmpty() || text.codePointCount(0, text.length()) < 2) {
            return true;
        }
        return VAGUE_PHRASES.contains(text);
    }

    /** 模板追问话术：来自 prompts.yml 的 prompts.chat.template-question */
    public String templateQuestion() {
        return prompts.getChat().getTemplateQuestion();
    }

    /** 第二档模板追问（本会话已回过一次模板追问后改用）：来自 prompts.chat.template-question-repeat */
    public String templateQuestionRepeat() {
        return prompts.getChat().getTemplateQuestionRepeat();
    }
}

package com.guide.chat.support;

import java.util.function.Consumer;

/**
 * 增量 JSON 顶层字符串字段流式提取器（零依赖）。
 *
 * <p>用于在终态 Function Calling 模式下，从流式到达的 {@code delta.tool_calls[].function.arguments}
 * 分片中实时抽取顶层字段（{@code depth == 1}）{@code "reply"} 的解码字符串内容，逐片推送给 SSE
 * {@code delta}，实现与纯文本流式相当的首字延迟（TTFT），同时杜绝 JSON 语法壳与内部字段泄漏到患者界面。
 *
 * <p>只匹配顶层对象键名（{@code depth == 1}），嵌套对象或数组里的同名键会被安全跳过；
 * 完整处理 JSON 字符串转义（引号、反斜杠、换行、制表符及四位十六进制 Unicode 转义），包括转义序列跨分片拆断的情形。
 */
public final class JsonStringFieldStreamer {

    private enum State {
        START,
        EXPECT_KEY_OR_END,
        IN_KEY,
        EXPECT_COLON,
        EXPECT_VALUE,
        IN_TARGET_STRING,
        IN_SKIP_STRING,
        IN_PRIMITIVE,
        DONE
    }

    private final String targetKey;
    private final Consumer<String> onDelta;
    private final StringBuilder keyBuf = new StringBuilder();
    private final StringBuilder unicodeBuf = new StringBuilder(4);
    private final StringBuilder emitted = new StringBuilder();

    private State state = State.START;
    private int depth = 0;
    private boolean keyMatches = false;
    private boolean escaped = false;
    private boolean inUnicode = false;
    /** 跳过非目标复合值（对象/数组）时记录其起始深度，回到 depth==1 后恢复扫描下一个顶层键 */
    private int skipCompoundReturnDepth = 0;
    private boolean skipInString = false;
    private boolean skipEscaped = false;

    public JsonStringFieldStreamer(String targetKey, Consumer<String> onDelta) {
        this.targetKey = targetKey;
        this.onDelta = onDelta;
    }

    /** 喂入一段 JSON 增量分片；每解码出目标字段的可见文本立即回调 {@code onDelta}。 */
    public void accept(String chunk) {
        if (chunk == null || chunk.isEmpty() || state == State.DONE) {
            return;
        }
        StringBuilder batch = new StringBuilder();
        for (int i = 0; i < chunk.length() && state != State.DONE; i++) {
            char c = chunk.charAt(i);
            if (skipCompoundReturnDepth > 0) {
                consumeCompound(c);
                continue;
            }
            switch (state) {
                case START -> {
                    if (c == '{') {
                        depth = 1;
                        state = State.EXPECT_KEY_OR_END;
                    }
                }
                case EXPECT_KEY_OR_END -> {
                    if (c == '"') {
                        keyBuf.setLength(0);
                        escaped = false;
                        inUnicode = false;
                        state = State.IN_KEY;
                    } else if (c == '}') {
                        depth = 0;
                        state = State.DONE;
                    }
                }
                case IN_KEY -> consumeString(c, keyBuf, false);
                case EXPECT_COLON -> {
                    if (c == ':') {
                        state = State.EXPECT_VALUE;
                    }
                }
                case EXPECT_VALUE -> {
                    if (Character.isWhitespace(c)) {
                        continue;
                    }
                    if (c == '"') {
                        escaped = false;
                        inUnicode = false;
                        unicodeBuf.setLength(0);
                        state = keyMatches ? State.IN_TARGET_STRING : State.IN_SKIP_STRING;
                    } else if (c == '{' || c == '[') {
                        skipCompoundReturnDepth = depth;
                        depth++;
                        skipInString = false;
                        skipEscaped = false;
                    } else if (c == '}') {
                        depth = 0;
                        state = State.DONE;
                    } else {
                        state = State.IN_PRIMITIVE;
                    }
                }
                case IN_TARGET_STRING -> consumeString(c, batch, true);
                case IN_SKIP_STRING -> consumeString(c, null, false);
                case IN_PRIMITIVE -> {
                    if (c == ',') {
                        state = State.EXPECT_KEY_OR_END;
                    } else if (c == '}') {
                        depth = 0;
                        state = State.DONE;
                    }
                }
                case DONE -> {
                    // no-op
                }
            }
        }
        if (!batch.isEmpty()) {
            String text = batch.toString();
            emitted.append(text);
            if (onDelta != null) {
                onDelta.accept(text);
            }
        }
    }

    /** 迄今已流式推送给上层的完整目标字段文本 */
    public String emitted() {
        return emitted.toString();
    }

    /** 是否已向调用方推出过至少一个字符 */
    public boolean hasEmitted() {
        return !emitted.isEmpty();
    }

    private void consumeString(char c, StringBuilder out, boolean isTarget) {
        if (inUnicode) {
            unicodeBuf.append(c);
            if (unicodeBuf.length() == 4) {
                inUnicode = false;
                try {
                    char decoded = (char) Integer.parseInt(unicodeBuf.toString(), 16);
                    if (out != null) {
                        out.append(decoded);
                    }
                } catch (NumberFormatException ignored) {
                    // 非法十六进制转义：静默跳过，不中断流
                }
                unicodeBuf.setLength(0);
            }
            return;
        }
        if (escaped) {
            escaped = false;
            if (c == 'u') {
                inUnicode = true;
                unicodeBuf.setLength(0);
                return;
            }
            char decoded = switch (c) {
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'b' -> '\b';
                case 'f' -> '\f';
                default -> c;
            };
            if (out != null) {
                out.append(decoded);
            }
            return;
        }
        if (c == '\\') {
            escaped = true;
            return;
        }
        if (c == '"') {
            if (state == State.IN_KEY) {
                keyMatches = targetKey.equals(keyBuf.toString());
                state = State.EXPECT_COLON;
            } else if (isTarget) {
                state = State.DONE;
            } else {
                state = State.EXPECT_KEY_OR_END;
            }
            return;
        }
        if (out != null) {
            out.append(c);
        }
    }

    private void consumeCompound(char c) {
        if (skipInString) {
            if (skipEscaped) {
                skipEscaped = false;
            } else if (c == '\\') {
                skipEscaped = true;
            } else if (c == '"') {
                skipInString = false;
            }
            return;
        }
        if (c == '"') {
            skipInString = true;
        } else if (c == '{' || c == '[') {
            depth++;
        } else if (c == '}' || c == ']') {
            depth--;
            if (depth <= skipCompoundReturnDepth) {
                skipCompoundReturnDepth = 0;
                state = State.EXPECT_KEY_OR_END;
            }
        }
    }
}

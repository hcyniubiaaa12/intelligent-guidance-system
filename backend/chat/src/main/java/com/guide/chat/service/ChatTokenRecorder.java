package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.guide.chat.mapper.ChatTokenUsageMapper;
import com.guide.llm.client.ChatUsageScope;
import com.guide.llm.client.Usage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** 按实际 HTTP 响应计数，不重放断点中的历史预算，也不重复累计 SSE meta。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ChatTokenRecorder {
    private final ChatTokenUsageMapper mapper;

    public <T> T measure(String sessionId, String messageId, Supplier<T> work) {
        List<Sample> samples = new ArrayList<>();
        try {
            return ChatUsageScope.observe(usage -> samples.add(
                    new Sample(usage, LocalDateTime.now(ZoneId.of("Asia/Shanghai")))), work);
        } finally {
            if (!samples.isEmpty()) {
                try {
                    mapper.append(sessionId, messageId, samples.stream().map(Sample::row).toList());
                } catch (RuntimeException e) {
                    // 独立旁路。不覆盖原异常，不触发模型重试，也不改变已完成的挂号或暂停结果。
                    log.warn("导诊用量记录失败：messageId={} calls={}", messageId, samples.size(), e);
                }
            }
        }
    }

    private record Sample(Usage usage, LocalDateTime time) {
        ChatTokenUsageMapper.Call row() {
            Integer prompt = usage == null ? null : valid(usage.promptTokens());
            Integer completion = usage == null ? null : valid(usage.completionTokens());
            Integer reported = usage == null ? null : valid(usage.totalTokens());
            Long total = reported == null ? null : reported.longValue();
            if (total == null && prompt != null && completion != null) {
                total = (long) prompt + completion;
            }
            return new ChatTokenUsageMapper.Call(IdWorker.getIdStr(), prompt, completion, total, time);
        }

        private static Integer valid(Integer count) {
            return count != null && count >= 0 ? count : null;
        }
    }
}

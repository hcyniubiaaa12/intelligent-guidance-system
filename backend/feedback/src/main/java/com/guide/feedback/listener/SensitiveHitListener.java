package com.guide.feedback.listener;

import com.guide.chat.event.SensitiveHitEvent;
import com.guide.feedback.entity.FilterLog;
import com.guide.feedback.enums.FilterAction;
import com.guide.feedback.mapper.FilterLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 敏感词命中留痕（链路 C 配套）：监听 chat 的入口校验事件写 filter_log。
 * 必须同步加入命中计数事务，异常交给事务外的 SensitiveGuard 兜底。
 */
@Component
@RequiredArgsConstructor
public class SensitiveHitListener {

    private final FilterLogMapper filterLogMapper;

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onSensitiveHit(SensitiveHitEvent event) {
        FilterAction action = FilterAction.fromCode(event.action());
        if (action == null) {
            throw new IllegalArgumentException("未知的敏感词命中动作：" + event.action());
        }
        FilterLog filterLog = new FilterLog();
        filterLog.setUserId(event.userId());
        filterLog.setSessionId(event.sessionId());
        filterLog.setWordId(event.wordId());
        filterLog.setAction(action);
        filterLog.setMatchedAt(LocalDateTime.now());
        if (filterLogMapper.insert(filterLog) != 1) {
            throw new IllegalStateException("敏感词命中日志未写入");
        }
    }
}

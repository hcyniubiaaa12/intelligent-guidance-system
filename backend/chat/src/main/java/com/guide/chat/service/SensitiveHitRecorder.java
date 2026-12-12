package com.guide.chat.service;

import com.guide.auth.mapper.SensitiveWordMapper;
import com.guide.chat.event.SensitiveHitEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 每个命中词次一个独立事务。同步监听器写 filter_log，失败时先一起回滚，再由入口兜底。 */
@Service
@RequiredArgsConstructor
public class SensitiveHitRecorder {

    private final SensitiveWordMapper wordMapper;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(SensitiveHitEvent hit) {
        if (wordMapper.incrementHitCount(hit.wordId()) != 1) {
            throw new IllegalStateException("敏感词累计命中更新失败，词条可能已删除");
        }
        eventPublisher.publishEvent(hit);
    }
}

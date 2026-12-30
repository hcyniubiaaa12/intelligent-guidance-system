package com.guide.chat.service;

import com.guide.chat.entity.ChatCheckpoint;
import com.guide.chat.mapper.ChatCheckpointMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class CheckpointServiceTest {
    @Test
    void discardedCheckpointCannotBeReopenedByLatePause() {
        var mapper = mock(ChatCheckpointMapper.class);
        var service = new CheckpointService(mapper, null);
        var checkpoint = new ChatCheckpoint();
        checkpoint.setId("old");
        assertThatThrownBy(() -> service.saveOrUpdatePaused(checkpoint))
                .isInstanceOf(BizException.class)
                .extracting(ex -> ((BizException) ex).getCode())
                .isEqualTo(ErrorCode.CHECKPOINT_CONFLICT.getCode());
        verify(mapper).pauseResuming(checkpoint);
        verify(mapper, never()).updateById(any(ChatCheckpoint.class));
        verify(mapper, never()).insert(any(ChatCheckpoint.class));
    }
}

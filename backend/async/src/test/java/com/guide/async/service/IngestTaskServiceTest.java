package com.guide.async.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.guide.async.entity.IngestTask;
import com.guide.async.enums.IngestStage;
import com.guide.async.enums.IngestStatus;
import com.guide.async.mapper.IngestTaskMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.kb.entity.KbDoc;
import com.guide.kb.enums.DocFailType;
import com.guide.kb.service.KbDocService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IngestTaskServiceTest {

    private static final IngestRun RUN = new IngestRun("t", "doc");
    private final KbDocService docs = mock(KbDocService.class);
    private final IngestTaskMapper tasks = mock(IngestTaskMapper.class);
    private final IngestTaskService service = new IngestTaskService(tasks, docs);

    @BeforeAll
    static void initTable() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), IngestTask.class);
    }

    @Test
    void lockAndReserveBeforeResettingDocument() {
        when(docs.lock("doc")).thenReturn(new KbDoc());
        when(docs.hasSourceFile(any())).thenReturn(true);
        var created = service.create("doc");
        var order = inOrder(docs, tasks);
        order.verify(docs).lock("doc");
        order.verify(tasks).selectCount(any());
        order.verify(tasks).insert(created);
        order.verify(docs).markParsing("doc");
        assertThat(created.getStatus()).isEqualTo(IngestStatus.RUNNING);
        assertThat(created.getStage()).isEqualTo(IngestStage.PARSE);
        assertThat(created.getTotal()).isEqualTo(100);
        assertThat(created.getDone()).isNull();
    }

    @Test
    void sourceAndConcurrentRunAreCheckedUnderLock() {
        when(docs.lock("doc")).thenReturn(new KbDoc());
        when(docs.hasSourceFile(any())).thenReturn(false, true);
        when(tasks.selectCount(any())).thenReturn(1L);
        for (var error : new ErrorCode[]{ErrorCode.DOC_HAS_NO_SOURCE, ErrorCode.DOC_INGESTING}) {
            assertThatThrownBy(() -> service.create("doc")).isInstanceOf(BizException.class)
                    .extracting(ex -> ((BizException) ex).getCode()).isEqualTo(error.getCode());
        }
        verify(tasks, never()).insert(any(IngestTask.class));
        verify(docs, never()).markParsing(any());
    }

    @Test
    void splitClearsBothProgressColumnsAndRefreshesHeartbeat() {
        when(tasks.update(isNull(), any())).thenReturn(1);
        assertThat(service.moveToSplit(RUN)).isTrue();
        var update = capturedChange();
        assertThat(update.getSqlSet()).contains("total=", "done=", "updated_at = NOW()");
        assertThat(update.getSqlSegment()).contains("status", "stage", "doc_id");
        assertThat(update.getParamNameValuePairs().values()).contains(IngestStage.PARSE, IngestStatus.RUNNING);
        assertThat(update.getParamNameValuePairs().values().stream().filter(java.util.Objects::isNull).count())
                .isEqualTo(2);
    }

    @Test
    void lateCallbacksCannotChangeDocumentAfterTimeoutOrRetry() {
        when(docs.lock("doc")).thenReturn(new KbDoc());
        when(tasks.update(isNull(), any())).thenReturn(0);
        assertThat(service.success(RUN, 7)).isFalse();
        assertThat(service.fail(RUN, IngestStage.EMBED, "旧任务", DocFailType.FATAL)).isFalse();
        assertThatThrownBy(() -> service.updateEmbedProgress(RUN, 7, 5))
                .isInstanceOf(IngestTaskService.RunStopped.class);
        verify(docs, never()).markChunkProgress(any(), anyInt(), anyInt());
        verify(docs, never()).markDone(any(), anyInt());
        verify(docs, never()).markFailed(any(), any(), any());
    }

    @Test
    void staleScanRechecksHeartbeatBeforeFailing() {
        when(docs.lock("doc")).thenReturn(new KbDoc());
        var observed = new IngestTask();
        observed.setId("t");
        observed.setDocId("doc");
        observed.setStage(IngestStage.EMBED);
        var cutoff = LocalDateTime.now().minusMinutes(30);
        assertThat(service.timeout(observed, cutoff, "超时")).isFalse();
        var update = capturedChange();
        assertThat(update.getSqlSegment()).contains("updated_at <", "status", "stage");
        assertThat(update.getParamNameValuePairs().values()).contains(cutoff, IngestStage.EMBED, IngestStatus.RUNNING);
        verify(docs, never()).markFailed(any(), any(), any());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private LambdaUpdateWrapper<IngestTask> capturedChange() {
        var update = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(tasks).update(isNull(), update.capture());
        return update.getValue();
    }
}

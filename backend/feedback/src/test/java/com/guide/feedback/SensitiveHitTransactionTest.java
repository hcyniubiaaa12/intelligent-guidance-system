package com.guide.feedback;

import com.guide.auth.mapper.SensitiveWordMapper;
import com.guide.chat.event.SensitiveHitEvent;
import com.guide.chat.service.SensitiveHitRecorder;
import com.guide.feedback.entity.FilterLog;
import com.guide.feedback.enums.FilterAction;
import com.guide.feedback.listener.SensitiveHitListener;
import com.guide.feedback.mapper.FilterLogMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 真实 Spring 事件 + 事务代理，只替换 JDBC 连接与两个 mapper，验证监听器失败能回滚计数。 */
class SensitiveHitTransactionTest {

    @EnableTransactionManagement
    static class TxConfig {}

    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private final Connection connection = mock(Connection.class);
    private final SensitiveWordMapper words = mock(SensitiveWordMapper.class);
    private final FilterLogMapper logs = mock(FilterLogMapper.class);
    private SensitiveHitRecorder recorder;

    @BeforeEach
    void setUp() throws SQLException {
        DataSource source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        context.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(source));
        context.registerBean(SensitiveWordMapper.class, () -> words);
        context.registerBean(FilterLogMapper.class, () -> logs);
        context.register(TxConfig.class, SensitiveHitRecorder.class, SensitiveHitListener.class);
        context.refresh();
        recorder = context.getBean(SensitiveHitRecorder.class);
        when(words.incrementHitCount("w")).thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void commitsCounterAndWatchedLogTogether() throws SQLException {
        when(logs.insert(any(FilterLog.class))).thenReturn(1);
        recorder.record(new SensitiveHitEvent("u", "s", "w", SensitiveHitEvent.WATCHED));

        verify(words).incrementHitCount("w");
        ArgumentCaptor<FilterLog> saved = ArgumentCaptor.forClass(FilterLog.class);
        verify(logs).insert(saved.capture());
        assertEquals(FilterAction.WATCHED, saved.getValue().getAction());
        assertEquals("w", saved.getValue().getWordId());
        verify(connection).commit();
    }

    @Test
    void rollsBackCounterOnLogFailure() throws SQLException {
        when(logs.insert(any(FilterLog.class))).thenThrow(new DataIntegrityViolationException("insert failed"));
        assertThrows(DataIntegrityViolationException.class, () ->
                recorder.record(new SensitiveHitEvent("u", "s", "w", SensitiveHitEvent.BLOCKED)));

        verify(words).incrementHitCount("w");
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test
    void zeroInsertedRowsIsNotSuccess() throws SQLException {
        assertThrows(IllegalStateException.class, () ->
                recorder.record(new SensitiveHitEvent("u", "s", "w", SensitiveHitEvent.WATCHED)));
        verify(connection).rollback();
        verify(connection, never()).commit();
    }
}

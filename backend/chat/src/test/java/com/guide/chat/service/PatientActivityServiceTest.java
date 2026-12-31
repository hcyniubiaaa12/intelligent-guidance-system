package com.guide.chat.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.guide.auth.entity.User;
import com.guide.auth.mapper.UserMapper;
import com.guide.chat.dto.PatientActivity;
import com.guide.chat.mapper.PatientActivityMapper;
import com.guide.common.exception.BizException;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PatientActivityServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 1);
    private final User user = new User();

    PatientActivityServiceTest() {
        user.setUsername("patient");
        user.setNickname("  ");
        user.setCreatedAt(LocalDate.of(2024, 1, 1).atStartOfDay());
    }

    @Test
    void usesOnlyTheAuthenticatedOwnerAndHalfOpenYear() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
        UserMapper users = mock(UserMapper.class);
        PatientActivityMapper mapper = mock(PatientActivityMapper.class);
        when(users.selectOne(any())).thenReturn(user);
        PatientActivityService service = new PatientActivityService(users, mapper);

        assertThrows(BizException.class, () -> service.get("owner", 2023));
        assertThrows(BizException.class, () -> service.get("owner", Integer.MAX_VALUE));
        verifyNoInteractions(mapper);

        var start = user.getCreatedAt();
        when(mapper.completedBookings("owner", 2024)).thenReturn(2L);
        var data = service.get("owner", 2024);
        assertEquals("patient", data.nickname());
        assertEquals(2L, data.completedBookings());
        assertEquals(2024, data.firstYear());
        verify(mapper).dailyUsage("owner", start, start.plusYears(1));
        verify(mapper).longestConversation("owner", start, start.plusYears(1));
        verify(mapper).completedBookings("owner", 2024);
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void dailyPeakAndStreakUseMeasuredDaysIncludingLeapDayAndLongTotals() {
        var first = LocalDate.of(2024, 2, 28);
        List<PatientActivity.Day> days = List.of(
                new PatientActivity.Day(first, 4_000_000_000L, 0),
                new PatientActivity.Day(first.plusDays(1), 20L, 1),
                new PatientActivity.Day(first.plusDays(2), 30L, 0),
                new PatientActivity.Day(first.plusDays(4), 80L, 0),
                new PatientActivity.Day(first.plusDays(5), null, 2),
                new PatientActivity.Day(first.plusDays(6), 10L, 0),
                new PatientActivity.Day(first.plusDays(7), 0L, 0),
                new PatientActivity.Day(first.plusDays(8), 5L, 0));

        var result = PatientActivityService.summarize(user, 2024, TODAY, days, 111L, 3);
        assertEquals(4_000_000_145L, result.totalTokens());
        assertEquals(4_000_000_000L, result.peakTokens());
        assertEquals(3, result.longestStreak());
        assertEquals(111L, result.longestConversationSeconds());
        assertEquals(3L, result.completedBookings());
    }

    @Test
    void missingUsageAndPreMigrationHistoryDoNotBecomeZero() {
        var empty = PatientActivityService.summarize(user, 2026, TODAY, List.of(), null, 0);
        assertEquals(0L, empty.totalTokens());
        assertEquals(0, empty.longestStreak());
        assertNull(empty.longestConversationSeconds());

        var history = PatientActivityService.summarize(user, 2026, TODAY, List.of(), 60L, 1);
        assertNull(history.totalTokens());
        assertNull(history.peakTokens());
        assertNull(history.longestStreak());
        assertEquals(1L, history.completedBookings());

        var gap = PatientActivityService.summarize(user, 2026, TODAY,
                List.of(new PatientActivity.Day(TODAY, null, 1)), null, 0);
        assertNull(gap.totalTokens());
        var zero = PatientActivityService.summarize(user, 2026, TODAY,
                List.of(new PatientActivity.Day(TODAY, 0L, 0)), 0L, 0);
        assertEquals(0L, zero.totalTokens());
        assertEquals(0, zero.longestStreak());
    }
}

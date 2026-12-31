package com.guide.chat.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.guide.auth.entity.User;
import com.guide.auth.mapper.UserMapper;
import com.guide.chat.dto.PatientActivity;
import com.guide.chat.mapper.PatientActivityMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PatientActivityService {
    private final UserMapper users;
    private final PatientActivityMapper activity;

    @Transactional(readOnly = true)
    public PatientActivity get(String userId, Integer requestedYear) {
        User user = users.selectOne(Wrappers.<User>lambdaQuery()
                .select(User::getUsername, User::getNickname, User::getCreatedAt)
                .eq(User::getId, userId));
        if (user == null) throw new BizException(ErrorCode.USER_NOT_FOUND);

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        int year = requestedYear == null ? today.getYear() : requestedYear;
        int firstYear = user.getCreatedAt().getYear();
        if (year < firstYear || year > today.getYear()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请选择注册年份至今年之间的年份");
        }
        var start = LocalDate.of(year, 1, 1).atStartOfDay();
        var end = start.plusYears(1);
        List<PatientActivity.Day> days = activity.dailyUsage(userId, start, end);
        Long duration = activity.longestConversation(userId, start, end);
        long bookings = activity.completedBookings(userId, year);
        return summarize(user, year, today, days, duration, bookings);
    }

    static PatientActivity summarize(User user, int year, LocalDate today, List<PatientActivity.Day> days,
                                     Long duration, long bookings) {
        long total = 0, peak = 0;
        int streak = 0, longest = 0;
        LocalDate previous = null;
        boolean measured = false;
        for (var day : days) {
            if (day.tokens() == null) continue;
            measured = true;
            total += day.tokens();
            peak = Math.max(peak, day.tokens());
            if (day.tokens() > 0) {
                streak = previous != null && previous.plusDays(1).equals(day.date()) ? streak + 1 : 1;
                longest = Math.max(longest, streak);
                previous = day.date();
            }
        }
        String name = StringUtils.hasText(user.getNickname()) ? user.getNickname() : user.getUsername();
        // 有对话但没有可计量数据时不可把未知值显示成真实的 0。
        boolean known = measured || (days.isEmpty() && duration == null);
        return new PatientActivity(user.getUsername(), name, user.getCreatedAt().getYear(), year, today,
                known ? total : null, known ? peak : null, duration,
                known ? longest : null, bookings, days);
    }
}

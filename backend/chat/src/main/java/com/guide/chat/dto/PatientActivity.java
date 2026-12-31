package com.guide.chat.dto;

import java.time.LocalDate;
import java.util.List;

/** 当前登录患者的个人资料与单个自然年内的活动。仅返回聚合，省略没有调用记录的日期。 */
public record PatientActivity(
        String username, String nickname, int firstYear, int year, LocalDate today,
        Long totalTokens, Long peakTokens, Long longestConversationSeconds,
        Integer longestStreak, long completedBookings, List<Day> days) {

    /** 未返回用量时 tokens 为空，部分缺失时仅累加已知值。 */
    public record Day(LocalDate date, Long tokens, long missingCalls) {}
}

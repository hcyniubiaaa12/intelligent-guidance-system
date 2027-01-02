package com.guide.admin.controller;

import com.guide.auth.security.LoginUser;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import com.guide.memory.dto.MemoryDTO;
import com.guide.memory.service.ProfileCandidateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MemoryNotificationTest {
    private final ProfileCandidateService candidates = mock(ProfileCandidateService.class);
    private final MemoryController controller = new MemoryController(null, null, null, candidates);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void notificationReturnsOnlyVisibleIdsForTheLoggedInPatient() {
        var user = new LoginUser("test-owner", "test", "patient", "test-id");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        var item = new MemoryDTO.CandidateItemVO();
        item.setId("pending-one");
        item.setValue("不能进入提醒的内容");
        item.setSourceQuote("不能进入提醒的原话");
        when(candidates.list("test-owner")).thenReturn(List.of(item)).thenReturn(List.of());
        assertEquals(List.of("pending-one"), controller.pendingCandidateIds().getData());
        assertEquals(List.of(), controller.pendingCandidateIds().getData());
    }

    @Test
    void noLookupWithoutLogin() {
        SecurityContextHolder.clearContext();
        assertEquals(ErrorCode.UNAUTHORIZED.getCode(),
                assertThrows(BizException.class, controller::pendingCandidateIds).getCode());
        verifyNoInteractions(candidates);
    }
}

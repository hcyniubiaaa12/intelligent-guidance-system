package com.guide.auth.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.guide.auth.dto.UserSettingsDTO;
import com.guide.auth.entity.UserSettings;
import com.guide.auth.enums.ColorMode;
import com.guide.auth.enums.CompanionId;
import com.guide.auth.enums.NotifySound;
import com.guide.auth.enums.ProfileCandidateNotify;
import com.guide.auth.enums.TurnDoneNotify;
import com.guide.auth.enums.UiFontFamily;
import com.guide.auth.enums.VisitCareNotify;
import com.guide.auth.mapper.UserSettingsMapper;
import com.guide.common.api.ErrorCode;
import com.guide.common.exception.BizException;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserSettingsServiceTest {

    @BeforeAll
    static void initMybatisTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), UserSettings.class);
    }

    private static UserSettingsDTO.SaveReq validReq() {
        return new UserSettingsDTO.SaveReq(
                "dark", "serif", 16, 18, "always",
                Boolean.FALSE, Boolean.TRUE, Boolean.FALSE,
                "chime", "in_app", "off", "qingnang", Boolean.TRUE,
                96, "nuandeng", "小灯", "今天过得怎么样？"
        );
    }

    @Test
    void returnsDefaultsWithoutWritingWhenMissingAndMapsExistingRow() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        UserSettingsService service = new UserSettingsService(mapper);

        UserSettingsDTO.SettingsVO defaults = service.getSettings("u1");
        assertEquals("light", defaults.getColorMode());
        assertEquals("system", defaults.getFontFamily());
        assertEquals(14, defaults.getUiFontSize());
        assertEquals(15, defaults.getContentFontSize());
        assertEquals("unfocused", defaults.getTurnDoneNotify());
        assertTrue(defaults.getNotifyBookingConfirm());
        assertTrue(defaults.getNotifyFollowup());
        assertTrue(defaults.getNotifyCompanion());
        assertEquals("default", defaults.getNotifySound());
        assertEquals("push", defaults.getNotifyProfileCandidate());
        assertEquals("push_and_app", defaults.getNotifyVisitCare());
        assertEquals("xiaoxing", defaults.getCompanionId());
        assertFalse(defaults.getCompanionVisible());
        assertEquals(72, defaults.getCompanionSize());
        assertEquals("", defaults.getCustomCompanionName());
        assertEquals("", defaults.getCustomCompanionGreeting());
        verify(mapper, never()).insert(any(UserSettings.class));

        UserSettings stored = new UserSettings();
        stored.setUserId("u1");
        stored.setColorMode(ColorMode.DARK);
        stored.setFontFamily(UiFontFamily.MONO);
        stored.setUiFontSize(17);
        stored.setContentFontSize(20);
        stored.setTurnDoneNotify(TurnDoneNotify.OFF);
        stored.setNotifyBookingConfirm(0);
        stored.setNotifyFollowup(1);
        stored.setNotifyCompanion(0);
        stored.setNotifySound(NotifySound.MUTE);
        stored.setNotifyProfileCandidate(ProfileCandidateNotify.OFF);
        stored.setNotifyVisitCare(VisitCareNotify.IN_APP);
        stored.setCompanionId(CompanionId.NUANDENG);
        stored.setCompanionVisible(1);
        stored.setCompanionSize(120);
        when(mapper.selectOne(any())).thenReturn(stored);

        UserSettingsDTO.SettingsVO mapped = service.getSettings("u1");
        assertEquals("dark", mapped.getColorMode());
        assertEquals("mono", mapped.getFontFamily());
        assertEquals(17, mapped.getUiFontSize());
        assertEquals(20, mapped.getContentFontSize());
        assertEquals("off", mapped.getTurnDoneNotify());
        assertFalse(mapped.getNotifyBookingConfirm());
        assertTrue(mapped.getNotifyFollowup());
        assertFalse(mapped.getNotifyCompanion());
        assertEquals("mute", mapped.getNotifySound());
        assertEquals("off", mapped.getNotifyProfileCandidate());
        assertEquals("in_app", mapped.getNotifyVisitCare());
        assertEquals("nuandeng", mapped.getCompanionId());
        assertTrue(mapped.getCompanionVisible());
        assertEquals(120, mapped.getCompanionSize());
    }

    @Test
    void supportsAllPatientFontsButNeverAcceptsAnArbitraryCssStack() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        when(mapper.lockOwner("u1")).thenReturn("u1");
        var service = new UserSettingsService(mapper);
        var request = validReq();
        for (var font : UiFontFamily.values()) {
            request.setFontFamily(font.getCode());
            assertEquals(font.getCode(), service.saveSettings("u1", request).getFontFamily());
        }
        request.setFontFamily("KaiTi, serif");
        assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                assertThrows(BizException.class, () -> service.saveSettings("u1", request)).getCode());
    }

    @Test
    void insertsOnFirstSaveUpdatesActiveAndRevivesDeletedWithoutDuplicateInsert() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        UserSettingsService service = new UserSettingsService(mapper);
        when(mapper.lockOwner("u1")).thenReturn("u1");

        // 首次建行
        when(mapper.lockIncludingDeleted("u1")).thenReturn(null);
        UserSettingsDTO.SettingsVO created = service.saveSettings("u1", validReq());
        assertEquals("dark", created.getColorMode());
        assertEquals("qingnang", created.getCompanionId());
        assertEquals(96, created.getCompanionSize());
        assertEquals("小灯", created.getCustomCompanionName());
        verify(mapper).insert(any(UserSettings.class));
        verify(mapper, never()).revive("u1");

        // 活跃行覆盖更新
        UserSettings active = new UserSettings();
        active.setUserId("u1");
        active.setDeleted(0);
        when(mapper.lockIncludingDeleted("u1")).thenReturn(active);
        service.saveSettings("u1", validReq());
        verify(mapper, never()).revive("u1");
        verify(mapper).update(any(UserSettings.class), any());

        // 已逻辑删除行先复活再更新，不再 insert
        UserSettings deleted = new UserSettings();
        deleted.setUserId("u1");
        deleted.setDeleted(1);
        when(mapper.lockIncludingDeleted("u1")).thenReturn(deleted);
        service.saveSettings("u1", validReq());
        verify(mapper).revive("u1");
        verify(mapper).insert(any(UserSettings.class));
    }

    @Test
    void validatesCustomCardAndKeepsNewPreferencesWhenOlderClientsOmitThem() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        UserSettingsService service = new UserSettingsService(mapper);
        when(mapper.lockOwner("u1")).thenReturn("u1");
        UserSettingsDTO.SaveReq req = validReq();
        req.setCompanionId("custom");
        req.setCustomCompanionName("  小灯  ");
        var custom = service.saveSettings("u1", req);
        assertEquals("custom", custom.getCompanionId());
        assertEquals("小灯", custom.getCustomCompanionName());
        assertEquals("nuandeng", custom.getCustomCompanionBase());
        assertEquals("今天过得怎么样？", custom.getCustomCompanionGreeting());

        UserSettings stored = new UserSettings();
        stored.setCustomCompanionBase(CompanionId.NUANDENG);
        stored.setCustomCompanionName("小灯");
        stored.setCustomCompanionGreeting("今天过得怎么样？");
        stored.setCompanionSize(96);
        when(mapper.lockIncludingDeleted("u1")).thenReturn(stored);
        req.setCompanionId("xiaoxing");
        req.setCompanionSize(null);
        req.setCustomCompanionBase(null);
        req.setCustomCompanionName(null);
        req.setCustomCompanionGreeting(null);
        var oldClient = service.saveSettings("u1", req);
        assertEquals(96, oldClient.getCompanionSize());
        assertEquals("小灯", oldClient.getCustomCompanionName());
        stored.setDeleted(1);
        var revived = service.saveSettings("u1", req);
        assertEquals(72, revived.getCompanionSize());
        assertEquals("", revived.getCustomCompanionName());
    }

    @Test
    void rejectsInvalidSizeAndIncompleteOrMalformedCustomCard() {
        var service = new UserSettingsService(mock(UserSettingsMapper.class));
        for (int size : new int[]{47, 121}) {
            var invalid = validReq();
            invalid.setCompanionSize(size);
            assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                    assertThrows(BizException.class, () -> service.saveSettings("u1", invalid)).getCode());
        }
        for (String name : new String[]{"", "  ", "x".repeat(13), "a\nb"}) {
            var invalid = validReq();
            invalid.setCompanionId("custom");
            invalid.setCustomCompanionName(name);
            assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                    assertThrows(BizException.class, () -> service.saveSettings("u1", invalid)).getCode());
        }
        var invalid = validReq();
        invalid.setCustomCompanionGreeting("x".repeat(61));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                assertThrows(BizException.class, () -> service.saveSettings("u1", invalid)).getCode());
        invalid.setCustomCompanionGreeting("你好");
        invalid.setCustomCompanionBase("custom");
        assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                assertThrows(BizException.class, () -> service.saveSettings("u1", invalid)).getCode());
    }

    @Test
    void partialSaveMergesWithCurrentLockedSettingsAndValidatesTheResult() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        when(mapper.lockOwner("u1")).thenReturn("u1");
        var service = new UserSettingsService(mapper);
        var stored = new UserSettings();
        stored.setTurnDoneNotify(TurnDoneNotify.OFF);
        stored.setNotifyProfileCandidate(ProfileCandidateNotify.OFF);
        stored.setNotifyBookingConfirm(0);
        stored.setCustomCompanionName("小灯");
        stored.setCustomCompanionGreeting("你好");
        stored.setCustomCompanionBase(CompanionId.NUANDENG);
        stored.setCompanionId(CompanionId.CUSTOM);
        when(mapper.lockIncludingDeleted("u1")).thenReturn(stored);
        var changes = new UserSettingsDTO.SaveReq();
        changes.setColorMode("dark");
        changes.setNotifyFollowup(false);
        var saved = service.patchSettings("u1", changes);
        assertEquals("dark", saved.getColorMode());
        assertFalse(saved.getNotifyFollowup());
        assertEquals("off", saved.getTurnDoneNotify());
        assertEquals("off", saved.getNotifyProfileCandidate());
        assertFalse(saved.getNotifyBookingConfirm());
        assertEquals("小灯", saved.getCustomCompanionName());
        assertEquals("custom", saved.getCompanionId());
        changes.setCustomCompanionName("  ");
        assertThrows(BizException.class, () -> service.patchSettings("u1", changes));
        assertThrows(BizException.class, () -> service.patchSettings("u1", new UserSettingsDTO.SaveReq()));
        verify(mapper).update(any(UserSettings.class), any());
    }

    @Test
    void partialSaveStartsFromDefaultsForBothMissingAndDeletedRows() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        when(mapper.lockOwner("u1")).thenReturn("u1");
        var service = new UserSettingsService(mapper);
        var changes = new UserSettingsDTO.SaveReq();
        changes.setUiFontSize(17);
        var expected = UserSettingsService.defaultVO();
        expected.setUiFontSize(17);
        assertEquals(expected, service.patchSettings("u1", changes));
        verify(mapper).insert(any(UserSettings.class));
        var deleted = new UserSettings();
        deleted.setDeleted(1);
        deleted.setNotifySound(NotifySound.CHIME);
        deleted.setCustomCompanionName("已删除");
        when(mapper.lockIncludingDeleted("u1")).thenReturn(deleted);
        assertEquals(expected, service.patchSettings("u1", changes));
        verify(mapper).revive("u1");
        verify(mapper).update(any(UserSettings.class), any());
    }

    @Test
    void validatesEnumsRangesBooleansAndOwnerExistence() {
        UserSettingsMapper mapper = mock(UserSettingsMapper.class);
        UserSettingsService service = new UserSettingsService(mapper);

        BizException nullReq = assertThrows(BizException.class, () -> service.saveSettings("u1", null));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), nullReq.getCode());

        UserSettingsDTO.SaveReq badColor = validReq();
        badColor.setColorMode("neon");
        assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                assertThrows(BizException.class, () -> service.saveSettings("u1", badColor)).getCode());

        UserSettingsDTO.SaveReq badCompanion = validReq();
        badCompanion.setCompanionId("none");
        assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                assertThrows(BizException.class, () -> service.saveSettings("u1", badCompanion)).getCode());

        for (int badUi : new int[]{11, 19}) {
            UserSettingsDTO.SaveReq req = validReq();
            req.setUiFontSize(badUi);
            assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                    assertThrows(BizException.class, () -> service.saveSettings("u1", req)).getCode());
        }
        for (int badContent : new int[]{12, 23}) {
            UserSettingsDTO.SaveReq req = validReq();
            req.setContentFontSize(badContent);
            assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                    assertThrows(BizException.class, () -> service.saveSettings("u1", req)).getCode());
        }

        UserSettingsDTO.SaveReq missingBool = validReq();
        missingBool.setNotifyCompanion(null);
        assertEquals(ErrorCode.PARAM_INVALID.getCode(),
                assertThrows(BizException.class, () -> service.saveSettings("u1", missingBool)).getCode());

        when(mapper.lockOwner("missing")).thenReturn(null);
        BizException noUser = assertThrows(BizException.class, () -> service.saveSettings("missing", validReq()));
        assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), noUser.getCode());
    }
}

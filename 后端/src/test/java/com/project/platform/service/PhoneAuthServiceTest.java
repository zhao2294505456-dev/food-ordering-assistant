package com.project.platform.service;

import com.project.platform.config.JwtUtil;
import com.project.platform.config.SmsAuthProperties;
import com.project.platform.entity.PhoneChallenge;
import com.project.platform.entity.User;
import com.project.platform.mapper.PhoneAuthMapper;
import com.project.platform.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PhoneAuthServiceTest {
    PhoneAuthMapper auth;
    UserMapper users;
    SmsGateway gateway;
    SmsAuthProperties config;
    PhoneAuthService service;
    Map<String, PhoneChallenge> challenges;
    Map<String, String> active;
    Map<String, LocalDateTime> sent;
    Map<String, Long> rates;
    Map<String, Integer> identities;
    Map<Integer, User> accounts;
    final String phone = "13800000001";

    @BeforeEach
    void setup() {
        auth = mock(PhoneAuthMapper.class);
        users = mock(UserMapper.class);
        gateway = mock(SmsGateway.class);
        config = new SmsAuthProperties();
        config.setEnabled(true);
        config.setProvider("aliyun");
        config.setDemoEnabled(true);
        config.setAccessKeyId("test-key");
        config.setAccessKeySecret("test-secret");
        config.setSignName("test-sign");
        challenges = new HashMap<>();
        active = new HashMap<>();
        sent = new HashMap<>();
        rates = new HashMap<>();
        identities = new HashMap<>();
        accounts = new HashMap<>();
        JwtUtil jwt = mock(JwtUtil.class);
        when(jwt.generateToken(anyInt(), anyString())).thenReturn("jwt-token");
        service = new PhoneAuthService(auth, users, gateway, config, jwt,
                Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneId.of("Asia/Shanghai")));

        when(auth.lock(anyString())).thenAnswer(inv -> active.get(inv.getArgument(0)));
        when(auth.lastSent(anyString())).thenAnswer(inv -> sent.get(inv.getArgument(0)));
        doAnswer(inv -> {
            active.put(inv.getArgument(0), inv.getArgument(1));
            sent.put(inv.getArgument(0), inv.getArgument(2));
            return null;
        }).when(auth).reserve(anyString(), anyString(), any());
        doAnswer(inv -> {
            PhoneChallenge row = inv.getArgument(0);
            challenges.put(row.getId(), row);
            return null;
        }).when(auth).insertChallenge(any());
        when(auth.challenge(anyString())).thenAnswer(inv -> challenges.get(inv.getArgument(0)));
        doAnswer(inv -> {
            rates.merge(inv.getArgument(0), 1L, Long::sum);
            return null;
        }).when(auth).hit(anyString(), any());
        when(auth.hits(anyString())).thenAnswer(inv -> rates.getOrDefault(inv.getArgument(0), 0L));
        when(auth.userByPhone(anyString())).thenAnswer(inv -> identities.get(inv.getArgument(0)));
        when(auth.phoneByUser(anyInt())).thenAnswer(inv -> identities.entrySet().stream()
                .filter(e -> e.getValue().equals(inv.getArgument(0)))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null));
        doAnswer(inv -> {
            identities.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(auth).bind(anyString(), anyInt());
        doAnswer(inv -> {
            User row = inv.getArgument(0);
            // The existing MySQL user table requires an explicit creation time.
            assertNotNull(row.getCreateTime(), "Registration must satisfy the existing NOT NULL column");
            row.setId(accounts.size() + 100);
            accounts.put(row.getId(), row);
            return 1;
        }).when(users).insert(any());
        when(users.selectById(anyInt())).thenAnswer(inv -> accounts.get(inv.getArgument(0)));
        when(gateway.verify(anyString(), anyString(), anyString(), eq("654321"))).thenReturn(true);
    }

    @Test
    void disabledServiceNeverContactsProviderOrCreatesChallenge() {
        config.setEnabled(false);
        assertEquals("disabled", service.configView().mode());
        assertFalse(service.configView().enabled());
        assertThrows(IllegalArgumentException.class, () -> service.send(phone, null, true, "test-ip"));
        verifyNoInteractions(auth, gateway);
    }

    @Test
    void rejectsUnconsentedInvalidPhoneAndEnforcesResendCooldown() {
        assertThrows(IllegalArgumentException.class, () -> service.send(phone, null, false, "ip"));
        assertThrows(IllegalArgumentException.class, () -> service.send("123", null, true, "ip"));
        var sentResp = service.send(phone, null, true, "ip");
        assertEquals("aliyun", sentResp.mode());
        assertNull(sentResp.demoCode());
        assertThrows(IllegalArgumentException.class, () -> service.send(phone, null, true, "another-ip"));
        verify(gateway, times(1)).send(anyString(), anyString(), anyString());
    }

    @Test
    void fiveWrongCodesBlockFurtherProviderVerification() {
        var challenge = service.send(phone, null, true, "ip");
        for (int i = 0; i < 5; i++) {
            assertThrows(IllegalArgumentException.class, () -> service.login(phone, challenge.challengeId(), "000000", true));
        }
        assertThrows(IllegalArgumentException.class, () -> service.login(phone, challenge.challengeId(), "654321", true));
        verify(gateway, times(5)).verify(anyString(), anyString(), anyString(), anyString());
        assertEquals("FAILED", challenges.get(challenge.challengeId()).getStatus());
    }

    @Test
    void newVerifiedUserCanLoginOnlyOncePerChallengeAndDoesNotTrustLegacyTel() {
        var challenge = service.send(phone, null, true, "ip");
        var result = service.login(phone, challenge.challengeId(), "654321", true, "同学小王");
        assertTrue(result.isPhoneVerified());
        assertEquals("138****0001", result.getMobile());
        assertEquals("同学小王", result.getNickname());
        assertEquals(100, result.getId());
        assertEquals(100, identities.get(phone));
        verify(users, never()).selectByTel(anyString());
        assertThrows(IllegalArgumentException.class, () -> service.login(phone, challenge.challengeId(), "654321", true));
        verify(users, times(1)).insert(any());
    }

    @Test
    void expiredAndCrossPurposeOrWrongActorChallengeAreRejected() {
        User user1 = new User(); user1.setId(1); user1.setUsername("old1"); accounts.put(1, user1);
        User user2 = new User(); user2.setId(2); user2.setUsername("old2"); accounts.put(2, user2);
        var challenge = service.send(phone, 1, true, "ip");
        assertThrows(IllegalArgumentException.class, () -> service.login(phone, challenge.challengeId(), "654321", true));
        assertThrows(IllegalArgumentException.class, () -> service.bind(phone, challenge.challengeId(), "654321", 2, true));
        challenges.get(challenge.challengeId()).setExpiresAt(LocalDateTime.now(
                Clock.fixed(Instant.parse("2026-12-01T11:59:59Z"), ZoneId.of("Asia/Shanghai"))));
        assertThrows(IllegalArgumentException.class, () -> service.bind(phone, challenge.challengeId(), "654321", 1, true));
        verify(gateway, never()).verify(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void bindingRetainsExistingUserIdAndNeverRecreatesAccount() {
        User user = new User(); user.setId(7); user.setUsername("old_student"); user.setNickname("原来的同学");
        accounts.put(7, user);
        var challenge = service.send(phone, 7, true, "ip");
        var result = service.bind(phone, challenge.challengeId(), "654321", 7, true);
        assertEquals(7, result.getId());
        assertEquals("old_student", result.getUsername());
        assertEquals("原来的同学", result.getNickname());
        assertTrue(result.isPhoneVerified());
        verify(users, never()).insert(any());
        assertEquals(7, identities.get(phone));
    }

    @Test
    void bindingCannotMergeASecondAccountOrReplaceAnExistingPhone() {
        User user = new User(); user.setId(1); accounts.put(1, user);
        identities.put(phone, 99);
        assertThrows(IllegalArgumentException.class, () -> service.send(phone, 1, true, "ip"));
        assertEquals(99, identities.get(phone));
        identities.put("13900000002", 1);
        assertThrows(IllegalArgumentException.class, () -> service.send("13900000003", 1, true, "ip"));
    }

    @Test
    void globalDailyLimitStopsAnotherPhoneBeforeSending() {
        config.setDailyLimit(1);
        service.send(phone, null, true, "ip");
        assertThrows(IllegalArgumentException.class, () -> service.send("13900000002", null, true, "other-ip"));
        verify(gateway, times(1)).send(anyString(), anyString(), anyString());
    }

    @Test
    void providerFailureDoesNotPretendCodeWasSent() {
        doThrow(new IllegalArgumentException("provider unavailable")).when(gateway).send(anyString(), anyString(), anyString());
        assertThrows(IllegalArgumentException.class, () -> service.send(phone, null, true, "ip"));
        assertEquals("FAILED", challenges.values().iterator().next().getStatus());
        verify(users, never()).insert(any());
    }

    @Test
    void explicitDemoModeCompletesRegistrationWithoutSms() {
        config.setProvider("demo");
        config.setAccessKeyId("");
        config.setAccessKeySecret("");
        config.setSignName("");
        assertEquals("demo", service.configView().mode());
        assertTrue(service.configView().enabled());

        var sentResp = service.send(phone, null, true, "127.0.0.1");
        assertEquals("demo", sentResp.mode());
        assertNotNull(sentResp.demoCode());
        assertTrue(sentResp.demoCode().matches("[0-9]{6}"));
        String storedHash = challenges.get(sentResp.challengeId()).getCodeHash();
        assertNotNull(storedHash);
        assertEquals(64, storedHash.length());
        assertNotEquals(sentResp.demoCode(), storedHash);

        String wrongCode = "000000".equals(sentResp.demoCode()) ? "111111" : "000000";
        assertThrows(IllegalArgumentException.class, () -> service.login(phone, sentResp.challengeId(), wrongCode, true));

        var loginResp = service.login(phone, sentResp.challengeId(), sentResp.demoCode(), true, "");
        assertEquals("拼单同学0001", loginResp.getNickname());
        assertTrue(loginResp.isPhoneVerified());
        assertEquals("138****0001", loginResp.getMobile());
        verifyNoInteractions(gateway);

        // Single-use enforced in demo mode too
        assertThrows(IllegalArgumentException.class, () -> service.login(phone, sentResp.challengeId(), sentResp.demoCode(), true));
    }

    @Test
    void autoAndUnknownProvidersNeverFallBackToDemo() {
        config.setAccessKeyId("");
        config.setProvider("auto");
        assertEquals("disabled", service.configView().mode());
        config.setProvider("typo");
        assertEquals("disabled", service.configView().mode());
        verifyNoInteractions(auth, gateway);
    }

    @Test
    void boundPhoneLoginUsesExistingAccountAndRejectsDisabledAccount() {
        User old = new User(); old.setId(7); old.setUsername("original");
        accounts.put(7, old); identities.put(phone, 7);
        var challenge = service.send(phone, null, true, "ip");
        assertEquals(7, service.login(phone, challenge.challengeId(), "654321", true).getId());
        verify(users, never()).insert(any());
        old.setStatus("禁用");
        // A fresh code still cannot grant access to a disabled identity.
        challenges.get(challenge.challengeId()).setStatus("SENT");
        assertThrows(IllegalArgumentException.class,
                () -> service.login(phone, challenge.challengeId(), "654321", true));
    }

    @Test
    void challengeCannotCrossProviderModes() {
        config.setProvider("demo");
        var sentResp = service.send(phone, null, true, "ip");
        config.setProvider("aliyun");
        assertThrows(IllegalArgumentException.class,
                () -> service.login(phone, sentResp.challengeId(), "654321", true));
        verifyNoInteractions(gateway);
    }

    @Test
    void demoModeRejectsChallengeWithoutStoredHash() {
        config.setProvider("demo");
        var challenge = new PhoneChallenge();
        challenge.setId("11111111-1111-1111-1111-111111111111");
        challenge.setPhone(phone);
        challenge.setPurpose("LOGIN");
        challenge.setStatus("SENT");
        challenge.setCodeHash("");
        challenge.setExpiresAt(LocalDateTime.of(2026, 12, 1, 21, 0));
        challenges.put(challenge.getId(), challenge);
        active.put(phone, challenge.getId());

        assertThrows(IllegalArgumentException.class, () -> service.login(phone, challenge.getId(), "123456", true));
        verifyNoInteractions(gateway);
    }
}

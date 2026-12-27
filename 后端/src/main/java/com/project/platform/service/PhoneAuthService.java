package com.project.platform.service;

import com.project.platform.config.JwtUtil;
import com.project.platform.config.SmsAuthProperties;
import com.project.platform.entity.PhoneChallenge;
import com.project.platform.entity.User;
import com.project.platform.mapper.PhoneAuthMapper;
import com.project.platform.mapper.UserMapper;
import com.project.platform.vo.LoginVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

@Service
public class PhoneAuthService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PhoneAuthMapper auth;
    private final UserMapper users;
    private final SmsGateway gateway;
    private final SmsAuthProperties config;
    private final JwtUtil jwt;
    private final Clock clock;
    @Autowired(required = false)
    private com.project.platform.infrastructure.cloudbase.CloudbasePhoneAuthOperations cloudbasePhone;

    @Autowired
    public PhoneAuthService(PhoneAuthMapper auth, UserMapper users, SmsGateway gateway, SmsAuthProperties config, JwtUtil jwt) {
        this(auth, users, gateway, config, jwt, Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    PhoneAuthService(PhoneAuthMapper auth, UserMapper users, SmsGateway gateway, SmsAuthProperties config, JwtUtil jwt, Clock clock) {
        this.auth = auth;
        this.users = users;
        this.gateway = gateway;
        this.config = config;
        this.jwt = jwt;
        this.clock = clock;
    }

    public record ConfigView(boolean enabled, String mode, String message) {}
    public record Sent(String challengeId, int retryAfter, int expiresIn, String mode, String demoCode) {}
    public record Status(boolean verified, String maskedPhone) {}

    public ConfigView configView() {
        String mode = config.activeMode();
        if ("aliyun".equals(mode)) {
            return new ConfigView(true, "aliyun", "验证码将通过短信发送至你的手机，5分钟内有效");
        }
        if ("demo".equals(mode)) {
            return new ConfigView(true, "demo", "当前为本地演示模式，不发送短信、不验证号码归属；仅限独立测试库，获取后显示6位演示验证码");
        }
        return new ConfigView(false, "disabled", "短信验证码服务尚未开启，请先使用账号密码注册或登录");
    }

    public Status status(Integer userId) {
        if (userId == null) return new Status(false, "");
        String phone = auth.phoneByUser(userId);
        return new Status(phone != null, phone == null ? "" : mask(phone));
    }

    public boolean hasBinding(Integer userId) {
        return userId != null && auth.phoneByUser(userId) != null;
    }

    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public Sent send(String phone, Integer actorId, boolean consent, String ip) {
        requireReady();
        String normalizedPhone = normalizePhone(phone);
        if (!consent) throw new IllegalArgumentException("请先阅读并同意手机号使用说明");
        if (cloudbasePhone != null) return cloudbasePhone.send(normalizedPhone, actorId, ip);
        if (actorId != null) {
            requireUser(actorId);
            if (auth.phoneByUser(actorId) != null) {
                throw new IllegalArgumentException("此账号已绑定手机号，本次暂不支持换绑");
            }
            if (auth.userByPhone(normalizedPhone) != null) {
                throw new IllegalArgumentException("该手机号已绑定其他账号，不能自动合并账号");
            }
        }
        auth.guard(normalizedPhone);
        auth.lock(normalizedPhone);
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime last = auth.lastSent(normalizedPhone);
        if (last != null && last.plusSeconds(60).isAfter(now)) {
            throw new IllegalArgumentException("请等待60秒后再获取验证码");
        }
        // 固定顺序锁计数器，限制单实例与多实例的发送成本；失败也保留计数。
        limit("day:" + now.toLocalDate(), Math.max(1, config.getDailyLimit()), now.plusDays(2));
        limit("ipday:" + hash(ip) + ":" + now.toLocalDate(), 30, now.plusDays(2));
        limit("ipmin:" + hash(ip) + ":" + now.withSecond(0).withNano(0), 5, now.plusMinutes(2));
        limit("phone:" + hash(normalizedPhone) + ":" + now.toLocalDate(), 10, now.plusDays(2));

        String mode = config.activeMode();
        PhoneChallenge challenge = new PhoneChallenge();
        challenge.setId(UUID.randomUUID().toString());
        challenge.setPhone(normalizedPhone);
        challenge.setActorId(actorId);
        challenge.setPurpose(actorId == null ? "LOGIN" : "BIND");
        challenge.setStatus("SENDING");
        challenge.setCodeHash("");
        challenge.setExpiresAt(now.plusMinutes(5));
        auth.insertChallenge(challenge);
        auth.reserve(normalizedPhone, challenge.getId(), now);

        String demoCode = null;
        try {
            if ("demo".equals(mode)) {
                demoCode = String.format("%06d", RANDOM.nextInt(1_000_000));
                challenge.setCodeHash(hash(challenge.getId() + ":" + demoCode));
            } else {
                gateway.send(normalizedPhone, challenge.getPurpose(), challenge.getId());
            }
            challenge.setStatus("SENT");
        } catch (IllegalArgumentException error) {
            challenge.setStatus("FAILED");
            auth.updateChallenge(challenge);
            throw error;
        }
        auth.updateChallenge(challenge);
        auth.cleanupRates(now);
        auth.cleanupChallenges(now.minusDays(1));
        return new Sent(challenge.getId(), 60, 300, mode, demoCode);
    }

    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public LoginVO login(String phone, String challengeId, String code, boolean consent) {
        return login(phone, challengeId, code, consent, null);
    }

    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public LoginVO login(String phone, String challengeId, String code, boolean consent, String nickname) {
        if (!consent) throw new IllegalArgumentException("请先阅读并同意手机号使用说明");
        String cleanNickname = normalizeNickname(nickname);
        String normalizedPhone = normalizePhone(phone);
        if (cloudbasePhone != null) return cloudbasePhone.verifyAndLogin(normalizedPhone, challengeId, code, null, cleanNickname);
        verify(normalizedPhone, challengeId, code, null);
        Integer userId = auth.userByPhone(normalizedPhone);
        User user;
        if (userId != null) {
            user = requireUser(userId);
        } else {
            // 旧 tel 字段未经验证，禁止凭 tel 自动接管旧账号。老账号须先登录再绑定。
            user = new User();
            user.setUsername("p_" + UUID.randomUUID().toString().replace("-", "").substring(0, 18));
            user.setPassword(com.project.platform.config.PasswordHashes.encode(UUID.randomUUID().toString()));
            user.setNickname(cleanNickname.isEmpty() ? ("拼单同学" + normalizedPhone.substring(7)) : cleanNickname);
            user.setTel(normalizedPhone);
            user.setCreateTime(LocalDateTime.now(clock));
            user.setStatus("启用");
            users.insert(user);
            auth.bind(normalizedPhone, user.getId());
        }
        return profile(user, normalizedPhone);
    }

    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public LoginVO bind(String phone, String challengeId, String code, Integer userId, boolean consent) {
        User user = requireUser(userId);
        if (!consent) throw new IllegalArgumentException("请先阅读并同意手机号使用说明");
        String normalizedPhone = normalizePhone(phone);
        if (cloudbasePhone != null) return cloudbasePhone.verifyAndLogin(normalizedPhone, challengeId, code, userId, "");
        verify(normalizedPhone, challengeId, code, userId);
        if (auth.phoneByUser(userId) != null) {
            throw new IllegalArgumentException("此账号已绑定手机号，本次暂不支持换绑");
        }
        if (auth.userByPhone(normalizedPhone) != null) {
            throw new IllegalArgumentException("该手机号已绑定其他账号，不能自动合并账号");
        }
        auth.bind(normalizedPhone, userId);
        // 只更新联络号，不改变用户ID、账号名或既有拼单关系。
        User change = new User();
        change.setId(userId);
        change.setTel(normalizedPhone);
        users.updateById(change);
        return profile(user, normalizedPhone);
    }

    private void verify(String phone, String id, String code, Integer actorId) {
        requireReady();
        if (code == null || !code.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("请输入6位短信验证码");
        }
        if (id == null || !id.matches("[a-f0-9-]{36}")) {
            throw new IllegalArgumentException("请先获取验证码");
        }
        auth.guard(phone);
        String active = auth.lock(phone);
        PhoneChallenge challenge = auth.challenge(id);
        if (challenge == null || !phone.equals(challenge.getPhone()) || !Objects.equals(actorId, challenge.getActorId())
                || !Objects.equals(active, id) || !Objects.equals(challenge.getPurpose(), actorId == null ? "LOGIN" : "BIND")
                || config.isDemoMode() != (challenge.getCodeHash() != null && !challenge.getCodeHash().isBlank())
                || !"SENT".equals(challenge.getStatus()) || !challenge.getExpiresAt().isAfter(LocalDateTime.now(clock))) {
            throw new IllegalArgumentException("验证码已失效或与当前操作不符，请重新获取");
        }
        if (challenge.getAttempts() >= 5) {
            throw new IllegalArgumentException("验证码尝试次数过多，请重新获取");
        }
        challenge.setAttempts(challenge.getAttempts() + 1);
        auth.updateChallenge(challenge);

        boolean passed;
        if (config.isDemoMode()) {
            String storedHash = challenge.getCodeHash();
            if (storedHash == null || storedHash.isBlank()) {
                passed = false;
            } else {
                byte[] expected = storedHash.getBytes(StandardCharsets.UTF_8);
                byte[] actual = hash(id + ":" + code).getBytes(StandardCharsets.UTF_8);
                passed = MessageDigest.isEqual(expected, actual);
            }
        } else {
            passed = gateway.verify(phone, challenge.getPurpose(), id, code);
        }

        if (!passed) {
            if (challenge.getAttempts() >= 5) {
                challenge.setStatus("FAILED");
                auth.updateChallenge(challenge);
            }
            throw new IllegalArgumentException("验证码错误，请检查验证码内容");
        }
        challenge.setStatus("VERIFIED");
        auth.updateChallenge(challenge);
    }

    private User requireUser(Integer id) {
        User user = id == null ? null : users.selectById(id);
        if (user == null || "禁用".equals(user.getStatus())) {
            throw new IllegalArgumentException("账号不存在或已被禁用");
        }
        return user;
    }

    private LoginVO profile(User user, String phone) {
        LoginVO vo = new LoginVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setAvatarUrl(user.getAvatarUrl());
        vo.setMobile(mask(phone));
        vo.setPhoneVerified(true);
        vo.setToken(jwt.generateToken(user.getId(), user.getUsername()));
        return vo;
    }

    private void limit(String key, int max, LocalDateTime expires) {
        auth.hit(key, expires);
        if (auth.hits(key) > max) {
            throw new IllegalArgumentException("验证码请求过于频繁，请稍后或明天重试");
        }
    }

    private void requireReady() {
        if (!config.ready()) {
            throw new IllegalArgumentException("短信验证码服务尚未配置，请联系项目管理员");
        }
    }

    private String normalizePhone(String phone) {
        String trimmed = phone == null ? "" : phone.trim();
        if (!trimmed.matches("1[3-9][0-9]{9}")) {
            throw new IllegalArgumentException("请输入中国大陆11位手机号");
        }
        return trimmed;
    }

    private String normalizeNickname(String nickname) {
        if (nickname == null) return "";
        String trimmed = nickname.trim();
        if (trimmed.length() > 20) {
            throw new IllegalArgumentException("昵称最多20个字");
        }
        return trimmed;
    }

    static String mask(String phone) {
        return phone.substring(0, 3) + "****" + phone.substring(7);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest((value == null ? "unknown" : value).getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception error) {
            throw new IllegalStateException("无法初始化摘要算法");
        }
    }
}

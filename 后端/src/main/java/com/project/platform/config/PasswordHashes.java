package com.project.platform.config;

import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 新写入使用带随机盐的 PBKDF2；兼容已有本地账号，成功登录后可升级。 */
public final class PasswordHashes {
    private static final String PREFIX = "{pbkdf2}";
    private static final Pbkdf2PasswordEncoder ENCODER = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    static { ENCODER.setEncodeHashAsBase64(true); }
    private PasswordHashes() {}
    public static boolean encoded(String value) { return value != null && value.startsWith(PREFIX); }
    public static String encode(String raw) { return PREFIX + ENCODER.encode(raw); }
    public static boolean matches(String raw, String stored) {
        if (raw == null || stored == null) return false;
        if (encoded(stored)) {
            try { return ENCODER.matches(raw, stored.substring(PREFIX.length())); }
            catch (IllegalArgumentException error) { return false; }
        }
        return MessageDigest.isEqual(raw.getBytes(StandardCharsets.UTF_8), stored.getBytes(StandardCharsets.UTF_8));
    }
}

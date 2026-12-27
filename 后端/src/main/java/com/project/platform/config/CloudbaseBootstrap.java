package com.project.platform.config;

import com.project.platform.entity.Admin;
import com.project.platform.mapper.AdminMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;

/** 仅云端首次创建管理员，不增加公众注册接口，不覆盖任何已有账号。 */
@Component
@Profile("cloudbase")
public class CloudbaseBootstrap implements ApplicationRunner {
    private final Environment env;
    private final AdminMapper admins;
    private final JdbcTemplate db;
    public CloudbaseBootstrap(Environment env, AdminMapper admins, JdbcTemplate db) {
        this.env=env; this.admins=admins; this.db=db;
        if (!env.matchesProfiles("postgres")) throw new IllegalStateException("CloudBase 请同时启用 postgres profile");
        if (env.getProperty("CAMPUS_JWT_SECRET", "").getBytes(java.nio.charset.StandardCharsets.UTF_8).length<32)
            throw new IllegalStateException("请配置至少32字节且固定的 CAMPUS_JWT_SECRET，避免容器重启使登录失效");
        if ("demo".equals(env.getProperty("campus.sms.provider")))
            throw new IllegalStateException("公网部署不允许短信演示验证码模式");
    }
    @Override public void run(ApplicationArguments args) {
        String name=env.getProperty("CAMPUS_BOOTSTRAP_ADMIN", "");
        String password=env.getProperty("CAMPUS_BOOTSTRAP_PASSWORD", "");
        if (name.isBlank() && password.isBlank()) return;
        if (!name.matches("[A-Za-z0-9_]{3,20}") || password.length()<12 || password.length()>64)
            throw new IllegalStateException("初始管理员需要3至20位账号和12至64位密码");
        if (db.queryForObject("SELECT COUNT(*) FROM admin", Long.class)>0) return;
        Admin admin=new Admin(); admin.setUsername(name); admin.setPassword(PasswordHashes.encode(password));
        admin.setNickname("平台管理员"); admin.setRoles("管理员"); admin.setStatus("启用");
        admins.insert(admin);
    }
}

package com.project.platform.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "campus.sms")
public class SmsAuthProperties {
    private boolean enabled = true;
    /** auto | aliyun | demo | disabled */
    private String provider = "auto";
    private boolean demoEnabled = false;
    private String accessKeyId = "";
    private String accessKeySecret = "";
    private String securityToken = "";
    private String signName = "";
    private String loginTemplate = "100001";
    private String bindTemplate = "100004";
    private String schemePrefix = "campus";
    private int dailyLimit = 200;

    public boolean aliyunReady() {
        return enabled
                && accessKeyId != null && !accessKeyId.isBlank()
                && accessKeySecret != null && !accessKeySecret.isBlank()
                && signName != null && !signName.isBlank()
                && loginTemplate != null && !loginTemplate.isBlank()
                && bindTemplate != null && !bindTemplate.isBlank()
                && schemePrefix != null && schemePrefix.matches("[A-Za-z0-9_]{1,10}");
    }

    public String activeMode() {
        if (!enabled) return "disabled";
        String mode = provider == null ? "auto" : provider.trim().toLowerCase(Locale.ROOT);
        if ("disabled".equals(mode)) return "disabled";
        if ("aliyun".equals(mode)) return aliyunReady() ? "aliyun" : "disabled";
        if ("demo".equals(mode)) return demoEnabled ? "demo" : "disabled";
        if ("auto".equals(mode) && aliyunReady()) return "aliyun";
        return "disabled";
    }

    public boolean ready() {
        return !"disabled".equals(activeMode());
    }

    public boolean isDemoMode() {
        return "demo".equals(activeMode());
    }

    public boolean isAliyunMode() {
        return "aliyun".equals(activeMode());
    }

    public String scheme(String purpose) {
        return schemePrefix + "_" + purpose.toLowerCase(Locale.ROOT);
    }
}

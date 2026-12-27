package com.project.platform.service;

import java.time.LocalDateTime;
import java.time.ZoneId;

/** 与用户端截止时间一致的固定业务时区，不依赖主机默认时区。 */
final class CampusClock {
    private CampusClock() {}
    static LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")); }
}

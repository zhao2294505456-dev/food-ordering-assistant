package com.project.platform.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import jakarta.annotation.Resource;

/**
 * 旧库平滑升级：应用启动时检查拼单表是否缺少取餐点经纬度列，缺失才补列。
 * 与 db/group-order-map.sql 等价，只做幂等加列，不删除、不重建表或已有数据。
 * 全新库由 group-order.sql 建表时直接带齐列，这里检查后不会重复执行。
 */
@Slf4j
@Component
@org.springframework.context.annotation.Profile("!postgres")
public class GroupOrderMapMigrator implements ApplicationRunner {

    @Resource
    private JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        addColumnIfMissing("pickup_lat",
                "ALTER TABLE campus_group_order ADD COLUMN pickup_lat DECIMAL(10,6) NULL "
                        + "COMMENT '取餐点纬度，GCJ-02；旧拼单可为空' AFTER pickup_point");
        addColumnIfMissing("pickup_lng",
                "ALTER TABLE campus_group_order ADD COLUMN pickup_lng DECIMAL(10,6) NULL "
                        + "COMMENT '取餐点经度，GCJ-02；旧拼单可为空' AFTER pickup_lat");
    }

    private void addColumnIfMissing(String column, String ddl) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS "
                            + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'campus_group_order' AND COLUMN_NAME = ?",
                    Integer.class, column);
            if (count == null || count == 0) {
                jdbcTemplate.execute(ddl);
                log.info("拼单表已补充坐标列 {}", column);
            }
        } catch (Exception e) {
            log.warn("跳过拼单坐标列 {} 检查：{}", column, e.getMessage());
        }
    }
}

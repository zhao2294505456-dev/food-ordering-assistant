package com.project.platform.service;

import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** 只清理由本模块创建、超过30天的幂等记录，不清理任何业务数据。 */
@Configuration
@EnableScheduling
public class GroupIdempotencyRetention {
    @org.springframework.beans.factory.annotation.Value("${campus.database.postgresql:false}")
    private boolean postgres;
    private final JdbcTemplate db;
    public GroupIdempotencyRetention(JdbcTemplate db) { this.db=db; }
    @Scheduled(initialDelay = 3600000, fixedDelay = 21600000)
    public void cleanup() {
        if (postgres) {
            db.update("DELETE FROM campus_group_management_idempotency WHERE (actor_id,request_key) IN "
                + "(SELECT actor_id,request_key FROM campus_group_management_idempotency WHERE created_at < CURRENT_TIMESTAMP - INTERVAL '30 days' ORDER BY created_at LIMIT 500)");
        } else {
            db.update("DELETE FROM campus_group_management_idempotency WHERE created_at < DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 30 DAY) ORDER BY created_at LIMIT 500");
        }
    }
}

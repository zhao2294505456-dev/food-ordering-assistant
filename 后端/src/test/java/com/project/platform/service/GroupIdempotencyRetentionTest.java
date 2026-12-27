package com.project.platform.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@Transactional
class GroupIdempotencyRetentionTest {
    @Autowired JdbcTemplate db;
    @Autowired GroupIdempotencyRetention retention;
    @Test void deletesOnlyExpiredModuleRecords() {
        int actor=-(int)(System.nanoTime() % 1000000000)-1;
        String old=UUID.randomUUID().toString(), recent=UUID.randomUUID().toString();
        db.update("INSERT INTO campus_group_management_idempotency(actor_id,request_key,request_hash,response_json,created_at) VALUES (?,?,?,?,?),(?,?,?,?,CURRENT_TIMESTAMP)",actor,old,"x".repeat(64),"{}",java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(31),actor,recent,"x".repeat(64),"{}");
        retention.cleanup();
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM campus_group_management_idempotency WHERE actor_id=? AND request_key=?",Integer.class,actor,old));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM campus_group_management_idempotency WHERE actor_id=? AND request_key=?",Integer.class,actor,recent));
    }
}

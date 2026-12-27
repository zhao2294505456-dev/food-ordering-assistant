package com.project.platform.mapper;

import org.apache.ibatis.annotations.*;
import java.time.LocalDateTime;

public interface GroupDeliveryEtaMapper {
    record Row(String groupId, LocalDateTime etaStart, LocalDateTime etaEnd, String source,
               LocalDateTime screenshotAt, long version, LocalDateTime updatedAt) {}
    record Draft(String id, String groupId, Integer actorId, LocalDateTime recognizedAt, LocalDateTime expiresAt) {}
    @Select("SELECT group_id,eta_start,eta_end,source,screenshot_at,version,updated_at FROM campus_group_delivery_eta WHERE group_id=#{id}")
    Row find(String id);
    @Insert("""
        INSERT INTO campus_group_delivery_eta(group_id,eta_start,eta_end,source,screenshot_at,version,updated_at)
        VALUES(#{groupId},#{etaStart},#{etaEnd},#{source},#{screenshotAt},#{version},#{updatedAt})
        ON DUPLICATE KEY UPDATE eta_start=VALUES(eta_start),eta_end=VALUES(eta_end),source=VALUES(source),
        screenshot_at=VALUES(screenshot_at),version=VALUES(version),updated_at=VALUES(updated_at)
        """)
    @Insert(value = """
        INSERT INTO campus_group_delivery_eta(group_id,eta_start,eta_end,source,screenshot_at,version,updated_at)
        VALUES(#{groupId},#{etaStart},#{etaEnd},#{source},#{screenshotAt},#{version},#{updatedAt})
        ON CONFLICT (group_id) DO UPDATE SET eta_start=EXCLUDED.eta_start,eta_end=EXCLUDED.eta_end,source=EXCLUDED.source,
        screenshot_at=EXCLUDED.screenshot_at,version=EXCLUDED.version,updated_at=EXCLUDED.updated_at
        """, databaseId = "postgresql")
    void save(Row row);
    @Insert("INSERT INTO campus_group_delivery_eta_draft(id,group_id,actor_id,recognized_at,expires_at) VALUES(#{id},#{groupId},#{actorId},#{recognizedAt},#{expiresAt})")
    void insertDraft(Draft draft);
    @Select("SELECT id,group_id,actor_id,recognized_at,expires_at FROM campus_group_delivery_eta_draft WHERE id=#{id}")
    Draft draft(String id);
    @Delete("DELETE FROM campus_group_delivery_eta_draft WHERE id=#{id}")
    void consume(String id);
    @Delete("DELETE FROM campus_group_delivery_eta_draft WHERE expires_at < #{now}")
    void cleanup(LocalDateTime now);
}

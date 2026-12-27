package com.project.platform.mapper;

import org.apache.ibatis.annotations.*;
import java.time.LocalDateTime;

public interface GroupDeliveryLinkMapper {
    record Row(String groupId, String shareUrl, LocalDateTime updatedAt, String shareText) {
        public Row(String groupId, String shareUrl, LocalDateTime updatedAt) { this(groupId, shareUrl, updatedAt, ""); }
    }

    @Select("SELECT group_id, share_url, updated_at, share_text FROM campus_group_delivery_link WHERE group_id = #{id}")
    Row find(String id);

    @Insert("""
        INSERT INTO campus_group_delivery_link (group_id, share_url, share_text)
        VALUES (#{groupId}, #{shareUrl}, #{shareText})
        ON DUPLICATE KEY UPDATE share_url = VALUES(share_url), share_text = VALUES(share_text), updated_at = CURRENT_TIMESTAMP
        """)
    @Insert(value = """
        INSERT INTO campus_group_delivery_link (group_id, share_url, share_text)
        VALUES (#{groupId}, #{shareUrl}, #{shareText})
        ON CONFLICT (group_id) DO UPDATE SET share_url = EXCLUDED.share_url, share_text = EXCLUDED.share_text, updated_at = CURRENT_TIMESTAMP
        """, databaseId = "postgresql")
    void save(@Param("groupId") String groupId, @Param("shareUrl") String shareUrl, @Param("shareText") String shareText);
}

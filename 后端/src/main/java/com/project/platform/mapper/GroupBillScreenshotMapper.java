package com.project.platform.mapper;

import org.apache.ibatis.annotations.*;
import java.time.LocalDateTime;

public interface GroupBillScreenshotMapper {
    record Row(String groupId, byte[] imagePng, LocalDateTime updatedAt) {}

    @Select("SELECT group_id, image_png, updated_at FROM campus_group_bill_screenshot WHERE group_id = #{id}")
    Row find(String id);

    @Insert("""
        INSERT INTO campus_group_bill_screenshot (group_id, image_png)
        VALUES (#{groupId}, #{imagePng})
        ON DUPLICATE KEY UPDATE image_png = VALUES(image_png), updated_at = CURRENT_TIMESTAMP
        """)
    @Insert(value = """
        INSERT INTO campus_group_bill_screenshot (group_id, image_png)
        VALUES (#{groupId}, #{imagePng})
        ON CONFLICT (group_id) DO UPDATE SET image_png = EXCLUDED.image_png, updated_at = CURRENT_TIMESTAMP
        """, databaseId = "postgresql")
    void save(@Param("groupId") String groupId, @Param("imagePng") byte[] imagePng);
}

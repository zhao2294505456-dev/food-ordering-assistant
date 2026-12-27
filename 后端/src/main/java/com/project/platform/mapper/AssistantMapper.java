package com.project.platform.mapper;

import com.project.platform.vo.AssistantView;
import org.apache.ibatis.annotations.*;
import java.util.List;

public interface AssistantMapper {
    @Select("SELECT available_cents, enabled, version FROM campus_assistant_offer WHERE group_id = #{id}")
    AssistantView.Offer offer(String id);

    @Insert("""
        INSERT INTO campus_assistant_offer (group_id, available_cents, enabled, version)
        VALUES (#{id}, #{cents}, #{enabled}, 1)
        ON DUPLICATE KEY UPDATE available_cents = VALUES(available_cents), enabled = VALUES(enabled),
          version = version + 1, updated_at = CURRENT_TIMESTAMP
        """)
    @Insert(value = """
        INSERT INTO campus_assistant_offer (group_id, available_cents, enabled, version)
        VALUES (#{id}, #{cents}, #{enabled}, 1)
        ON CONFLICT (group_id) DO UPDATE SET available_cents = EXCLUDED.available_cents, enabled = EXCLUDED.enabled,
          version = campus_assistant_offer.version + 1, updated_at = CURRENT_TIMESTAMP
        """, databaseId = "postgresql")
    void saveOffer(@Param("id") String id, @Param("cents") Integer cents, @Param("enabled") boolean enabled);

    // 只读取公开招募摘要和发起人主动公开的参考金额，不关联个人餐品、收款码、账单或举报。
    @Select("""
        SELECT g.id, g.shop_name, g.demand, g.pickup_point,
          (SELECT COUNT(*) FROM campus_group_active_member m WHERE m.group_id = g.id) member_count,
          p.deadline, CASE WHEN o.enabled = TRUE THEN o.available_cents END available_cents,
          CASE WHEN o.enabled = TRUE THEN o.updated_at END amount_updated_at
        FROM campus_group_order g
        LEFT JOIN campus_group_plan p ON p.group_id = g.id
        LEFT JOIN campus_assistant_offer o ON o.group_id = g.id
        WHERE g.status = 'OPEN' AND (p.deadline IS NULL OR p.deadline > DATE_ADD(UTC_TIMESTAMP(), INTERVAL 8 HOUR))
          AND NOT EXISTS (SELECT 1 FROM campus_group_management gm
                          WHERE gm.group_id = g.id AND gm.recruitment_paused = TRUE)
          AND g.owner_id NOT IN (SELECT blocked_id FROM campus_user_block WHERE blocker_id = #{userId})
          AND g.owner_id NOT IN (SELECT blocker_id FROM campus_user_block WHERE blocked_id = #{userId})
          AND g.shop_name = #{shopName} AND g.pickup_point = #{pickupPoint}
          AND NOT EXISTS (SELECT 1 FROM campus_group_active_member mine
                          WHERE mine.group_id = g.id AND mine.user_id = #{userId})
        ORDER BY CASE WHEN o.enabled = TRUE AND o.available_cents >= #{gapCents} THEN 0
                      WHEN o.enabled = TRUE THEN 1 ELSE 2 END,
          CASE WHEN o.enabled = TRUE THEN ABS(o.available_cents - #{gapCents}) ELSE 0 END,
          g.created_at DESC, g.id DESC LIMIT 2
        """)
    @Select(value = """
        SELECT g.id, g.shop_name, g.demand, g.pickup_point,
          (SELECT COUNT(*) FROM campus_group_active_member m WHERE m.group_id = g.id) member_count,
          p.deadline, CASE WHEN o.enabled = TRUE THEN o.available_cents END available_cents,
          CASE WHEN o.enabled = TRUE THEN o.updated_at END amount_updated_at
        FROM campus_group_order g
        LEFT JOIN campus_group_plan p ON p.group_id = g.id
        LEFT JOIN campus_assistant_offer o ON o.group_id = g.id
        WHERE g.status = 'OPEN' AND (p.deadline IS NULL OR p.deadline > (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Shanghai'))
          AND NOT EXISTS (SELECT 1 FROM campus_group_management gm
                          WHERE gm.group_id = g.id AND gm.recruitment_paused = TRUE)
          AND g.owner_id NOT IN (SELECT blocked_id FROM campus_user_block WHERE blocker_id = #{userId})
          AND g.owner_id NOT IN (SELECT blocker_id FROM campus_user_block WHERE blocked_id = #{userId})
          AND g.shop_name = #{shopName} AND g.pickup_point = #{pickupPoint}
          AND NOT EXISTS (SELECT 1 FROM campus_group_active_member mine
                          WHERE mine.group_id = g.id AND mine.user_id = #{userId})
        ORDER BY CASE WHEN o.enabled = TRUE AND o.available_cents >= #{gapCents} THEN 0
                      WHEN o.enabled = TRUE THEN 1 ELSE 2 END,
          CASE WHEN o.enabled = TRUE THEN ABS(o.available_cents - #{gapCents}) ELSE 0 END,
          g.created_at DESC, g.id DESC LIMIT 2
        """, databaseId = "postgresql")
    List<AssistantView.Candidate> candidates(@Param("userId") Integer userId,
        @Param("shopName") String shopName, @Param("pickupPoint") String pickupPoint,
        @Param("gapCents") int gapCents);
}

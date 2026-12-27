package com.project.platform.mapper;

import com.project.platform.entity.GroupOrder;
import com.project.platform.vo.GroupOrderView;
import org.apache.ibatis.annotations.*;
import java.math.BigDecimal;
import java.util.List;

public interface GroupOrderMapper {
    @Insert("""
        INSERT INTO campus_group_order
          (id, owner_id, shop_name, demand, pickup_point, pickup_lat, pickup_lng, status, meituan_url, taobao_url)
        VALUES (#{id}, #{ownerId}, #{shopName}, #{demand}, #{pickupPoint}, #{pickupLat}, #{pickupLng}, 'OPEN', #{meituanUrl}, #{taobaoUrl})
        """)
    void insert(GroupOrder order);

    @Insert("INSERT INTO campus_group_plan (group_id, deadline) VALUES (#{id}, #{deadline})")
    void insertPlan(GroupOrder order);

    @Select("SELECT g.*, p.deadline, gm.management_version FROM campus_group_order g LEFT JOIN campus_group_plan p ON p.group_id = g.id LEFT JOIN campus_group_management gm ON gm.group_id=g.id WHERE g.id = #{id}")
    GroupOrder find(String id);

    @Select("SELECT g.*, p.deadline, gm.management_version FROM campus_group_order g LEFT JOIN campus_group_plan p ON p.group_id = g.id LEFT JOIN campus_group_management gm ON gm.group_id=g.id WHERE g.id = #{id} FOR UPDATE")
    @Select(value = "SELECT g.*, p.deadline, gm.management_version FROM campus_group_order g LEFT JOIN campus_group_plan p ON p.group_id = g.id LEFT JOIN campus_group_management gm ON gm.group_id=g.id WHERE g.id = #{id} FOR UPDATE OF g", databaseId = "postgresql")
    GroupOrder lock(String id);

    @Select("""
        <script>
        SELECT g.id, g.owner_id, COALESCE(NULLIF(u.nickname, ''), CONCAT('同学', g.owner_id)) owner_name,
          g.shop_name, g.demand, g.pickup_point, g.pickup_lat, g.pickup_lng, g.status,
          (SELECT COUNT(*) FROM campus_group_active_member m WHERE m.group_id = g.id) member_count,
          <choose>
            <when test="userLat != null and userLng != null">
              ROUND(6371000 * 2 * ASIN(SQRT(
                POWER(SIN(RADIANS((g.pickup_lat - #{userLat}) / 2)), 2)
                + COS(RADIANS(#{userLat})) * COS(RADIANS(g.pickup_lat))
                * POWER(SIN(RADIANS((g.pickup_lng - #{userLng}) / 2)), 2)
              )), 1) AS distance_meters,
            </when>
            <otherwise>NULL AS distance_meters,</otherwise>
          </choose>
          g.created_at, p.deadline
        FROM campus_group_order g LEFT JOIN `user` u ON u.id = g.owner_id
        LEFT JOIN campus_group_plan p ON p.group_id = g.id
        WHERE
        <choose>
          <when test="mine">EXISTS (SELECT 1 FROM campus_group_active_member mine
            WHERE mine.group_id = g.id AND mine.user_id = #{userId})</when>
          <otherwise>g.status = 'OPEN' AND (p.deadline IS NULL OR p.deadline &gt; DATE_ADD(UTC_TIMESTAMP(), INTERVAL 8 HOUR))
            AND NOT EXISTS (SELECT 1 FROM campus_group_management gm WHERE gm.group_id=g.id AND gm.recruitment_paused=TRUE)
            AND g.owner_id NOT IN (SELECT blocked_id FROM campus_user_block WHERE blocker_id = #{userId})
            AND g.owner_id NOT IN (SELECT blocker_id FROM campus_user_block WHERE blocked_id = #{userId})</otherwise>
        </choose>
        <if test="userLat != null and userLng != null and radiusMeters != null and radiusMeters > 0">
          AND g.pickup_lat IS NOT NULL AND g.pickup_lng IS NOT NULL
          HAVING distance_meters &lt;= #{radiusMeters}
        </if>
        ORDER BY
        <choose>
          <when test="userLat != null and userLng != null">
            (g.pickup_lat IS NULL) ASC, distance_meters ASC, g.created_at DESC, g.id DESC
          </when>
          <otherwise>g.created_at DESC, g.id DESC</otherwise>
        </choose>
        LIMIT #{offset}, #{size}
        </script>
        """)
    @Select(value = """
        <script>
        SELECT * FROM (
        SELECT g.id, g.owner_id, COALESCE(NULLIF(u.nickname, ''), CONCAT('同学', g.owner_id)) owner_name,
          g.shop_name, g.demand, g.pickup_point, g.pickup_lat, g.pickup_lng, g.status,
          (SELECT COUNT(*) FROM campus_group_active_member m WHERE m.group_id = g.id) member_count,
          <choose>
            <when test="userLat != null and userLng != null">
              ROUND(6371000 * 2 * ASIN(SQRT(
                POWER(SIN(RADIANS((g.pickup_lat - #{userLat}) / 2)), 2)
                + COS(RADIANS(#{userLat})) * COS(RADIANS(g.pickup_lat))
                * POWER(SIN(RADIANS((g.pickup_lng - #{userLng}) / 2)), 2)
              ))::numeric, 1) AS distance_meters,
            </when>
            <otherwise>NULL AS distance_meters,</otherwise>
          </choose>
          g.created_at, p.deadline
        FROM campus_group_order g LEFT JOIN `user` u ON u.id = g.owner_id
        LEFT JOIN campus_group_plan p ON p.group_id = g.id
        WHERE
        <choose>
          <when test="mine">EXISTS (SELECT 1 FROM campus_group_active_member mine
            WHERE mine.group_id = g.id AND mine.user_id = #{userId})</when>
          <otherwise>g.status = 'OPEN' AND (p.deadline IS NULL OR p.deadline &gt; (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Shanghai'))
            AND NOT EXISTS (SELECT 1 FROM campus_group_management gm WHERE gm.group_id=g.id AND gm.recruitment_paused=TRUE)
            AND g.owner_id NOT IN (SELECT blocked_id FROM campus_user_block WHERE blocker_id = #{userId})
            AND g.owner_id NOT IN (SELECT blocker_id FROM campus_user_block WHERE blocked_id = #{userId})</otherwise>
        </choose>
        <if test="userLat != null and userLng != null and radiusMeters != null and radiusMeters > 0">
          AND g.pickup_lat IS NOT NULL AND g.pickup_lng IS NOT NULL
        </if>
        ) nearby WHERE 1=1
        <if test="userLat != null and userLng != null and radiusMeters != null and radiusMeters > 0">
          AND distance_meters &lt;= #{radiusMeters}
        </if>
        ORDER BY
        <choose>
          <when test="userLat != null and userLng != null">
            (pickup_lat IS NULL) ASC, distance_meters ASC, created_at DESC, id DESC
          </when>
          <otherwise>created_at DESC, id DESC</otherwise>
        </choose>
        LIMIT #{size} OFFSET #{offset}
        </script>
        """, databaseId = "postgresql")
    List<GroupOrderView.Summary> list(@Param("userId") Integer userId, @Param("mine") boolean mine,
                                      @Param("userLat") BigDecimal userLat, @Param("userLng") BigDecimal userLng,
                                      @Param("radiusMeters") Double radiusMeters,
                                      @Param("offset") int offset, @Param("size") int size);

    @Select("""
        SELECT m.user_id, COALESCE(NULLIF(u.nickname, ''), CONCAT('同学', m.user_id)) display_name,
          m.joined_at, u.avatar_url FROM campus_group_active_member m LEFT JOIN `user` u ON u.id = m.user_id
        WHERE m.group_id = #{id} ORDER BY m.joined_at, m.user_id
        """)
    List<GroupOrderView.Member> members(String id);

    @Select("SELECT COUNT(*) FROM campus_group_active_member WHERE group_id = #{id} AND user_id = #{userId}")
    int isMember(@Param("id") String id, @Param("userId") Integer userId);

    @Update("UPDATE campus_group_management SET management_version=management_version+1 WHERE group_id=#{id}")
    void bumpManagement(String id);

    @Select("SELECT COUNT(*) FROM campus_user_block WHERE (blocker_id = #{u1} AND blocked_id = #{u2}) OR (blocker_id = #{u2} AND blocked_id = #{u1})")
    int blockBetween(@Param("u1") Integer u1, @Param("u2") Integer u2);

    @Insert("INSERT INTO campus_group_member (group_id, user_id) VALUES (#{id}, #{userId}) ON DUPLICATE KEY UPDATE left_at=NULL")
    @Insert(value="INSERT INTO campus_group_member (group_id, user_id) VALUES (#{id}, #{userId}) ON CONFLICT (group_id,user_id) DO UPDATE SET left_at=NULL", databaseId="postgresql")
    void join(@Param("id") String id, @Param("userId") Integer userId);

    @Update("""
        UPDATE campus_group_order SET status = #{status}, meituan_url = #{meituanUrl},
          taobao_url = #{taobaoUrl}, draft_actual_amount = #{draftActualAmount},
          draft_order_tail = #{draftOrderTail}, ordered_platform = #{orderedPlatform},
          actual_amount = #{actualAmount}, order_tail = #{orderTail},
          pickup_lat = #{pickupLat}, pickup_lng = #{pickupLng}, updated_at = CURRENT_TIMESTAMP
        WHERE id = #{id}
        """)
    void update(GroupOrder order);
}

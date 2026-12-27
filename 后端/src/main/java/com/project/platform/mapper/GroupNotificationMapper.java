package com.project.platform.mapper;

import com.project.platform.entity.GroupNotification;
import org.apache.ibatis.annotations.*;
import java.util.List;

public interface GroupNotificationMapper {
    String ACCESS = " n.recipient_id=#{userId} AND EXISTS (SELECT 1 FROM campus_group_active_member m WHERE m.group_id=n.group_id AND m.user_id=#{userId}) ";
    String FROM = " FROM campus_group_notification n JOIN campus_group_order g ON g.id=n.group_id WHERE " + ACCESS;

    @Insert("""
        INSERT INTO campus_group_notification
        (recipient_id,group_id,event_type,source_key,actor_id,actor_name,bill_version)
        VALUES (#{recipientId},#{groupId},#{eventType},#{sourceKey},#{actorId},#{actorName},#{billVersion})
        ON DUPLICATE KEY UPDATE id=id
        """)
    @Insert(value = """
        INSERT INTO campus_group_notification
        (recipient_id,group_id,event_type,source_key,actor_id,actor_name,bill_version)
        VALUES (#{recipientId},#{groupId},#{eventType},#{sourceKey},#{actorId},#{actorName},#{billVersion})
        ON CONFLICT (recipient_id,source_key) DO NOTHING
        """, databaseId = "postgresql")
    void insert(GroupNotification row);

    @Select("<script>SELECT n.*,g.shop_name" + FROM
        + "<if test='beforeId != null'> AND n.id &lt; #{beforeId}</if> ORDER BY n.id DESC LIMIT #{limit}</script>")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    List<GroupNotification> list(@Param("userId") Integer userId, @Param("beforeId") Long beforeId, @Param("limit") int limit);

    @Select("SELECT COUNT(*)" + FROM + " AND n.read_at IS NULL")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    long unread(Integer userId);

    @Select("SELECT n.*,g.shop_name" + FROM + " AND n.id=#{id}")
    @Options(useCache=false, flushCache=Options.FlushCachePolicy.TRUE)
    GroupNotification owned(@Param("userId") Integer userId, @Param("id") Long id);

    @Update("UPDATE campus_group_notification SET read_at=COALESCE(read_at,CURRENT_TIMESTAMP) WHERE recipient_id=#{userId} AND id=#{id}")
    void read(@Param("userId") Integer userId, @Param("id") Long id);

    @Update("<script>UPDATE campus_group_notification n SET read_at=CURRENT_TIMESTAMP WHERE " + ACCESS + " AND n.read_at IS NULL AND n.id &lt;= #{throughId}</script>")
    void readAll(@Param("userId") Integer userId, @Param("throughId") Long throughId);
}

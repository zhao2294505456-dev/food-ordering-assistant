package com.project.platform.mapper;

import com.project.platform.entity.GroupNotification;
import com.project.platform.vo.DingdingView;
import org.apache.ibatis.annotations.*;
import java.util.List;

public interface DingdingMapper {
    @Select("<script>SELECT n.*,g.shop_name" + GroupNotificationMapper.FROM
            + "<if test='groupId != null'> AND n.group_id=#{groupId}</if> ORDER BY n.id DESC LIMIT 40</script>")
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    List<GroupNotification> notices(@Param("userId") Integer userId,@Param("groupId") String groupId);

    @Select("<script>SELECT COUNT(*)" + GroupNotificationMapper.FROM
            + " AND n.read_at IS NULL <if test='groupId != null'> AND n.group_id=#{groupId}</if></script>")
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    long unread(@Param("userId") Integer userId,@Param("groupId") String groupId);

    @Select("""
        <script>
        SELECT g.id group_id,g.shop_name,m.user_id member_id,
          COALESCE(NULLIF(u.nickname,''),CONCAT('同学',m.user_id)) member_name,m.joined_at
        FROM campus_group_order g JOIN campus_group_active_member m ON m.group_id=g.id
        LEFT JOIN `user` u ON u.id=m.user_id
        WHERE m.user_id != #{userId}
          AND EXISTS (SELECT 1 FROM campus_group_active_member mine WHERE mine.group_id=g.id AND mine.user_id=#{userId})
          <choose><when test='groupId != null'>AND g.id=#{groupId}</when>
          <otherwise>AND g.owner_id=#{userId} AND g.status IN ('OPEN','READY','ORDERED')</otherwise></choose>
        ORDER BY m.joined_at DESC,g.id,m.user_id LIMIT 30
        </script>
        """)
    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    List<DingdingView.MemberRow> members(@Param("userId") Integer userId,@Param("groupId") String groupId);
}

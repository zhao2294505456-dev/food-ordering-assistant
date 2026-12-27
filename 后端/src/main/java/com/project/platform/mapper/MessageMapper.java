package com.project.platform.mapper;

import com.project.platform.entity.Conversation;
import com.project.platform.entity.Message;
import com.project.platform.entity.UserBlock;
import com.project.platform.vo.MessageView;
import org.apache.ibatis.annotations.*;

import java.util.List;

public interface MessageMapper {

    @Select("SELECT * FROM campus_conversation WHERE user_a = #{a} AND user_b = #{b}")
    Conversation findConversation(@Param("a") Integer a, @Param("b") Integer b);

    @Select("SELECT * FROM campus_conversation WHERE id = #{id}")
    Conversation findConversationById(String id);

    @Insert("INSERT INTO campus_conversation (id, user_a, user_b) VALUES (#{id}, #{userA}, #{userB})")
    void insertConversation(Conversation conversation);

    @Update("UPDATE campus_conversation SET last_message_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP WHERE id = #{id}")
    void touchConversation(String id);

    @Update("UPDATE campus_conversation SET a_last_read_id = #{msgId} WHERE id = #{id}")
    void updateARead(@Param("id") String id, @Param("msgId") Long msgId);

    @Update("UPDATE campus_conversation SET b_last_read_id = #{msgId} WHERE id = #{id}")
    void updateBRead(@Param("id") String id, @Param("msgId") Long msgId);

    @Select("SELECT * FROM campus_conversation WHERE user_a = #{userId} OR user_b = #{userId} ORDER BY last_message_at DESC, id DESC")
    List<Conversation> listConversations(Integer userId);

    @Insert("INSERT INTO campus_message (conversation_id, sender_id, content) VALUES (#{conversationId}, #{senderId}, #{content})")
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    void insertMessage(Message message);

    @Select("SELECT * FROM campus_message WHERE id = #{id}")
    Message findMessage(Long id);

    @Select("SELECT * FROM campus_message WHERE conversation_id = #{cid} AND id < #{beforeId} ORDER BY id DESC LIMIT #{limit}")
    List<Message> messagesBefore(@Param("cid") String cid, @Param("beforeId") Long beforeId, @Param("limit") int limit);

    @Select("SELECT * FROM campus_message WHERE conversation_id = #{cid} AND id > #{afterId} ORDER BY id ASC")
    List<Message> messagesAfter(@Param("cid") String cid, @Param("afterId") Long afterId);

    @Select("SELECT COALESCE(MAX(id), 0) FROM campus_message WHERE conversation_id = #{cid}")
    Long maxMessageId(String cid);

    @Select("SELECT * FROM campus_message WHERE conversation_id = #{cid} ORDER BY id DESC LIMIT 1")
    Message lastMessage(String cid);

    @Update("UPDATE campus_message SET status = 'RECALLED', content = '' WHERE id = #{id} AND sender_id = #{senderId} AND status = 'SENT' AND created_at BETWEEN CURRENT_TIMESTAMP - INTERVAL 2 MINUTE AND CURRENT_TIMESTAMP")
    @Update(value = "UPDATE campus_message SET status = 'RECALLED', content = '' WHERE id = #{id} AND sender_id = #{senderId} AND status = 'SENT' AND created_at BETWEEN CURRENT_TIMESTAMP - INTERVAL '2 minutes' AND CURRENT_TIMESTAMP", databaseId = "postgresql")
    int recall(@Param("id") Long id, @Param("senderId") Integer senderId);

    @Select("SELECT COUNT(*) FROM campus_message WHERE conversation_id = #{cid} AND sender_id != #{userId} AND status = 'SENT' AND id > #{lastReadId}")
    int unreadCount(@Param("cid") String cid, @Param("userId") Integer userId, @Param("lastReadId") Long lastReadId);

    @Select("""
        SELECT COUNT(*) FROM campus_message m
        JOIN campus_conversation c ON c.id = m.conversation_id
        WHERE (c.user_a = #{userId} OR c.user_b = #{userId})
          AND m.sender_id != #{userId} AND m.status = 'SENT'
          AND m.id > CASE WHEN c.user_a = #{userId} THEN c.a_last_read_id ELSE c.b_last_read_id END
        """)
    int totalUnread(Integer userId);

    @Select("SELECT * FROM campus_user_block WHERE blocker_id = #{blocker} AND blocked_id = #{blocked}")
    UserBlock findBlock(@Param("blocker") Integer blocker, @Param("blocked") Integer blocked);

    @Insert("INSERT INTO campus_user_block (blocker_id, blocked_id) VALUES (#{blockerId}, #{blockedId})")
    void insertBlock(UserBlock block);

    @Delete("DELETE FROM campus_user_block WHERE blocker_id = #{blocker} AND blocked_id = #{blocked}")
    int deleteBlock(@Param("blocker") Integer blocker, @Param("blocked") Integer blocked);

    @Select("SELECT * FROM campus_user_block WHERE blocker_id = #{userId} ORDER BY created_at DESC")
    List<UserBlock> listBlocks(Integer userId);

    @Select("SELECT COUNT(*) FROM campus_group_active_member a JOIN campus_group_active_member b ON a.group_id = b.group_id WHERE a.user_id = #{u1} AND b.user_id = #{u2}")
    int commonGroupCount(@Param("u1") Integer u1, @Param("u2") Integer u2);

    @Select("""
        SELECT COUNT(*) FROM campus_group_active_member a
        JOIN campus_group_active_member b ON a.group_id = b.group_id
        JOIN campus_group_order g ON g.id = a.group_id
        WHERE a.user_id = #{u1} AND b.user_id = #{u2} AND g.status IN ('OPEN','READY','ORDERED')
        """)
    int unfinishedCommonGroupCount(@Param("u1") Integer u1, @Param("u2") Integer u2);

    @Select("""
        SELECT g.shop_name, g.demand, g.pickup_point, g.status
        FROM campus_group_active_member a
        JOIN campus_group_active_member b ON a.group_id = b.group_id
        JOIN campus_group_order g ON g.id = a.group_id
        WHERE a.user_id = #{u1} AND b.user_id = #{u2} AND g.status IN ('OPEN','READY','ORDERED')
        ORDER BY g.created_at DESC, g.id DESC
        LIMIT 1
        """)
    MessageView.GroupContext latestActiveCommonGroup(@Param("u1") Integer u1, @Param("u2") Integer u2);
}

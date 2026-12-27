package com.project.platform.service;

import com.project.platform.entity.Message;
import com.project.platform.mapper.MessageMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class MessageRecallClockTest {
    @Autowired MessageMapper mapper;
    @Autowired MessageService service;
    @Autowired JdbcTemplate db;

    private Long sendFixture() {
        Message message = new Message();
        message.setConversationId(UUID.randomUUID().toString());
        message.setSenderId(17);
        message.setContent("synthetic recall test");
        mapper.insertMessage(message);
        return message.getId();
    }

    @Test void onlySenderMayRecallOnceWithinDatabaseWindow() {
        Long fresh = sendFixture();
        assertThrows(IllegalArgumentException.class, () -> service.recall(fresh, 18));
        service.recall(fresh, 17);
        assertEquals("RECALLED", mapper.findMessage(fresh).getStatus());
        assertEquals("", mapper.findMessage(fresh).getContent());
        assertThrows(IllegalArgumentException.class, () -> service.recall(fresh, 17));

        Long expired = sendFixture();
        db.update("UPDATE campus_message SET created_at=? WHERE id=?", java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).minusSeconds(121), expired);
        assertThrows(IllegalArgumentException.class, () -> service.recall(expired, 17));
        assertEquals("SENT", mapper.findMessage(expired).getStatus());
        assertEquals("synthetic recall test", mapper.findMessage(expired).getContent());
    }
}

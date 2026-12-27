package com.project.platform.service;

import com.project.platform.dto.*;
import com.project.platform.entity.User;
import com.project.platform.mapper.UserMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named="CAMPUS_NOTIFICATION_MYSQL_TEST",matches="1")
class DingdingMysqlTest {
    @Autowired JdbcTemplate db;
    @Autowired UserMapper users;
    @Autowired GroupOrderService groups;
    @Autowired DingdingFactsService facts;
    @Autowired DingdingChatService chat;
    @Autowired GroupNotificationService notices;
    int user(String nickname) {
        var user=new User(); user.setUsername("ding_"+UUID.randomUUID().toString().replace("-","").substring(0,12));
        user.setPassword(UUID.randomUUID().toString()); user.setNickname(nickname); user.setCreateTime(LocalDateTime.now()); user.setStatus("启用"); users.insert(user); return user.getId();
    }
    @Test void usesOnlyOwnMembershipFactsAndDoesNotChangeUnreadState() {
        assertTrue(db.queryForObject("SELECT DATABASE()",String.class).startsWith("campus_pet_test_"));
        int a=user("测试发起人"),b=user("同学小林"),c=user("其他发起人"),d=user("不可见同学");
        String own=groups.create(a,new GroupOrderRequest.Create("本人测试店","私有需求不应发给模型","测试点")).order().getId();
        groups.join(own,b);
        String foreign=groups.create(c,new GroupOrderRequest.Create("他人的测试店","私有需求","另一个点")).order().getId(); groups.join(foreign,d);
        var snapshot=facts.load(a,null);
        assertTrue(snapshot.facts().stream().anyMatch(f->f.text().contains("同学小林")));
        assertFalse(snapshot.facts().stream().anyMatch(f->f.text().contains("不可见同学") || f.text().contains("私有需求")));
        long unread=notices.summary(a).unreadCount();
        var reply=chat.chat(a,new DingdingRequest.Chat("谁找我拼单？",own,List.of()));
        assertEquals("BASIC",reply.mode()); assertTrue(reply.text().contains("同学小林"));
        assertEquals(unread,notices.summary(a).unreadCount());
        assertThrows(IllegalArgumentException.class,()->chat.chat(a,new DingdingRequest.Chat("谁加入",foreign,List.of())));
    }
}

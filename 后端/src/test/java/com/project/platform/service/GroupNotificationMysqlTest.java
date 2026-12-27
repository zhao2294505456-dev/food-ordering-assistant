package com.project.platform.service;

import com.project.platform.dto.*;
import com.project.platform.entity.User;
import com.project.platform.mapper.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** 显式开启，且仅允许连接专用 campus_pet_test_ 数据库；不向真实业务库写测试数据。 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named="CAMPUS_NOTIFICATION_MYSQL_TEST",matches="1")
class GroupNotificationMysqlTest {
    @Autowired JdbcTemplate db;
    @Autowired DataSource source;
    @Autowired UserMapper users;
    @Autowired GroupOrderMapper groupRows;
    @Autowired GroupOrderService groups;
    @Autowired GroupBillService bills;
    @Autowired GroupManagementService management;
    @Autowired GroupNotificationService notices;
    @Autowired GroupNotificationMapper notificationRows;
    @Autowired PlatformTransactionManager transactions;
    record Team(int a,int b,int c,int d,String id) {}

    @BeforeEach void isolatedDatabaseOnly() {
        assertTrue(db.queryForObject("SELECT DATABASE()",String.class).startsWith("campus_pet_test_"));
    }
    int user() {
        User user=new User(); user.setUsername("pet_"+UUID.randomUUID().toString().replace("-","").substring(0,12));
        user.setPassword(UUID.randomUUID().toString()); user.setNickname("灵宠测试同学"); user.setCreateTime(LocalDateTime.now()); user.setStatus("启用");
        users.insert(user); return user.getId();
    }
    Team team() {
        int a=user(),b=user(),c=user(),d=user();
        String id=groups.create(a,new GroupOrderRequest.Create("灵宠回归测试店","仅测试，不付款","测试东门")).order().getId();
        groups.join(id,b); groups.join(id,c);
        return new Team(a,b,c,d,id);
    }
    int count(Team t,int recipient,String type) {
        return db.queryForObject("SELECT COUNT(*) FROM campus_group_notification WHERE group_id=? AND recipient_id=? AND event_type=?",Integer.class,t.id,recipient,type);
    }
    GroupBillRequest.Publish publication(Team t,int version) {
        return new GroupBillRequest.Publish(version,"meituan",new BigDecimal("30"),"PRIVATE_TEST",
                List.of(new GroupBillRequest.Item(t.a,"测试餐A",BigDecimal.TEN),new GroupBillRequest.Item(t.b,"测试餐B",BigDecimal.TEN),new GroupBillRequest.Item(t.c,"测试餐C",BigDecimal.TEN)),
                List.of(),BigDecimal.ZERO,BigDecimal.ZERO,"私有收款说明不应进入提醒");
    }
    @Test @Transactional void allBusinessEventsUseCorrectRecipientsAndNeverPretendReceipt() throws Exception {
        try(var connection=source.getConnection()) {
            var migration=new ClassPathResource("db/migrations/20261222-group-notifications.sql");
            ScriptUtils.executeSqlScript(connection,migration); ScriptUtils.executeSqlScript(connection,migration);
        }
        Team t=team();
        assertEquals(2,count(t,t.a,"MEMBER_JOINED")); assertEquals(0,count(t,t.b,"MEMBER_JOINED"));
        groups.join(t.id,t.b); assertEquals(2,count(t,t.a,"MEMBER_JOINED"));
        groups.ready(t.id,t.a); bills.publish(t.id,t.a,publication(t,0));
        assertEquals(1,count(t,t.b,"ORDER_AND_BILL_PUBLISHED")); assertEquals(1,count(t,t.c,"ORDER_AND_BILL_PUBLISHED"));
        assertEquals(0,count(t,t.b,"ORDER_PLACED"));
        bills.dispute(t.id,t.b,new GroupBillRequest.Action(1,"私有异议备注"));
        bills.dispute(t.id,t.b,new GroupBillRequest.Action(1,"私有异议备注")); assertEquals(1,count(t,t.a,"AMOUNT_DISPUTED"));
        bills.dispute(t.id,t.b,new GroupBillRequest.Action(1,"有变化的异议")); assertEquals(2,count(t,t.a,"AMOUNT_DISPUTED"));
        bills.publish(t.id,t.a,publication(t,1)); assertEquals(1,count(t,t.b,"BILL_PUBLISHED"));
        for(int actor:List.of(t.a,t.b,t.c)) bills.confirm(t.id,actor,new GroupBillRequest.Action(2,""));
        bills.transfer(t.id,t.b,new GroupBillRequest.Action(2,"私有转账凭证"));
        bills.transfer(t.id,t.b,new GroupBillRequest.Action(2,"私有转账凭证")); assertEquals(1,count(t,t.a,"TRANSFER_RECORDED"));
        bills.receipt(t.id,t.a,new GroupBillRequest.Receipt(2,t.b,"尚未收到"),false);
        assertEquals(0,count(t,t.b,"RECEIPT_CONFIRMED"));
        bills.transfer(t.id,t.b,new GroupBillRequest.Action(2,"重新登记")); assertEquals(2,count(t,t.a,"TRANSFER_RECORDED"));
        bills.receipt(t.id,t.a,new GroupBillRequest.Receipt(2,t.b,""),true);
        bills.receipt(t.id,t.a,new GroupBillRequest.Receipt(2,t.b,""),true);
        assertEquals(1,count(t,t.b,"RECEIPT_CONFIRMED")); assertEquals(0,count(t,t.c,"RECEIPT_CONFIRMED"));
        bills.transfer(t.id,t.c,new GroupBillRequest.Action(2,"")); bills.receipt(t.id,t.a,new GroupBillRequest.Receipt(2,t.c,""),true);
        assertEquals(0,count(t,t.b,"GROUP_COMPLETED"));
        bills.complete(t.id,t.a,new GroupBillRequest.Action(2,"")); bills.complete(t.id,t.a,new GroupBillRequest.Action(2,""));
        assertEquals(1,count(t,t.b,"GROUP_COMPLETED")); assertEquals(1,count(t,t.c,"GROUP_COMPLETED"));
        assertTrue(notices.list(t.d,null,20).items().isEmpty());
        var page=notices.list(t.b,null,20);
        assertFalse(page.items().stream().anyMatch(n->n.message().contains("私有")));
        assertEquals("COMPLETED",groups.detail(t.id,t.b).order().getStatus());
    }
    @Test @Transactional void explicitOrderCancellationAndSnapshotReadAllRemainIndependent() {
        Team ordered=team(); groups.ready(ordered.id,ordered.a);
        groups.ordered(ordered.id,ordered.a,new GroupOrderRequest.Ordered("meituan",new BigDecimal("30"),"TEST"));
        bills.publish(ordered.id,ordered.a,publication(ordered,0));
        assertEquals(1,count(ordered,ordered.b,"ORDER_PLACED")); assertEquals(1,count(ordered,ordered.b,"BILL_PUBLISHED"));
        Team cancelled=team();
        var body=new GroupManagementService.Action(groupRows.find(cancelled.id).getManagementVersion(),"测试取消",true,false);
        String key=UUID.randomUUID().toString();
        management.action(cancelled.id,cancelled.a,key,"cancel",body); management.action(cancelled.id,cancelled.a,key,"cancel",body);
        assertEquals(1,count(cancelled,cancelled.b,"ORDER_CANCELLED")); assertEquals(1,count(cancelled,cancelled.c,"ORDER_CANCELLED"));
        assertEquals("CANCELLED",groups.detail(cancelled.id,cancelled.b).order().getStatus());
        long through=notices.summary(ordered.a).latestId();
        // 在用户点击“全部已读”之后才到的新提醒不能被这次操作覆盖。
        notificationRows.insert(notification(ordered,ordered.a,"later-event"));
        notices.readAll(ordered.a,through);
        assertEquals(1,notices.summary(ordered.a).unreadCount());
        var latest=notices.summary(ordered.a).latest();
        assertThrows(IllegalArgumentException.class,()->notices.read(ordered.d,latest.id()));
        notices.read(ordered.a,latest.id()); notices.read(ordered.a,latest.id()); assertEquals(0,notices.summary(ordered.a).unreadCount());
        var first=notices.list(ordered.a,null,1); assertNotNull(first.nextCursor());
        assertTrue(notices.list(ordered.a,first.nextCursor(),1).items().get(0).id()<first.items().get(0).id());
        notificationRows.insert(notification(ordered,ordered.a,"later-event"));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM campus_group_notification WHERE recipient_id=? AND source_key='later-event'",Integer.class,ordered.a));
    }
    private com.project.platform.entity.GroupNotification notification(Team t,int recipient,String key) {
        var row=new com.project.platform.entity.GroupNotification(); row.setGroupId(t.id); row.setActorId(t.b); row.setRecipientId(recipient);
        row.setActorName("测试搭子"); row.setEventType("TRANSFER_RECORDED"); row.setSourceKey(key); return row;
    }
    @Test @Transactional void losingMembershipHidesExistingHistoryAndPreventsReadingIt() {
        Team t=team(); groups.ready(t.id,t.a); bills.publish(t.id,t.a,publication(t,0));
        long id=notices.summary(t.b).latestId(); assertTrue(id>0);
        db.update("DELETE FROM campus_group_member WHERE group_id=? AND user_id=?",t.id,t.b);
        assertTrue(notices.list(t.b,null,20).items().isEmpty()); assertEquals(0,notices.summary(t.b).unreadCount());
        assertThrows(IllegalArgumentException.class,()->notices.read(t.b,id));
        assertThrows(IllegalArgumentException.class,()->groups.detail(t.id,t.b));
    }
    @Test void rolledBackJoinDoesNotLeaveEitherMembershipOrNotification() {
        var groupId=new AtomicReference<String>();
        assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).execute(status->{
            Team t=team(); groupId.set(t.id);
            assertEquals(2,count(t,t.a,"MEMBER_JOINED"));
            throw new IllegalStateException("force rollback");
        }));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM campus_group_notification WHERE group_id=?",Integer.class,groupId.get()));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM campus_group_member WHERE group_id=?",Integer.class,groupId.get()));
    }
}

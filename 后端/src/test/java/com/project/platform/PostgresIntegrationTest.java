package com.project.platform;

import com.fasterxml.jackson.databind.*;
import com.project.platform.config.PasswordHashes;
import com.project.platform.dto.GroupSelectionRequest;
import com.project.platform.mapper.*;
import com.project.platform.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** 仅连接显式授权的本机独立测试库；不允许以云端业务库运行回归。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"postgres","cloudbase"})
@EnabledIfEnvironmentVariable(named="CAMPUS_POSTGRES_TEST", matches="1")
class PostgresIntegrationTest {
    @DynamicPropertySource static void isolated(DynamicPropertyRegistry props) {
        String url=System.getenv("CAMPUS_POSTGRES_TEST_URL");
        if(url==null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/campus_pg_test_[A-Za-z0-9_]+"))
            throw new IllegalStateException("必须使用127.0.0.1的 campus_pg_test_ 独立测试库");
        props.add("spring.datasource.url",()->url);
        props.add("spring.datasource.username",()->System.getenv("CAMPUS_POSTGRES_TEST_USER"));
        props.add("spring.datasource.password",()->System.getenv().getOrDefault("CAMPUS_POSTGRES_TEST_PASSWORD",""));
        props.add("CAMPUS_JWT_SECRET",()->UUID.randomUUID().toString()+UUID.randomUUID());
        props.add("CAMPUS_BOOTSTRAP_ADMIN",()->""); props.add("CAMPUS_BOOTSTRAP_PASSWORD",()->"");
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired DataSource source;
    @Autowired GroupOrderMapper orderRows;
    @Autowired GroupSelectionService selections;
    @Autowired GroupManagementService management;
    @Autowired GroupBillScreenshotService screenshots;
    @Autowired GroupCollectionService collections;
    @Autowired GroupDeliveryEtaService etas;
    @Autowired AssistantMapper assistantRows;
    @Autowired PhoneAuthMapper phoneRows;
    @Autowired GroupNotificationMapper notices;
    @Autowired com.project.platform.service.impl.AdminServiceImpl adminService;
    @Autowired PlatformTransactionManager transactions;

    record Account(int id,String name,String password,String token) {}
    record Team(Account a,Account b,Account c,String path) {}
    JsonNode call(String path,String method,Object body,String token,String code) throws Exception {
        var request=request(org.springframework.http.HttpMethod.valueOf(method),path);
        if(token!=null) request.header("token",token);
        if(body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertEquals(200,response.getStatus(),response.getContentAsString());
        JsonNode result=json.readTree(response.getContentAsByteArray());
        assertEquals(code,result.path("code").asText(),result.path("msg").asText());
        return result.path("data");
    }
    Account account() throws Exception {
        String name="pg_"+UUID.randomUUID().toString().replace("-","").substring(0,14);
        String password=UUID.randomUUID().toString();
        var data=call("/wx/register","POST",Map.of("account",name,"password",password,"nickname","PG回归账号"),null,"200");
        return new Account(data.path("id").asInt(),name,password,data.path("token").asText());
    }
    Team team() throws Exception {
        var a=account();var b=account();var c=account();
        var data=call("/member/group-orders","POST",Map.of("shopName","PG回归店","demand","独立数据库自动回归","pickupPoint","测试点","pickupLat",31.05,"pickupLng",121.20),a.token,"200");
        String path="/member/group-orders/"+data.path("order").path("id").asText();
        call(path+"/join","POST",Map.of(),b.token,"200");
        return new Team(a,b,c,path);
    }
    void publish(Team t) throws Exception {
        call(t.path+"/ready","POST",Map.of(),t.a.token,"200");
        call(t.path+"/bill","POST",Map.of("expectedVersion",0,"platform","meituan","actualAmount",44,"orderTail","TEST",
            "items",List.of(Map.of("userId",t.a.id,"name","餐A","amount",30),Map.of("userId",t.b.id,"name","餐B","amount",20)),
            "packaging",List.of(),"discountAmount",10,"deliveryFee",4,"receivingInstructions","测试，不付款"),t.a.token,"200");
    }
    long version(Team t,Account actor) {
        return ((Number)management.view(t.path.substring(t.path.lastIndexOf('/')+1),actor.id).get("version")).longValue();
    }
    JsonNode leave(Team t,Account actor,long version,String key,String expected) throws Exception {
        var response=mvc.perform(post(t.path+"/leave").header("token",actor.token).header("Idempotency-Key",key)
                .contentType("application/json").content(json.writeValueAsBytes(Map.of("expectedVersion",version)))).andReturn().getResponse();
        assertEquals(200,response.getStatus(),response.getContentAsString());
        var result=json.readTree(response.getContentAsByteArray());
        assertEquals(expected,result.path("code").asText(),result.path("msg").asText());
        return result.path("data");
    }
    @Test void memberLeavePreservesHistoryAndRevokesPrivateGroupAccess() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        selections.save(id,t.a.id,null,new GroupSelectionRequest.Item("发起人的餐品","",BigDecimal.ONE,BigDecimal.TEN,null));
        selections.save(id,t.b.id,null,new GroupSelectionRequest.Item("退出成员的餐品","",BigDecimal.ONE,BigDecimal.TEN,null));
        collections.save(id,t.a.id,png());
        long before=version(t,t.b);String key=UUID.randomUUID().toString();
        assertTrue(leave(t,t.b,before,key,"200").path("left").asBoolean());
        assertEquals(before+1,leave(t,t.b,before,key,"200").path("version").asLong());
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM campus_group_member WHERE group_id=?",Integer.class,id));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM campus_group_selection WHERE group_id=?",Integer.class,id));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM campus_group_management_event WHERE group_id=? AND action='MEMBER_LEFT'",Integer.class,id));
        assertEquals(0,orderRows.isMember(id,t.b.id));
        var visible=call(t.path,"GET",null,t.a.token,"200");
        assertEquals(1,visible.path("members").size());assertEquals(1,visible.path("items").size());
        assertEquals(t.a.id,visible.path("items").get(0).path("userId").asInt());
        call(t.path,"GET",null,t.b.token,"422");
        call(t.path+"/collection","GET",null,t.b.token,"422");
        call(t.path+"/items","POST",Map.of("name","不能偷改","quantity",1),t.b.token,"422");
        assertEquals(0,call("/member/group-orders?scope=joined","GET",null,t.b.token,"200").path("items").size());
        call(t.path+"/ready","POST",Map.of(),t.a.token,"422");
    }
    @Test void memberListAddsPublicAvatarWithoutExposingPrivateUserFields() throws Exception {
        Team t=team();
        db.update("UPDATE \"user\" SET avatar_url=? WHERE id=?","/api/files/download/member-avatar-test",t.b.id);
        var members=call(t.path,"GET",null,t.a.token,"200").path("members");
        assertEquals(2,members.size());
        for(var person:members) {
            Set<String> fields=new HashSet<>();person.fieldNames().forEachRemaining(fields::add);
            assertEquals(Set.of("userId","displayName","joinedAt","avatarUrl"),fields);
            if(person.path("userId").asInt()==t.b.id) assertEquals("/api/files/download/member-avatar-test",person.path("avatarUrl").asText());
        }
        call(t.path,"GET",null,t.c.token,"422");
    }
    @Test void rejoiningDoesNotRestoreWithdrawnMealsOrReplayAnOldLeave() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        var old=selections.save(id,t.b.id,null,new GroupSelectionRequest.Item("旧餐品","",BigDecimal.ONE,BigDecimal.TEN,null)).items().get(0);
        long before=version(t,t.b);String key=UUID.randomUUID().toString();
        leave(t,t.b,before,key,"200");
        var rejoined=call(t.path+"/join","POST",Map.of(),t.b.token,"200");
        assertEquals(2,rejoined.path("members").size());assertEquals(0,rejoined.path("items").size());
        leave(t,t.b,before,key,"200");assertEquals(1,orderRows.isMember(id,t.b.id));
        call(t.path+"/items/"+old.getId(),"PUT",Map.of("name","旧草稿","quantity",1,"version",old.getVersion()),t.b.token,"422");
        selections.save(id,t.b.id,null,new GroupSelectionRequest.Item("重新选餐","",BigDecimal.ONE,BigDecimal.TEN,null));
        assertEquals(1,call(t.path,"GET",null,t.a.token,"200").path("items").size());
    }
    @Test void ownerOutsiderAndStaleClientsCannotLeave() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);long v=version(t,t.b);
        leave(t,t.a,v,UUID.randomUUID().toString(),"422");
        leave(t,t.c,v,UUID.randomUUID().toString(),"422");
        leave(t,t.b,v-1,UUID.randomUUID().toString(),"422");
        call(t.path+"/leave","POST",Map.of("expectedVersion",v,"userId",t.a.id),t.b.token,"422");
        assertEquals(2,orderRows.members(id).size());
        call(t.path+"/ready","POST",Map.of(),t.a.token,"200");
        leave(t,t.b,version(t,t.b),UUID.randomUUID().toString(),"422");
    }
    @Test void orderedAndCancelledGroupsRejectLeave() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);publish(t);
        leave(t,t.b,version(t,t.b),UUID.randomUUID().toString(),"422");
        Team cancelled=team();
        management.action(cancelled.path.substring(cancelled.path.lastIndexOf('/')+1),cancelled.a.id,UUID.randomUUID().toString(),"cancel",
                new com.project.platform.service.GroupManagementService.Action(version(cancelled,cancelled.a),"测试取消",true,false));
        leave(cancelled,cancelled.b,version(cancelled,cancelled.b),UUID.randomUUID().toString(),"422");
        assertEquals(2,orderRows.members(id).size());
    }
    @Test void simultaneousLeaveAndReadyNeverLockAOneMemberGroup() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);long v=version(t,t.b);
        var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            var left=pool.submit(()->{start.await();try{management.leave(id,t.b.id,UUID.randomUUID().toString(),v);return true;}catch(IllegalArgumentException|org.springframework.dao.PessimisticLockingFailureException e){return false;}});
            var locked=pool.submit(()->{start.await();try{call(t.path+"/ready","POST",Map.of(),t.a.token,"200");return true;}catch(AssertionError e){return false;}});
            start.countDown();boolean l=left.get(25,TimeUnit.SECONDS),r=locked.get(25,TimeUnit.SECONDS);
            assertNotEquals(l,r);
            var current=call(t.path,"GET",null,t.a.token,"200");
            assertEquals(l?"OPEN":"READY",current.path("order").path("status").asText());
            assertEquals(l?1:2,current.path("members").size());
        } finally {pool.shutdownNow();}
    }
    @Test void registrationHashesPasswordsAndKeepsRoleBoundaries() throws Exception {
        var a=account();
        String stored=db.queryForObject("SELECT password FROM \"user\" WHERE id=?",String.class,a.id);
        assertTrue(PasswordHashes.encoded(stored)); assertTrue(PasswordHashes.matches(a.password,stored));
        assertFalse(PasswordHashes.matches(a.password+"x",stored));
        call("/wx/login","POST",Map.of("account",a.name.toUpperCase(Locale.ROOT),"password",a.password),null,"200");
        call("/wx/register","POST",Map.of("account",a.name.toUpperCase(Locale.ROOT),"password",a.password),null,"422");
        call("/register","POST",Map.of("username","publicadmin","password",a.password),null,"422");
        assertNotEquals("200",json.readTree(mvc.perform(get("/admin/list").header("token",a.token)).andReturn().getResponse().getContentAsByteArray()).path("code").asText());
        assertFalse(call("/user/info","GET",null,a.token,"200").has("password"));
    }
    @Test void completeFlowPreservesMoneyVersionAndFinalOwnerAction() throws Exception {
        Team t=team();
        call(t.path,"GET",null,t.c.token,"422");
        publish(t);
        var shares=call(t.path+"/bill","GET",null,t.a.token,"200").path("shares");
        BigDecimal total=BigDecimal.ZERO;
        for(var share:shares) total=total.add(share.path("payableAmount").decimalValue());
        assertEquals(0,total.compareTo(new BigDecimal("44")));
        call(t.path+"/bill/confirm","POST",Map.of("version",99),t.b.token,"422");
        for(var a:List.of(t.a,t.b)) call(t.path+"/bill/confirm","POST",Map.of("version",1),a.token,"200");
        call(t.path+"/bill/complete","POST",Map.of("version",1),t.a.token,"422");
        call(t.path+"/bill/transfer","POST",Map.of("version",1,"note","测试登记"),t.b.token,"200");
        call(t.path+"/bill/receipt","POST",Map.of("version",1,"userId",t.b.id,"note","测试核对"),t.a.token,"200");
        assertEquals("ORDERED",call(t.path,"GET",null,t.b.token,"200").path("order").path("status").asText());
        call(t.path+"/bill/complete","POST",Map.of("version",1),t.b.token,"422");
        call(t.path+"/bill/complete","POST",Map.of("version",1),t.a.token,"200");
        assertEquals("COMPLETED",call(t.path,"GET",null,t.b.token,"200").path("order").path("status").asText());
    }
    @Test void legacyPasswordsUpgradeAndHashLikeRawPasswordsRemainUsable() throws Exception {
        var a=account();
        db.update("UPDATE \"user\" SET password=? WHERE id=?",a.password,a.id);
        call("/wx/login","POST",Map.of("account",a.name,"password",a.password),null,"200");
        assertTrue(PasswordHashes.encoded(db.queryForObject("SELECT password FROM \"user\" WHERE id=?",String.class,a.id)));
        String raw="{pbkdf2}this-is-a-normal-user-password";
        String hash=PasswordHashes.encode(raw);
        assertTrue(PasswordHashes.matches(raw,hash));assertNotEquals(raw,hash);
    }
    @Test void baselineRefusesNonemptyUnmarkedBusinessDatabase() throws Exception {
        String database="campus_pg_test_guard_"+UUID.randomUUID().toString().replace("-","").substring(0,12);
        String base=System.getenv("CAMPUS_POSTGRES_TEST_URL");
        String url=base.substring(0,base.lastIndexOf('/')+1)+database;
        String username=System.getenv("CAMPUS_POSTGRES_TEST_USER"), password=System.getenv().getOrDefault("CAMPUS_POSTGRES_TEST_PASSWORD","");
        try(var connection=source.getConnection();var statement=connection.createStatement()) { statement.execute("CREATE DATABASE "+database); }
        try(var connection=java.sql.DriverManager.getConnection(url,username,password);var statement=connection.createStatement()) {
            statement.execute("CREATE TABLE \"user\"(id INT PRIMARY KEY); INSERT INTO \"user\" VALUES(7)");
            var error=assertThrows(java.sql.SQLException.class,()->statement.execute(new ClassPathResource("db/postgresql/001-schema.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8)));
            assertEquals("P0001",error.getSQLState());statement.execute("ROLLBACK");
            try(var row=statement.executeQuery("SELECT id FROM \"user\"")) {assertTrue(row.next());assertEquals(7,row.getInt(1));}
        }
    }
    @Test void cloudClientDatabaseRolesCannotReadPrivateBusinessTables() throws Exception {
        db.execute("DO $role$ BEGIN IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname='anon') THEN CREATE ROLE anon NOLOGIN; END IF; END $role$");
        try(var connection=source.getConnection();var statement=connection.createStatement()) {
            statement.execute(new ClassPathResource("db/postgresql/001-schema.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
            connection.setAutoCommit(false);
            try {
                statement.execute("SET LOCAL ROLE anon");
                assertThrows(java.sql.SQLException.class,()->statement.executeQuery("SELECT * FROM campus_group_collection"));
            } finally { connection.rollback();connection.setAutoCommit(true); }
        }
    }
    @Test void nearbyPaginationAndManagementKeepResponseFieldNames() throws Exception {
        Team t=team();
        var list=call("/member/group-orders?scope=pool&lat=31.05&lng=121.20&radius=500&page=1&size=20","GET",null,t.b.token,"200");
        assertTrue(list.isArray());
        assertTrue(list.toString().contains(t.path.substring(t.path.lastIndexOf('/')+1)));
        var page=management.list("created",t.a.id,1,null);
        var row=(Map<?,?>)((List<?>)page.get("items")).get(0);
        assertEquals(t.a.id,((Number)row.get("ownerId")).intValue());
        assertEquals("PG回归店",row.get("shopName")); assertTrue(row.containsKey("createdAt"));
    }
    @Test void concurrentSelectionEditsAcceptOnlyOneVersion() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        selections.save(id,t.a.id,null,new GroupSelectionRequest.Item("原餐","",BigDecimal.ONE,BigDecimal.TEN,null));
        String item=db.queryForObject("SELECT id FROM campus_group_selection WHERE group_id=?",String.class,id);
        var start=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> edit=()-> { start.await();try {selections.save(id,t.a.id,item,new GroupSelectionRequest.Item("并发更新","",BigDecimal.ONE,BigDecimal.TEN,1));return true;}catch(IllegalArgumentException stale){return false;} };
            var first=pool.submit(edit);var second=pool.submit(edit);start.countDown();
            assertNotEquals(first.get(20,TimeUnit.SECONDS),second.get(20,TimeUnit.SECONDS));
            assertEquals(2,db.queryForObject("SELECT version FROM campus_group_selection WHERE id=?",Integer.class,item));
        } finally {pool.shutdownNow();}
    }
    @Test void nativeUpsertsDoNotDuplicateEventsAndPrivateReportsStayPrivate() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        call(t.path+"/join","POST",Map.of(),t.b.token,"200");
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM campus_group_notification WHERE group_id=? AND event_type='MEMBER_JOINED'",Integer.class,id));
        call(t.path+"/join","POST",Map.of(),t.c.token,"200");
        call(t.path+"/ready","POST",Map.of(),t.a.token,"200");
        call(t.path+"/bill","POST",Map.of("expectedVersion",0,"platform","meituan","actualAmount",30,"orderTail","TEST",
            "items",List.of(Map.of("userId",t.a.id,"name","餐A","amount",10),Map.of("userId",t.b.id,"name","餐B","amount",10),Map.of("userId",t.c.id,"name","餐C","amount",10)),
            "packaging",List.of(),"discountAmount",0,"deliveryFee",0,"receivingInstructions","回归"),t.a.token,"200");
        call(t.path+"/reports","POST",Map.of("billVersion",1,"targetId",t.b.id,"reason","仅回归测试举报"),t.a.token,"200");
        assertEquals(1,call(t.path+"/reports","GET",null,t.b.token,"200").size());
        assertEquals(0,call(t.path+"/reports","GET",null,t.c.token,"200").size());
    }
    @Test void databaseAvatarSurvivesControllerReadsAndRejectsAnonymousUploads() throws Exception {
        Account a=account();
        var image=new java.awt.image.BufferedImage(120,120,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        var file=new MockMultipartFile("file","avatar.png","image/png",bytes.toByteArray());
        var denied=json.readTree(mvc.perform(multipart("/files/upload").file(file)).andReturn().getResponse().getContentAsByteArray());
        assertEquals("401",denied.path("code").asText());
        var result=json.readTree(mvc.perform(multipart("/files/upload").file(file).header("token",a.token)).andReturn().getResponse().getContentAsByteArray());
        assertEquals("200",result.path("code").asText());
        String path=result.path("data").asText().replaceFirst("^/api","");
        assertEquals(200,mvc.perform(get(path)).andReturn().getResponse().getStatus());
        assertTrue(db.queryForObject("SELECT COUNT(*) FROM campus_uploaded_file WHERE owner_id=?",Integer.class,a.id)>0);
    }
    @Test void schemaCanRunAgainWithoutReplacingExistingUsersOrOrders() throws Exception {
        Team t=team();long users=db.queryForObject("SELECT COUNT(*) FROM \"user\"",Long.class);
        long orders=db.queryForObject("SELECT COUNT(*) FROM campus_group_order",Long.class);
        try(var connection=source.getConnection();var statement=connection.createStatement()) {
            statement.execute(new ClassPathResource("db/postgresql/001-schema.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        }
        assertEquals(users,db.queryForObject("SELECT COUNT(*) FROM \"user\"",Long.class));
        assertEquals(orders,db.queryForObject("SELECT COUNT(*) FROM campus_group_order",Long.class));
        assertEquals("OPEN",call(t.path,"GET",null,t.a.token,"200").path("order").path("status").asText());
    }
    MockMultipartFile png() throws Exception {
        var image=new java.awt.image.BufferedImage(120,120,java.awt.image.BufferedImage.TYPE_INT_RGB);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",bytes);
        return new MockMultipartFile("file","test.png","image/png",bytes.toByteArray());
    }
    @Test void privateImagesAndDeliveryUpdatesKeepMembershipAndVersionChecks() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        collections.save(id,t.a.id,png());collections.save(id,t.a.id,png());
        assertFalse(collections.get(id,t.b.id).imageDataUrl().isEmpty());
        assertThrows(IllegalArgumentException.class,()->collections.get(id,t.c.id));
        assertThrows(IllegalArgumentException.class,()->collections.save(id,t.b.id,png()));
        publish(t);
        screenshots.save(id,t.a.id,png());screenshots.save(id,t.a.id,png());
        assertThrows(IllegalArgumentException.class,()->screenshots.get(id,t.c.id));
        call(t.path+"/delivery-link","PUT",Map.of("shareUrl","https://i.meituan.com/"),t.a.token,"200");
        call(t.path+"/delivery-link","PUT",Map.of("shareUrl","https://i.meituan.com/"),t.a.token,"200");
        call(t.path+"/delivery-link","GET",null,t.c.token,"422");
        var now=java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai"));
        etas.save(id,t.a.id,new GroupDeliveryEtaService.Save(0L,now.plusMinutes(10),now.plusMinutes(20),null));
        etas.save(id,t.a.id,new GroupDeliveryEtaService.Save(1L,now.plusMinutes(15),now.plusMinutes(25),null));
        assertEquals(2,etas.get(id,t.b.id).version());
        assertThrows(IllegalArgumentException.class,()->etas.save(id,t.a.id,new GroupDeliveryEtaService.Save(1L,now.plusMinutes(15),now.plusMinutes(25),null)));
        assertEquals("ORDERED",orderRows.find(id).getStatus());
    }
    @Test void privateMessagesCanBeRecalledAndDoNotLeakToOtherMembers() throws Exception {
        Team t=team();
        var conversation=call("/member/messages/conversations","POST",Map.of("peerId",t.b.id),t.a.token,"200");
        String path="/member/messages/conversations/"+conversation.path("conversationId").asText()+"/messages";
        var message=call(path,"POST",Map.of("content","PG私信回归"),t.a.token,"200");
        assertTrue(message.path("id").asLong()>0);
        call(path,"GET",null,t.c.token,"422");
        call("/member/messages/messages/"+message.path("id").asLong()+"/recall","POST",Map.of(),t.b.token,"422");
        call("/member/messages/messages/"+message.path("id").asLong()+"/recall","POST",Map.of(),t.a.token,"200");
        assertEquals("RECALLED",call(path,"GET",null,t.b.token,"200").get(0).path("status").asText());
    }
    @Test void publicationChangesInvalidateOldConfirmationAndKeepIdempotency() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        long version=((Number)management.view(id,t.a.id).get("version")).longValue();
        String key=UUID.randomUUID().toString();
        var change=new GroupManagementService.Publication(version,"更新门店","更新需求","测试点","","",java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).plusHours(2));
        var result=management.publication(id,t.a.id,key,change);
        assertEquals(1,((Number)result.get("pendingConfirmations")).intValue());
        assertEquals(json.readTree(json.writeValueAsString(result)),json.readTree(json.writeValueAsString(management.publication(id,t.a.id,key,change))));
        long revision=((Number)result.get("revision")).longValue();
        assertThrows(IllegalArgumentException.class,()->management.confirm(id,t.b.id,UUID.randomUUID().toString(),new GroupManagementService.Confirmation(revision-1)));
        var confirmed=management.confirm(id,t.b.id,UUID.randomUUID().toString(),new GroupManagementService.Confirmation(revision));
        assertEquals(0,((Number)confirmed.get("pendingConfirmations")).intValue());
    }
    @Test void assistantAndPhoneCountersUseNativeAtomicUpsertsAndReadAllStaysPrivate() throws Exception {
        Team t=team();String id=t.path.substring(t.path.lastIndexOf('/')+1);
        assistantRows.saveOffer(id,100,true);assistantRows.saveOffer(id,200,true);
        assertEquals(2,assistantRows.offer(id).version());
        assertFalse(assistantRows.candidates(t.c.id,"PG回归店","测试点",50).isEmpty());
        String bucket="pg-test-"+UUID.randomUUID();var until=java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).plusMinutes(5);
        phoneRows.hit(bucket,until);phoneRows.hit(bucket,until);assertEquals(2,phoneRows.hits(bucket));
        new TransactionTemplate(transactions).executeWithoutResult(status->{phoneRows.guard("19900000000");phoneRows.guard("19900000000");phoneRows.lock("19900000000");});
        long unread=notices.unread(t.a.id);assertTrue(unread>0);
        notices.readAll(t.b.id,Long.MAX_VALUE);assertEquals(unread,notices.unread(t.a.id));
        notices.readAll(t.a.id,Long.MAX_VALUE);assertEquals(0,notices.unread(t.a.id));
    }
    @Test void adminLoginAndReportReviewKeepHashedPasswordAndAdminRole() throws Exception {
        Team t=team();publish(t);
        var report=call(t.path+"/reports","POST",Map.of("billVersion",1,"targetId",t.b.id,"reason","仅回归处理"),t.a.token,"200");
        var admin=new com.project.platform.entity.Admin();admin.setUsername("pgadm_"+UUID.randomUUID().toString().substring(0,8));
        String password=UUID.randomUUID().toString();admin.setPassword(password);adminService.insert(admin);
        assertTrue(PasswordHashes.matches(password,db.queryForObject("SELECT password FROM admin WHERE id=?",String.class,admin.getId())));
        var login=call("/login","POST",Map.of("username",admin.getUsername(),"password",password),null,"200");
        assertFalse(login.path("admin").has("password"));
        call("/platform/group-reports","GET",null,login.path("token").asText(),"200");
        String reportId=report.path("report").path("id").asText();
        assertFalse(reportId.isEmpty());
        var accepted=call("/platform/group-reports/"+reportId+"/review","POST",Map.of("version",1,"status","PROCESSING","note","回归受理"),login.path("token").asText(),"200");
        var resolved=call("/platform/group-reports/"+reportId+"/review","POST",Map.of("version",accepted.path("report").path("version").asInt(),"status","RESOLVED","note","回归处理，不代表收款"),login.path("token").asText(),"200");
        assertEquals("RESOLVED",resolved.path("report").path("status").asText());
        assertEquals("ORDERED",call(t.path,"GET",null,t.a.token,"200").path("order").path("status").asText());
    }
}

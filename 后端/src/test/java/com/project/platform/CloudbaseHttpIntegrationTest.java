package com.project.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.infrastructure.cloudbase.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.*;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 继承现有真实业务回归，通过 HTTP 客户端序列化边界调用真实 PostgreSQL RPC。 */
@ActiveProfiles(value={"postgres","cloudbase","cloudbase-http"},inheritProfiles=false)
@Import(CloudbaseHttpIntegrationTest.TransportConfiguration.class)
@EnabledIfEnvironmentVariable(named="CAMPUS_HTTP_RPC_TEST",matches="1")
class CloudbaseHttpIntegrationTest extends PostgresIntegrationTest {
    static DataSource nativeSource() {
        String url=System.getenv("CAMPUS_POSTGRES_TEST_URL");
        if(url==null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/campus_pg_test_[A-Za-z0-9_]+"))throw new IllegalStateException("必须使用本机独立测试库");
        return new DriverManagerDataSource(url,System.getenv("CAMPUS_POSTGRES_TEST_USER"),System.getenv().getOrDefault("CAMPUS_POSTGRES_TEST_PASSWORD",""));
    }
    @DynamicPropertySource static void httpMode(DynamicPropertyRegistry props) throws Exception {
        try(var connection=nativeSource().getConnection();var sql=connection.createStatement()) {
            for(String file:List.of("001-schema.sql","002-cloudbase-http.sql","003-cloudbase-group-atomic.sql","004-cloudbase-management-atomic.sql","005-cloudbase-social-atomic.sql","006-cloudbase-runtime.sql","008-member-leave.sql","009-cloudbase-member-leave.sql"))
                sql.execute(new ClassPathResource("db/postgresql/"+file).getContentAsString(StandardCharsets.UTF_8));
        }
        props.add("CLOUDBASE_ENV_ID",()->"local-http-test");props.add("CLOUDBASE_APIKEY",()->"local-only-runtime-key");
        props.add("campus.sms.provider",()->"disabled");
    }
    @TestConfiguration static class TransportConfiguration {
        @Bean @Primary CloudbasePostgresHttpClient localHttpClient(ObjectMapper mapper) {
            return new CloudbasePostgresHttpClient("local-http-test","local-only-runtime-key",mapper,
                new LocalPostgresHttpTransport(mapper,System.getenv("CAMPUS_POSTGRES_TEST_URL"),System.getenv("CAMPUS_POSTGRES_TEST_USER"),System.getenv().getOrDefault("CAMPUS_POSTGRES_TEST_PASSWORD","")));
        }
    }

    @Override @Test void baselineRefusesNonemptyUnmarkedBusinessDatabase() throws Exception {
        var original=source;source=nativeSource();try{super.baselineRefusesNonemptyUnmarkedBusinessDatabase();}finally{source=original;}
    }
    @Override @Test void schemaCanRunAgainWithoutReplacingExistingUsersOrOrders() throws Exception {
        var original=source;source=nativeSource();try{super.schemaCanRunAgainWithoutReplacingExistingUsersOrOrders();}finally{source=original;}
    }
    @Override @Test void cloudClientDatabaseRolesCannotReadPrivateBusinessTables() throws Exception {
        var originalSource=source;var originalDb=db;source=nativeSource();db=new JdbcTemplate(source);
        try {
            super.cloudClientDatabaseRolesCannotReadPrivateBusinessTables();
            try(var c=source.getConnection();var s=c.createStatement()) {
                c.setAutoCommit(false);s.execute("SET LOCAL ROLE anon");
                var error=assertThrows(SQLException.class,()->s.executeQuery("SELECT public.campus_atomic('GroupOrderService.create','[]'::jsonb,'{}'::jsonb)"));
                assertEquals("42501",error.getSQLState());c.rollback();
            }
        }finally{source=originalSource;db=originalDb;}
    }
    @Override @Test void assistantAndPhoneCountersUseNativeAtomicUpsertsAndReadAllStaysPrivate() throws Exception {
        Team t=team();String id=t.path().substring(t.path().lastIndexOf('/')+1);
        assistantRows.saveOffer(id,100,true);assistantRows.saveOffer(id,200,true);assertEquals(2,assistantRows.offer(id).version());
        assertFalse(assistantRows.candidates(t.c().id(),"PG回归店","测试点",50).isEmpty());
        String bucket="http-test-"+UUID.randomUUID();var until=java.time.LocalDateTime.now().plusMinutes(5);
        phoneRows.hit(bucket,until);phoneRows.hit(bucket,until);assertEquals(2,phoneRows.hits(bucket));
        try(var connection=source.getConnection()) {assertThrows(SQLFeatureNotSupportedException.class,()->connection.setAutoCommit(false));}
        long unread=notices.unread(t.a().id());assertTrue(unread>0);
        notices.readAll(t.b().id(),Long.MAX_VALUE);assertEquals(unread,notices.unread(t.a().id()));
        notices.readAll(t.a().id(),Long.MAX_VALUE);assertEquals(0,notices.unread(t.a().id()));
    }

    @org.springframework.beans.factory.annotation.Autowired CloudbaseAtomicOperations atomic;
    @org.springframework.beans.factory.annotation.Autowired com.project.platform.service.DingdingFactsService facts;

    @Test void aFailureAfterFirstShareInsertRollsBackTheEntireRemoteTransaction() throws Exception {
        Team t=team();String id=t.path().substring(t.path().lastIndexOf('/')+1);
        call(t.path()+"/ready","POST",Map.of(),t.a().token(),"200");
        long before=((Number)management.view(id,t.a().id()).get("version")).longValue();
        Map<String,Object> body=Map.of("expectedVersion",0,"platform","meituan","actualAmount",44,"discountAmount",10,"deliveryFee",4,"receivingInstructions","仅回归","orderTail","TEST");
        var first=new LinkedHashMap<String,Object>();first.put("userId",t.a().id());first.put("displayName","测试A");first.put("itemsText","餐A");
        first.put("foodAmount",30);first.put("packagingAmount",0);first.put("discountShare",6);first.put("deliveryShare",2);first.put("payableAmount",26);
        var second=new LinkedHashMap<String,Object>(first);second.put("userId",t.b().id());second.put("payableAmount",18);second.put("itemsText",null);
        assertThrows(CloudbasePostgresHttpClient.DatabaseAccessException.class,()->atomic.call("GroupBillService.publish",List.of(id,t.a().id(),body),Map.of("shares",List.of(first,second))));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM campus_group_bill WHERE group_id=?",Integer.class,id));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM campus_group_bill_share s JOIN campus_group_bill b ON b.id=s.bill_id WHERE b.group_id=?",Integer.class,id));
        assertEquals("READY",orderRows.find(id).getStatus());
        assertEquals(before,((Number)management.view(id,t.a().id()).get("version")).longValue());
    }

    @Test void managementPauseAndCancelPreservePermissionsAndIdempotentReplay() throws Exception {
        Team t=team();String id=t.path().substring(t.path().lastIndexOf('/')+1);
        long version=((Number)management.view(id,t.a().id()).get("version")).longValue();
        var paused=management.action(id,t.a().id(),UUID.randomUUID().toString(),"pause",new com.project.platform.service.GroupManagementService.Action(version,null,null,null));
        call(t.path()+"/join","POST",Map.of(),t.c().token(),"422");
        var resumed=management.action(id,t.a().id(),UUID.randomUUID().toString(),"resume",new com.project.platform.service.GroupManagementService.Action(((Number)paused.get("version")).longValue(),null,null,null));
        String key=UUID.randomUUID().toString();
        var cancel=new com.project.platform.service.GroupManagementService.Action(((Number)resumed.get("version")).longValue(),"独立测试取消",true,false);
        var result=management.action(id,t.a().id(),key,"cancel",cancel);
        assertEquals(result,management.action(id,t.a().id(),key,"cancel",cancel));
        assertEquals("CANCELLED",orderRows.find(id).getStatus());
        call(t.path()+"/join","POST",Map.of(),t.c().token(),"422");
        assertThrows(IllegalArgumentException.class,()->management.action(id,t.b().id(),UUID.randomUUID().toString(),"restore",cancel));
    }

    @Test void noticeAndDingdingSnapshotsStayRecipientAndMemberPrivate() throws Exception {
        Team t=team();String id=t.path().substring(t.path().lastIndexOf('/')+1);
        var summary=call("/member/group-notifications/summary","GET",null,t.a().token(),"200");
        long latest=summary.path("latestId").asLong();assertTrue(latest>0);
        assertTrue(call("/member/group-notifications","GET",null,t.a().token(),"200").path("items").size()>0);
        call("/member/group-notifications/"+latest+"/read","POST",Map.of(),t.c().token(),"422");
        var snapshot=facts.load(t.a().id(),id);assertFalse(snapshot.facts().isEmpty());assertTrue(snapshot.scoped());
        assertThrows(IllegalArgumentException.class,()->facts.load(t.c().id(),id));
        call("/member/group-notifications/read-all","POST",Map.of("throughId",latest),t.a().token(),"200");
        assertEquals(0,call("/member/group-notifications/summary","GET",null,t.a().token(),"200").path("unreadCount").asLong());
    }

    @Test void identityMaterialReviewIsPrivateAtomicAndRemovesSensitiveMaterial() throws Exception {
        var owner=account();var outsider=account();
        call("/member/identity-demo","POST",Map.of("number",syntheticNumber(),"front",syntheticImage(0),"back",syntheticImage(1)),owner.token(),"200");
        String ticket=db.queryForObject("SELECT ticket FROM identity_demo WHERE owner=?",String.class,owner.id());
        assertEquals("NONE",call("/member/identity-demo","GET",null,outsider.token(),"200").path("status").asText());
        call("/platform/identity-demo/"+ticket+"/material","GET",null,outsider.token(),"500");
        var admin=new com.project.platform.entity.Admin();admin.setUsername("httpadm_"+UUID.randomUUID().toString().substring(0,8));String password=UUID.randomUUID().toString();admin.setPassword(password);adminService.insert(admin);
        String token=call("/login","POST",Map.of("username",admin.getUsername(),"password",password),null,"200").path("token").asText();
        assertTrue(call("/platform/identity-demo/"+ticket+"/material","GET",null,token,"200").has("front"));
        call("/platform/identity-demo","POST",Map.of("ticket",ticket,"status","APPROVED","numberMatched",false,"frontBackChecked",false),token,"422");
        assertEquals(1,db.queryForObject("SELECT count(*) FROM identity_material WHERE ticket=?",Integer.class,ticket));
        call("/platform/identity-demo","POST",Map.of("ticket",ticket,"status","APPROVED","numberMatched",true,"frontBackChecked",true),token,"200");
        assertEquals(0,db.queryForObject("SELECT count(*) FROM identity_material WHERE ticket=?",Integer.class,ticket));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM identity_review_number WHERE ticket=?",Integer.class,ticket));
        var own=call("/member/identity-demo","GET",null,owner.token(),"200");assertEquals("APPROVED",own.path("status").asText());assertEquals(2,own.path("history").size());
    }

    private String syntheticNumber() {
        // 未分配地区码，仅用于本地格式/校验位回归，不使用真实证件号码。
        String prefix="99999920000101001";int[] weights={7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2};int sum=0;
        for(int i=0;i<17;i++)sum+=(prefix.charAt(i)-'0')*weights[i];
        return prefix+"10X98765432".charAt(sum%11);
    }
    private String syntheticImage(int seed) throws Exception {
        var image=new java.awt.image.BufferedImage(600,350,java.awt.image.BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<350;y++)for(int x=0;x<600;x++)image.setRGB(x,y,((x/20+y/20+seed)%2==0)?0xffffff:0x305080);
        var out=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",out);
        return "data:image/png;base64,"+Base64.getEncoder().encodeToString(out.toByteArray());
    }
}

package com.project.platform;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.config.SmsAuthProperties;
import com.project.platform.infrastructure.cloudbase.*;
import com.project.platform.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 真实HTTP序列化及独立PG事务，短信网关只用内存替身，绝不向真实号码发送。 */
@ActiveProfiles(value={"postgres","cloudbase","cloudbase-http"},inheritProfiles=false)
@Import({CloudbaseHttpIntegrationTest.TransportConfiguration.class,CloudbasePhoneIntegrationTest.GatewayConfiguration.class})
@EnabledIfEnvironmentVariable(named="CAMPUS_HTTP_RPC_TEST",matches="1")
class CloudbasePhoneIntegrationTest extends PostgresIntegrationTest {
 @Autowired PhoneAuthService phoneService;
 @Autowired FakeGateway gateway;
 @Autowired CloudbasePostgresHttpClient client;
 static final AtomicInteger numbers=new AtomicInteger((int)(System.nanoTime()%10000000));
 static String phone(){return "199"+String.format("%08d",Math.floorMod(numbers.incrementAndGet(),100000000));}
 @DynamicPropertySource static void sms(DynamicPropertyRegistry props)throws Exception{
  try(var c=CloudbaseHttpIntegrationTest.nativeSource().getConnection();var s=c.createStatement()){
   for(String file:List.of("001-schema.sql","002-cloudbase-http.sql","003-cloudbase-group-atomic.sql","004-cloudbase-management-atomic.sql","005-cloudbase-social-atomic.sql","006-cloudbase-runtime.sql","008-member-leave.sql","009-cloudbase-member-leave.sql","007-cloudbase-phone.sql"))s.execute(new ClassPathResource("db/postgresql/"+file).getContentAsString(StandardCharsets.UTF_8));
  }
  props.add("CLOUDBASE_ENV_ID",()->"local-http-test");props.add("CLOUDBASE_APIKEY",()->"local-only-runtime-key");
  props.add("campus.sms.provider",()->"aliyun");props.add("campus.sms.enabled",()->true);
  props.add("campus.sms.access-key-id",()->"test-key");props.add("campus.sms.access-key-secret",()->"test-secret");props.add("campus.sms.sign-name",()->"test-sign");
  props.add("campus.sms.daily-limit",()->100000);
 }
 @TestConfiguration static class GatewayConfiguration{@Bean @Primary FakeGateway fakeGateway(){return new FakeGateway();}}
 static class FakeGateway implements SmsGateway{
  AtomicInteger sends=new AtomicInteger(),verifies=new AtomicInteger();volatile boolean failSend,failVerify;volatile CountDownLatch entered,release;
  void reset(){sends.set(0);verifies.set(0);failSend=false;failVerify=false;entered=null;release=null;}
  public void send(String p,String purpose,String id){sends.incrementAndGet();if(failSend)throw new IllegalArgumentException("测试短信发送失败");}
  public boolean verify(String p,String purpose,String id,String code){verifies.incrementAndGet();
   if(entered!=null){entered.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("test gateway timeout");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}}
   if(failVerify)throw new IllegalArgumentException("测试核验服务失败");return "123456".equals(code);
  }
 }
 @BeforeEach void resetGateway(){gateway.reset();}
 PhoneAuthService.Sent send(String p,Integer actor){return phoneService.send(p,actor,true,"case-"+UUID.randomUUID());}

 @Override @Test void baselineRefusesNonemptyUnmarkedBusinessDatabase()throws Exception{var old=source;source=CloudbaseHttpIntegrationTest.nativeSource();try{super.baselineRefusesNonemptyUnmarkedBusinessDatabase();}finally{source=old;}}
 @Override @Test void schemaCanRunAgainWithoutReplacingExistingUsersOrOrders()throws Exception{var old=source;source=CloudbaseHttpIntegrationTest.nativeSource();try{super.schemaCanRunAgainWithoutReplacingExistingUsersOrOrders();}finally{source=old;}}
 @Override @Test void cloudClientDatabaseRolesCannotReadPrivateBusinessTables()throws Exception{var old=source;var oldDb=db;source=CloudbaseHttpIntegrationTest.nativeSource();db=new org.springframework.jdbc.core.JdbcTemplate(source);try{super.cloudClientDatabaseRolesCannotReadPrivateBusinessTables();try(var c=source.getConnection();var s=c.createStatement()){c.setAutoCommit(false);s.execute("SET LOCAL ROLE anon");assertEquals("42501",assertThrows(java.sql.SQLException.class,()->s.executeQuery("SELECT public.campus_phone_atomic('send_prepare','{}')")).getSQLState());c.rollback();}}finally{source=old;db=oldDb;}}
 @Override @Test void assistantAndPhoneCountersUseNativeAtomicUpsertsAndReadAllStaysPrivate()throws Exception{
  Team t=team();String id=t.path().substring(t.path().lastIndexOf('/')+1);assistantRows.saveOffer(id,100,true);assistantRows.saveOffer(id,200,true);assertEquals(2,assistantRows.offer(id).version());
  String bucket="sms-http-test-"+UUID.randomUUID();var until=java.time.LocalDateTime.now().plusMinutes(5);phoneRows.hit(bucket,until);phoneRows.hit(bucket,until);assertEquals(2,phoneRows.hits(bucket));
  try(var c=source.getConnection()){assertThrows(java.sql.SQLFeatureNotSupportedException.class,()->c.setAutoCommit(false));}
  long unread=notices.unread(t.a().id());assertTrue(unread>0);notices.readAll(t.b().id(),Long.MAX_VALUE);assertEquals(unread,notices.unread(t.a().id()));notices.readAll(t.a().id(),Long.MAX_VALUE);assertEquals(0,notices.unread(t.a().id()));
 }

 @Test void realModeRegistersOnceAndRejectsCodeReplay(){
  assertTrue(phoneService.configView().enabled());String p=phone();var sent=send(p,null);assertEquals("aliyun",sent.mode());assertNull(sent.demoCode());
  var user=phoneService.login(p,sent.challengeId(),"123456",true);assertTrue(user.isPhoneVerified());assertEquals(p.substring(0,3)+"****"+p.substring(7),user.getMobile());assertNotNull(user.getToken());
  assertEquals(user.getId(),phoneRows.userByPhone(p));assertThrows(IllegalArgumentException.class,()->phoneService.login(p,sent.challengeId(),"123456",true));assertEquals(1,gateway.verifies.get());
 }
 @Test void samePhoneCannotSendTwiceDuringCooldown(){String p=phone();send(p,null);assertThrows(IllegalArgumentException.class,()->send(p,null));assertEquals(1,gateway.sends.get());}
 @Test void failedSendPersistsRateAndCooldown(){String p=phone();gateway.failSend=true;assertThrows(IllegalArgumentException.class,()->send(p,null));assertEquals("FAILED",db.queryForObject("SELECT status FROM campus_phone_challenge WHERE phone=?",String.class,p));gateway.failSend=false;assertThrows(IllegalArgumentException.class,()->send(p,null));assertEquals(1,gateway.sends.get());}
 @Test void fiveWrongAttemptsPersistAndBlockFurtherProviderCalls(){String p=phone();var s=send(p,null);for(int i=0;i<5;i++)assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"000000",true));assertEquals(5,gateway.verifies.get());assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"123456",true));assertEquals(5,gateway.verifies.get());assertEquals(5,db.queryForObject("SELECT attempts FROM campus_phone_challenge WHERE id=?",Integer.class,s.challengeId()));assertNull(phoneRows.userByPhone(p));}
 @Test void expiredCodeDoesNotCallProvider(){String p=phone();var s=send(p,null);db.update("UPDATE campus_phone_challenge SET expires_at=CURRENT_TIMESTAMP-interval '1 minute' WHERE id=?",s.challengeId());assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"123456",true));assertEquals(0,gateway.verifies.get());}
 @Test void bindingKeepsOriginalAccountAndRejectsAnotherActor()throws Exception{var a=account();var b=account();String p=phone();var s=send(p,a.id());assertThrows(IllegalArgumentException.class,()->phoneService.bind(p,s.challengeId(),"123456",b.id(),true));assertEquals(0,gateway.verifies.get());var result=phoneService.bind(p,s.challengeId(),"123456",a.id(),true);assertEquals(a.id(),result.getId());assertEquals(a.name(),result.getUsername());assertEquals(a.id(),phoneRows.userByPhone(p));assertThrows(IllegalArgumentException.class,()->send(phone(),a.id()));assertThrows(IllegalArgumentException.class,()->send(p,b.id()));}
 @Test void oldUnverifiedContactNumberCannotTakeOverAnAccount()throws Exception{var original=account();String p=phone();db.update("UPDATE \"user\" SET tel=? WHERE id=?",p,original.id());var s=send(p,null);var result=phoneService.login(p,s.challengeId(),"123456",true);assertNotEquals(original.id(),result.getId());assertEquals(original.name(),db.queryForObject("SELECT username FROM \"user\" WHERE id=?",String.class,original.id()));}
 @Test void providerVerifyFailurePreservesAttemptAndAllowsLaterRetry(){String p=phone();var s=send(p,null);gateway.failVerify=true;assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"123456",true));assertEquals(1,db.queryForObject("SELECT attempts FROM campus_phone_challenge WHERE id=?",Integer.class,s.challengeId()));gateway.failVerify=false;assertNotNull(phoneService.login(p,s.challengeId(),"123456",true).getToken());}
 @Test void concurrentVerifyCallsProviderOnlyOnce()throws Exception{String p=phone();var s=send(p,null);gateway.entered=new CountDownLatch(1);gateway.release=new CountDownLatch(1);var executor=Executors.newSingleThreadExecutor();try{var first=executor.submit(()->phoneService.login(p,s.challengeId(),"123456",true));assertTrue(gateway.entered.await(5,TimeUnit.SECONDS));assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"123456",true));assertEquals(1,gateway.verifies.get());gateway.release.countDown();assertNotNull(first.get(10,TimeUnit.SECONDS).getToken());}finally{gateway.release.countDown();executor.shutdownNow();}}
 @Test void missingConsentAndInvalidCodeNeverCallProvider(){String p=phone();assertThrows(IllegalArgumentException.class,()->phoneService.send(p,null,false,"case"));var s=send(p,null);assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"123456",false));assertThrows(IllegalArgumentException.class,()->phoneService.login(p,s.challengeId(),"wrong",true));assertEquals(0,gateway.verifies.get());}
 @Test void sameIpLimitIsPersistedAcrossDistinctPhones(){String ip="rate-"+UUID.randomUUID();for(int i=0;i<5;i++)phoneService.send(phone(),null,true,ip);assertThrows(IllegalArgumentException.class,()->phoneService.send(phone(),null,true,ip));assertEquals(5,gateway.sends.get());}
 @Test void staleLeaseCannotCompleteAReclaimedVerification(){String p=phone();var s=send(p,null);String lease1=UUID.randomUUID().toString(),lease2=UUID.randomUUID().toString();Map<String,Object> args=new HashMap<>(Map.of("phone",p,"id",s.challengeId(),"lease",lease1));assertTrue(client.callFunction("campus_phone_atomic",Map.of("p_operation","verify_prepare","p_args",args)).has("data"));db.update("UPDATE campus_phone_challenge SET lease_until=CURRENT_TIMESTAMP-interval '1 minute' WHERE id=?",s.challengeId());args.put("lease",lease2);assertTrue(client.callFunction("campus_phone_atomic",Map.of("p_operation","verify_prepare","p_args",args)).has("data"));args.put("lease",lease1);args.put("success",true);assertTrue(client.callFunction("campus_phone_atomic",Map.of("p_operation","verify_finish","p_args",args)).has("businessError"));assertNull(phoneRows.userByPhone(p));}
 @Test void publicPhoneLoginReturnsAUsableMemberToken()throws Exception{
  String p=phone();assertTrue(call("/wx/phone/config","GET",null,null,"200").path("enabled").asBoolean());
  var sent=call("/wx/phone/send","POST",Map.of("phone",p,"consent",true,"actorId",12345),null,"200");
  var result=call("/wx/phone/login","POST",Map.of("phone",p,"challengeId",sent.path("challengeId").asText(),"code","123456","consent",true),null,"200");
  var profile=call("/user/info","GET",null,result.path("token").asText(),"200");assertEquals(result.path("id"),profile.path("id"));
 }
 @Test void bindingEndpointUsesTokenInsteadOfSuppliedUserId()throws Exception{
  var a=account();var b=account();String p=phone();
  var sent=call("/member/auth/phone/send","POST",Map.of("phone",p,"consent",true,"userId",b.id()),a.token(),"200");
  var result=call("/member/auth/phone/bind","POST",Map.of("phone",p,"challengeId",sent.path("challengeId").asText(),"code","123456","consent",true,"userId",b.id()),a.token(),"200");
  assertEquals(a.id(),result.path("id").asInt());assertEquals(a.id(),phoneRows.userByPhone(p));assertNull(phoneRows.phoneByUser(b.id()));
 }
}

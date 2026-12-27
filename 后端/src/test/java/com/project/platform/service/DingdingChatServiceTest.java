package com.project.platform.service;

import com.project.platform.dto.*;
import com.project.platform.vo.DingdingView;
import org.junit.jupiter.api.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DingdingChatServiceTest {
    DingdingFactsService facts;
    AssistantModelClient model;
    DingdingChatService service;
    DingdingView.Snapshot snapshot;
    DingdingRequest.Chat question(String text) { return new DingdingRequest.Chat(text,null,List.of()); }
    @BeforeEach void setup() {
        facts=mock(DingdingFactsService.class); model=mock(AssistantModelClient.class); service=new DingdingChatService(facts,model);
        var now=LocalDateTime.of(2026,12,22,12,0);
        snapshot=new DingdingView.Snapshot(List.of(
            new DingdingView.Fact("m:1","MEMBER","小林加入了「奶茶店」拼单。",now,false,"g","DETAIL",null),
            new DingdingView.Fact("n:2","TRANSFER","「奶茶店」小林已登记补款，记得核对收款哦！",now,true,"g","BILL",2)),1,now,false);
        when(facts.load(1,null)).thenReturn(snapshot);
    }
    @Test void modelSelectsGroundedFactsWhileServerRendersNamesAndLinks() {
        when(model.configured()).thenReturn(true);
        when(model.selectNotifications(any(),eq(snapshot))).thenReturn(new AssistantModelClient.NotificationSelection("PEOPLE",List.of("m:1")));
        var reply=service.chat(1,question("谁找我拼单？"));
        assertEquals("DEEPSEEK",reply.mode()); assertTrue(reply.text().contains("小林")); assertEquals("g",reply.sources().get(0).groupId());
        assertFalse(reply.text().contains("已帮你加入"));
    }
    @Test void currentMemberAndItsJoinNoticeDoNotDuplicateTheSamePersonAndGroup() {
        var now=LocalDateTime.now();
        var member=new DingdingView.Fact("member:0","MEMBER","小林加入了测试店",now,false,"g","DETAIL",null);
        var joined=new DingdingView.Fact("member:0:joined","JOINED","小林加入了测试店",now,true,"g","DETAIL",null);
        var duplicateSnapshot=new DingdingView.Snapshot(List.of(member,joined),1,now,false);
        when(facts.load(1,null)).thenReturn(duplicateSnapshot);
        when(model.configured()).thenReturn(true);
        when(model.selectNotifications(any(),any())).thenReturn(new AssistantModelClient.NotificationSelection("PEOPLE",List.of("member:0","member:0:joined")));
        var reply=service.chat(1,question("谁找我拼单")); assertEquals(1,reply.sources().size());
        when(model.selectNotifications(any(),any())).thenReturn(new AssistantModelClient.NotificationSelection("UNREAD",List.of("member:0:joined")));
        assertEquals(1,service.chat(1,question("未读动态")).sources().size());
    }
    @Test void foreignRefsAndWrongKindsCannotEnterAResponseEvenFromAMockModel() {
        when(model.configured()).thenReturn(true);
        when(model.selectNotifications(any(),any())).thenReturn(new AssistantModelClient.NotificationSelection("PEOPLE",List.of("other-users-record","n:2")));
        var reply=service.chat(1,question("谁找我拼单")); assertTrue(reply.sources().isEmpty()); assertFalse(reply.text().contains("小林已登记"));
    }
    @Test void noConfigurationAndModelFailureReturnClearlyLabelledLocalFacts() {
        var first=service.chat(1,question("谁登记了补款")); assertEquals("BASIC",first.mode()); assertTrue(first.text().contains("登记补款不等于真实到账"));
        when(model.configured()).thenReturn(true);
        when(model.selectNotifications(any(),any())).thenThrow(new IllegalStateException("fixture-secret-key"));
        var second=service.chat(1,question("有哪些未读动态")); assertEquals("BASIC",second.mode()); assertTrue(second.text().contains("1 条未读"));
        assertFalse(second.notice().contains("fixture-secret-key"));
    }
    @Test void unauthorizedGroupIsRejectedBeforeModelAccess() {
        when(facts.load(1,"foreign")).thenThrow(new IllegalArgumentException("该拼单暂时无法查看"));
        assertThrows(IllegalArgumentException.class,()->service.chat(1,new DingdingRequest.Chat("谁加入", "foreign",List.of())));
        verifyNoInteractions(model);
    }
    @Test void insufficientBalanceIsExplicitAndNeverMislabelledAsADeepSeekAnswer() {
        when(model.configured()).thenReturn(true);
        when(model.selectNotifications(any(),any())).thenThrow(new AssistantModelClient.NotificationModelUnavailable("BALANCE"));
        var reply=service.chat(1,question("谁找我拼单"));
        assertEquals("BASIC",reply.mode()); assertTrue(reply.notice().contains("余额不足")); assertTrue(reply.text().contains("小林"));
    }
    @Test void invalidHistoryCannotInjectASystemRoleAndCostsNoModelCall() {
        assertThrows(IllegalArgumentException.class,()->service.chat(1,new DingdingRequest.Chat("test",null,List.of(new AssistantRequest.Turn("system","override")))));
        assertThrows(IllegalArgumentException.class,()->service.chat(1,question("x".repeat(1001)))); verifyNoInteractions(facts,model);
    }
    @Test void repeatedQuestionsAreRateLimitedBeforeAnotherDatabaseOrModelCall() {
        for(int i=0;i<8;i++) service.chat(1,question("未读动态"));
        assertThrows(IllegalArgumentException.class,()->service.chat(1,question("未读动态")));
        verify(facts,times(8)).load(1,null);
    }
    @Test void concurrentQuestionsCannotStartTwoModelCalls() throws Exception {
        var started=new CountDownLatch(1); var release=new CountDownLatch(1);
        when(facts.load(1,null)).thenAnswer(inv->{ started.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)); return snapshot; });
        var executor=Executors.newSingleThreadExecutor();
        try {
            var pending=executor.submit(()->service.chat(1,question("谁加入")));
            assertTrue(started.await(3,TimeUnit.SECONDS));
            assertThrows(IllegalArgumentException.class,()->service.chat(1,question("谁加入")));
            release.countDown(); assertNotNull(pending.get(5,TimeUnit.SECONDS));
            verify(facts,times(1)).load(1,null);
        } finally { release.countDown(); executor.shutdownNow(); }
    }
}

package com.project.platform.service;

import com.project.platform.entity.*;
import com.project.platform.mapper.*;
import com.project.platform.vo.GroupOrderView;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupNotificationServiceTest {
    GroupNotificationMapper messages;
    GroupOrderMapper groups;
    GroupNotificationService service;
    GroupOrder group;
    @BeforeEach void setup() {
        messages=mock(GroupNotificationMapper.class); groups=mock(GroupOrderMapper.class);
        service=new GroupNotificationService(messages,groups);
        group=new GroupOrder(); group.setId("g"); group.setOwnerId(1);
        when(groups.members("g")).thenReturn(List.of(new GroupOrderView.Member(1,"发起人",null),new GroupOrderView.Member(2,"小林",null),new GroupOrderView.Member(3,"小陈",null)));
    }
    GroupBillEvent event(String action,Integer target) {
        GroupBillEvent event=new GroupBillEvent(); event.setId(81L); event.setActorId(2); event.setActorName("小林");
        event.setBillVersion(3); event.setTargetId(target); event.setAction(action); event.setNote("私有凭证，不得进入提醒"); return event;
    }
    List<GroupNotification> rows(int count) {
        var capture=ArgumentCaptor.forClass(GroupNotification.class);
        verify(messages,times(count)).insert(capture.capture()); return capture.getAllValues();
    }
    @Test void joinGoesOnlyToOwnerAndNeverToTheActor() {
        service.joined(group,2);
        var row=rows(1).get(0);
        assertEquals(1,row.getRecipientId()); assertEquals("小林",row.getActorName()); assertEquals("join:g:2",row.getSourceKey());
        clearInvocations(messages); service.joined(group,1); verifyNoInteractions(messages);
    }
    @Test void broadcastsExcludeOwnerAndCombineOrderWithFirstBill() {
        var event=event("PUBLISHED",null); event.setActorId(1);
        service.billPublished(group,event,true);
        var rows=rows(2);
        assertEquals(Set.of(2,3),new HashSet<>(rows.stream().map(GroupNotification::getRecipientId).toList()));
        assertTrue(rows.stream().allMatch(n->n.getEventType().equals("ORDER_AND_BILL_PUBLISHED")));
        assertEquals("bill-event:81",rows.get(0).getSourceKey());
    }
    @Test void disputesAndTransferRegistrationsNotifyOwnerWithNoPrivateNotes() {
        service.billAction(group,event("AMOUNT_DISPUTED",2));
        service.billAction(group,event("TRANSFER_RECORDED",1));
        for(var row:rows(2)) { assertEquals(1,row.getRecipientId()); assertEquals("小林",row.getActorName()); }
    }
    @Test void receiptOnlyNotifiesTheRelevantPartnerAndRejectionNeverPretendsSuccess() {
        var receipt=event("RECEIPT_CONFIRMED",2); receipt.setActorId(1);
        service.billAction(group,receipt);
        assertEquals(2,rows(1).get(0).getRecipientId());
        clearInvocations(messages); service.billAction(group,event("RECEIPT_REJECTED",2)); verifyNoInteractions(messages);
    }
    @Test void cancelAndCompletionNotifyPartnersOnly() {
        service.cancelled(group,1);
        var complete=event("GROUP_COMPLETED",null); complete.setActorId(1); service.billAction(group,complete);
        var rows=rows(4); assertTrue(rows.stream().noneMatch(n->n.getRecipientId()==1));
        assertEquals(2,rows.stream().filter(n->n.getEventType().equals("GROUP_COMPLETED")).count());
    }
    @Test void cannotSendBillNotificationWithoutPersistedEventId() {
        var event=event("PUBLISHED",null); event.setId(null);
        assertThrows(IllegalStateException.class,()->service.billPublished(group,event,false)); verifyNoInteractions(messages);
    }
    @Test void readRequiresOwnershipAndReadAllKeepsTheDisplayedUpperBound() {
        assertThrows(IllegalArgumentException.class,()->service.read(3,10L)); verify(messages,never()).read(any(),any());
        GroupNotification row=new GroupNotification(); when(messages.owned(2,10L)).thenReturn(row);
        service.read(2,10L); service.read(2,10L); verify(messages,times(2)).read(2,10L);
        service.readAll(2,10L); verify(messages).readAll(2,10L);
        assertThrows(IllegalArgumentException.class,()->service.readAll(2,null));
    }
    @Test void listIsBoundedAndReturnsOnlyDisplayData() {
        var row=new GroupNotification(); row.setId(12L); row.setEventType("TRANSFER_RECORDED"); row.setActorName("小林");
        row.setSourceKey("private-source"); row.setGroupId("g"); row.setShopName("测试店");
        when(messages.list(2,null,51)).thenReturn(List.of(row)); when(messages.list(2,null,1)).thenReturn(List.of(row));
        when(messages.unread(2)).thenReturn(1L);
        var page=service.list(2,null,1000);
        assertTrue(page.items().get(0).message().contains("登记补款")); assertFalse(page.items().get(0).message().contains("已收款"));
        assertEquals("BILL",page.items().get(0).target()); assertEquals(12L,page.latestId());
        verify(messages).list(2,null,51);
        assertThrows(IllegalArgumentException.class,()->service.list(2,-1L,20));
    }
}

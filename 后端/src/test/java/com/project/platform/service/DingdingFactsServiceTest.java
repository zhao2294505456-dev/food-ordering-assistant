package com.project.platform.service;

import com.project.platform.entity.*;
import com.project.platform.mapper.*;
import com.project.platform.vo.DingdingView;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DingdingFactsServiceTest {
    @Test void rejectsForeignGroupsBeforeGatheringAnyEvidence() {
        var mapper=mock(DingdingMapper.class); var groups=mock(GroupOrderMapper.class); var notices=mock(GroupNotificationService.class);
        var service=new DingdingFactsService(mapper,groups,notices);
        assertThrows(IllegalArgumentException.class,()->service.load(1,"foreign")); verifyNoInteractions(mapper,notices);
    }
    @Test void formatsOnlyAllowedDisplayDataWithoutReadingOrMarkingMessages() {
        var mapper=mock(DingdingMapper.class); var groups=mock(GroupOrderMapper.class);
        var raw=new GroupNotification(); raw.setId(1L); raw.setGroupId("g"); raw.setEventType("TRANSFER_RECORDED"); raw.setActorName("小林"); raw.setShopName("测试店");
        when(mapper.members(1,null)).thenReturn(List.of(new DingdingView.MemberRow("g","测试店",2,"小林",LocalDateTime.now())));
        when(mapper.notices(1,null)).thenReturn(List.of(raw)); when(mapper.unread(1,null)).thenReturn(1L);
        var writes=mock(GroupNotificationMapper.class);
        var service=new DingdingFactsService(mapper,groups,new GroupNotificationService(writes,groups));
        var facts=service.load(1,null); assertEquals(2,facts.facts().size()); assertEquals(1,facts.unreadCount());
        assertTrue(facts.facts().get(1).text().contains("登记补款")); assertFalse(facts.facts().get(1).text().contains("已经到账"));
        verifyNoInteractions(writes);
    }
}

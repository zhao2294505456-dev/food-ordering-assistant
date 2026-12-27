package com.project.platform.service;
import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockMultipartFile;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupDeliveryEtaServiceTest {
    GroupOrderMapper groups; GroupDeliveryEtaMapper etas; BillOcrService ocr; AssistantVisionClient vision;
    GroupDeliveryEtaService service; GroupOrder group;
    @BeforeEach void init() {
        groups=mock(GroupOrderMapper.class); etas=mock(GroupDeliveryEtaMapper.class); ocr=mock(BillOcrService.class);vision=mock(AssistantVisionClient.class);
        service=new GroupDeliveryEtaService(groups,etas,ocr,vision);
        group=new GroupOrder();group.setId("g");group.setOwnerId(1);group.setStatus("ORDERED");group.setOrderedPlatform("meituan");
        when(groups.find("g")).thenReturn(group);when(groups.lock("g")).thenReturn(group);
        when(groups.isMember("g",1)).thenReturn(1);when(groups.isMember("g",2)).thenReturn(1);
    }
    GroupDeliveryEtaService.Save input(long version,String token) { var t=CampusClock.now().plusMinutes(30).withNano(0); return new GroupDeliveryEtaService.Save(version,t,t.plusMinutes(10),token); }
    @Test void memberCanReadButOutsiderCannotReadAndMemberCannotChange() {
        assertFalse(service.get("g",2).available());
        assertThrows(IllegalArgumentException.class,()->service.get("g",3));
        assertThrows(IllegalArgumentException.class,()->service.save("g",2,input(0,null)));
        assertThrows(IllegalArgumentException.class,()->service.clear("g",2,0L));
        verify(etas,never()).save(any());
    }
    @Test void lifecycleAndOtherPlatformsRejectWritesAndRecognitionBeforeReadingImage() {
        for(String state:List.of("OPEN","READY","COMPLETED","CANCELLED")) {
            group.setStatus(state);
            assertThrows(IllegalArgumentException.class,()->service.save("g",1,input(0,null)));
            assertThrows(IllegalArgumentException.class,()->service.recognize("g",1,new MockMultipartFile("file",new byte[]{1})));
        }
        group.setStatus("ORDERED");group.setOrderedPlatform("taobao");
        assertThrows(IllegalArgumentException.class,()->service.save("g",1,input(0,null)));
        verifyNoInteractions(vision,ocr);verify(etas,never()).save(any());
    }
    @Test void manualSaveDoesNotClaimScreenshotOrChangeOrderStatus() {
        var saved=service.save("g",1,input(0,null));
        assertTrue(saved.available());assertEquals("MANUAL",saved.source());assertEquals(1,saved.version());assertEquals("ORDERED",group.getStatus());
        verify(groups,never()).update(any());
    }
    @Test void staleVersionsAndInvalidDatesAreRejected() {
        when(etas.find("g")).thenReturn(new GroupDeliveryEtaMapper.Row("g",null,null,"MANUAL",null,3,CampusClock.now()));
        assertThrows(IllegalArgumentException.class,()->service.save("g",1,input(0,null)));
        assertThrows(IllegalArgumentException.class,()->service.clear("g",1,0L));
        var past=CampusClock.now().minusMinutes(1);
        assertThrows(IllegalArgumentException.class,()->service.save("g",1,new GroupDeliveryEtaService.Save(3L,past,past,null)));
        var future=CampusClock.now().plusHours(40);
        assertThrows(IllegalArgumentException.class,()->service.save("g",1,new GroupDeliveryEtaService.Save(3L,future,future,null)));
        verify(etas,never()).save(any());
    }
    @Test void screenshotTokenIsPrivateExpiringAndConsumed() {
        var now=CampusClock.now();
        when(etas.draft("ok")).thenReturn(new GroupDeliveryEtaMapper.Draft("ok","g",1,now,now.plusMinutes(15)));
        var saved=service.save("g",1,input(0,"ok"));assertEquals("SCREENSHOT_CONFIRMED",saved.source());assertEquals(now,saved.screenshotAt());verify(etas).consume("ok");
        for(var draft:List.of(new GroupDeliveryEtaMapper.Draft("bad","other",1,now,now.plusMinutes(15)),new GroupDeliveryEtaMapper.Draft("bad","g",2,now,now.plusMinutes(15)),new GroupDeliveryEtaMapper.Draft("bad","g",1,now,now.minusSeconds(1)))) {
            when(etas.draft("bad")).thenReturn(draft);
            assertThrows(IllegalArgumentException.class,()->service.save("g",1,input(0,"bad")));
        }
    }
    @Test void clearRetainsVersionToPreventOldClientsOverwriting() {
        when(etas.find("g")).thenReturn(new GroupDeliveryEtaMapper.Row("g",null,null,"MANUAL",null,4,CampusClock.now()));
        var saved=service.clear("g",1,4L);assertFalse(saved.available());assertEquals(5,saved.version());
    }
}

package com.project.platform.service;

import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupBillScreenshotMapper;
import com.project.platform.mapper.GroupOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GroupBillScreenshotServiceTest {
    private GroupOrderMapper groups;
    private GroupBillScreenshotMapper screenshots;
    private GroupBillScreenshotService service;
    private GroupOrder group;

    @BeforeEach
    void setup() {
        groups = mock(GroupOrderMapper.class);
        screenshots = mock(GroupBillScreenshotMapper.class);
        service = new GroupBillScreenshotService(groups, screenshots);
        group = new GroupOrder();
        group.setId("g1");
        group.setOwnerId(1);
        group.setStatus("READY");
        when(groups.find("g1")).thenReturn(group);
        when(groups.lock("g1")).thenReturn(group);
        when(groups.isMember("g1", 1)).thenReturn(1);
        when(groups.isMember("g1", 2)).thenReturn(1);
    }

    private MockMultipartFile validPng() throws Exception {
        var img = new BufferedImage(160, 160, BufferedImage.TYPE_INT_RGB);
        var out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return new MockMultipartFile("file", "bill.png", "image/png", out.toByteArray());
    }

    @Test
    void membersCanReadScreenshotAndOutsiderIsRejected() {
        when(screenshots.find("g1")).thenReturn(new GroupBillScreenshotMapper.Row("g1", new byte[]{1, 2, 3}, LocalDateTime.now()));
        assertTrue(service.get("g1", 1).imageDataUrl().startsWith("data:image/png;base64,"));
        assertTrue(service.get("g1", 2).imageDataUrl().startsWith("data:image/png;base64,"));
        assertThrows(IllegalArgumentException.class, () -> service.get("g1", 9));
    }

    @Test
    void onlyOwnerInReadyOrOrderedStateCanSaveValidImage() throws Exception {
        var file = validPng();
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 2, file));
        group.setStatus("OPEN");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, file));
        group.setStatus("COMPLETED");
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, file));

        group.setStatus("READY");
        byte[] saved = service.save("g1", 1, file);
        assertTrue(saved.length > 0);
        verify(screenshots).save(eq("g1"), any());

        var bad = new MockMultipartFile("file", "bad.png", "image/png", "not-an-image".getBytes());
        assertThrows(IllegalArgumentException.class, () -> service.save("g1", 1, bad));
    }
}

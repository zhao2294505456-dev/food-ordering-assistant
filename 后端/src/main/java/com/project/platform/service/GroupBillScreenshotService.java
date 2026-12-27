package com.project.platform.service;

import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupBillScreenshotMapper;
import com.project.platform.mapper.GroupOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

/** 实付订单截图仅本单成员经鉴权接口可见，重新编码为 PNG 去除元数据，不生成公开 /files 地址。 */
@Service
public class GroupBillScreenshotService {
    private final GroupOrderMapper groups;
    private final GroupBillScreenshotMapper screenshots;

    public GroupBillScreenshotService(GroupOrderMapper groups, GroupBillScreenshotMapper screenshots) {
        this.groups = groups;
        this.screenshots = screenshots;
    }

    public record View(String imageDataUrl, LocalDateTime updatedAt) {}

    public View get(String id, Integer userId) {
        GroupOrder group = groups.find(id);
        if (group == null || groups.isMember(id, userId) == 0) {
            throw new IllegalArgumentException("仅本单成员可以查看实付订单截图");
        }
        var row = screenshots.find(id);
        if (row == null || row.imagePng() == null || row.imagePng().length == 0) {
            return new View("", null);
        }
        return new View("data:image/png;base64," + Base64.getEncoder().encodeToString(row.imagePng()), row.updatedAt());
    }

    @Transactional
    public byte[] save(String id, Integer userId, MultipartFile file) {
        GroupOrder group = groups.lock(id);
        if (group == null || groups.isMember(id, userId) == 0) {
            throw new IllegalArgumentException("仅本单成员可以操作账单");
        }
        if (!group.getOwnerId().equals(userId)) {
            throw new IllegalArgumentException("仅下单人可以上传实付订单截图");
        }
        if (!List.of("READY", "ORDERED").contains(group.getStatus())) {
            throw new IllegalArgumentException("请先确认拼单成员再上传订单截图");
        }
        byte[] png = normalize(file);
        screenshots.save(id, png);
        return png;
    }

    public static byte[] normalize(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 8 * 1024 * 1024) {
            throw new IllegalArgumentException("请上传8MB以内的PNG或JPG订单截图");
        }
        try (var input = ImageIO.createImageInputStream(file.getInputStream())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("无法读取图片，请选择PNG或JPG截图");
            var reader = readers.next();
            BufferedImage image;
            try {
                reader.setInput(input);
                if (!reader.getFormatName().matches("(?i)png|jpe?g")) {
                    throw new IllegalArgumentException("仅支持PNG或JPG截图");
                }
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 100 || height < 100 || (long) width * height > 20_000_000) {
                    throw new IllegalArgumentException("图片太小或分辨率过大，请裁剪到商品明细和金额区域");
                }
                image = reader.read(0);
            } finally {
                reader.dispose();
            }
            BufferedImage outputImage = scale(image, 1280);
            try (var output = new ByteArrayOutputStream()) {
                ImageIO.write(outputImage, "png", output);
                if (output.size() > 10 * 1024 * 1024) {
                    throw new IllegalArgumentException("图片处理后过大，请裁剪订单区域后重试");
                }
                return output.toByteArray();
            }
        } catch (IllegalArgumentException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalArgumentException("订单截图读取失败，请换一张清晰图片");
        }
    }

    private static BufferedImage scale(BufferedImage image, int maxWidth) {
        int width = image.getWidth(), height = image.getHeight();
        int targetW = width > maxWidth ? maxWidth : width;
        int targetH = width > maxWidth ? Math.max(1, (int) Math.round(height * (maxWidth / (double) width))) : height;
        BufferedImage copy = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = copy.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, targetW, targetH);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(image, 0, 0, targetW, targetH, null);
        g.dispose();
        return copy;
    }
}

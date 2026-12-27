package com.project.platform.service;

import com.project.platform.entity.GroupOrder;
import com.project.platform.mapper.GroupOrderMapper;
import com.project.platform.mapper.GroupDeliveryEtaMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.time.*;
import java.util.*;

@Service
public class GroupDeliveryEtaService {
    private final GroupOrderMapper groups;
    private final GroupDeliveryEtaMapper etas;
    private final BillOcrService ocr;
    private final AssistantVisionClient vision;
    public GroupDeliveryEtaService(GroupOrderMapper groups, GroupDeliveryEtaMapper etas, BillOcrService ocr, AssistantVisionClient vision) {
        this.groups=groups; this.etas=etas; this.ocr=ocr; this.vision=vision;
    }
    public record View(boolean available, LocalDateTime etaStart, LocalDateTime etaEnd, String source,
                       LocalDateTime screenshotAt, long version, LocalDateTime updatedAt, LocalDateTime serverNow) {}
    public record Recognition(String recognitionId, LocalDateTime etaStart, LocalDateTime etaEnd, String warning, String method) {}
    public record Save(Long expectedVersion,
        @com.fasterxml.jackson.annotation.JsonFormat(pattern="yyyy-MM-dd'T'HH:mm:ss") LocalDateTime etaStart,
        @com.fasterxml.jackson.annotation.JsonFormat(pattern="yyyy-MM-dd'T'HH:mm:ss") LocalDateTime etaEnd, String recognitionId) {}

    public View get(String id, Integer actor) {
        member(groups.find(id), id, actor);
        return view(etas.find(id));
    }
    private View view(GroupDeliveryEtaMapper.Row row) {
        return row==null ? new View(false,null,null,"",null,0,null,CampusClock.now())
            : new View(row.etaEnd()!=null,row.etaStart(),row.etaEnd(),row.source(),row.screenshotAt(),row.version(),row.updatedAt(),CampusClock.now());
    }
    private GroupOrder member(GroupOrder group,String id,Integer actor) {
        if(group==null || actor==null || groups.isMember(id,actor)==0) throw new IllegalArgumentException("仅本单成员可查看预计送达信息");
        return group;
    }
    private void writable(GroupOrder group,String id,Integer actor) {
        member(group,id,actor);
        if(!Objects.equals(group.getOwnerId(),actor)) throw new IllegalArgumentException("仅发起人可以更新预计送达时间");
        if(!"ORDERED".equals(group.getStatus()) || !"meituan".equals(group.getOrderedPlatform()))
            throw new IllegalArgumentException("仅已登记美团下单、尚未结束的拼单可更新预计送达信息");
    }
    public Recognition recognize(String id,Integer actor,MultipartFile file) {
        writable(groups.find(id),id,actor);
        byte[] png=GroupBillScreenshotService.normalize(file);
        var ai=vision.recognizeDeliveryEta(png);
        String text;
        String method;
        try { text=ai.orElseGet(() -> ocr.recognizePng(png).text()); method=ai.isPresent()?"VISION":"OCR"; }
        catch(IllegalArgumentException ex) { text=""; method="MANUAL"; }
        writable(groups.find(id),id,actor);
        LocalDateTime now=CampusClock.now();
        var candidate=DeliveryEtaParser.parse(text,now);
        String token=UUID.randomUUID().toString();
        etas.insertDraft(new GroupDeliveryEtaMapper.Draft(token,id,actor,now,now.plusMinutes(15)));
        etas.cleanup(now);
        return new Recognition(token,candidate.start(),candidate.end(),candidate.warning(),method);
    }
    @Transactional
    public View save(String id,Integer actor,Save input) {
        writable(groups.lock(id),id,actor);
        var previous=etas.find(id);
        long version=previous==null?0:previous.version();
        if(input==null || input.expectedVersion()==null || input.expectedVersion()!=version) throw new IllegalArgumentException("预计送达信息已更新，请刷新后重新核对");
        LocalDateTime now=CampusClock.now(), start=input.etaStart(), end=input.etaEnd();
        if(start==null || end==null || end.isBefore(start) || Duration.between(start,end).compareTo(Duration.ofHours(6))>0
            || !end.isAfter(now) || end.isAfter(now.plusHours(36)))
            throw new IllegalArgumentException("请填写未来36小时内的有效预计送达时段，结束不能早于开始，时段不超过6小时");
        String source="MANUAL"; LocalDateTime screenshotAt=null;
        if(input.recognitionId()!=null && !input.recognitionId().isBlank()) {
            var draft=etas.draft(input.recognitionId());
            if(draft==null || !id.equals(draft.groupId()) || !Objects.equals(actor,draft.actorId()) || !draft.expiresAt().isAfter(now))
                throw new IllegalArgumentException("截图识别记录已失效，请重新上传或改用手动填写");
            screenshotAt=draft.recognizedAt(); source="SCREENSHOT_CONFIRMED";
            etas.consume(draft.id());
        }
        var row=new GroupDeliveryEtaMapper.Row(id,start,end,source,screenshotAt,version+1,now);
        etas.save(row);
        return view(row);
    }
    @Transactional
    public View clear(String id,Integer actor,Long version) {
        writable(groups.lock(id),id,actor);
        var old=etas.find(id); long expected=old==null?0:old.version();
        if(version==null || version!=expected) throw new IllegalArgumentException("预计送达信息已更新，请刷新后重试");
        var row=new GroupDeliveryEtaMapper.Row(id,null,null,"MANUAL",null,expected+1,CampusClock.now());
        etas.save(row); return view(row);
    }
}

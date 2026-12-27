package com.project.platform.service;
import org.junit.jupiter.api.Test;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;
class DeliveryEtaParserTest {
    final LocalDateTime noon=LocalDateTime.of(2026,12,21,12,0);
    @Test void readsOnlyLabelledArrivalTimeNotOrderOrStatusBarTime() {
        var result=DeliveryEtaParser.parse("11:58\n下单时间11:50\n预计12:35-12:45送达\n取餐码1234",noon);
        assertEquals(noon.withMinute(35),result.start()); assertEquals(noon.withMinute(45),result.end());
        assertNull(DeliveryEtaParser.parse("手机时间12:35\n下单时间12:00\n还需18分钟",noon).start());
        assertNull(DeliveryEtaParser.parse("已于12:30送达",noon).start());
    }
    @Test void handlesSingleTimeFullWidthColonAndOcrLineBreak() {
        var result=DeliveryEtaParser.parse("预计送达\n12：35",noon);
        assertEquals(noon.withMinute(35),result.start()); assertEquals(result.start(),result.end());
    }
    @Test void midnightAndTomorrowAreNotTurnedIntoPastRanges() {
        var night=noon.withHour(23);
        var range=DeliveryEtaParser.parse("预计23:50-00:10送达",night);
        assertEquals(noon.toLocalDate().plusDays(1).atTime(0,10),range.end());
        var next=DeliveryEtaParser.parse("预计明天00:15送达",night);
        assertEquals(noon.toLocalDate().plusDays(1).atTime(0,15),next.start());
        assertEquals(next.start(),DeliveryEtaParser.parse("预计00:15送达",night).start());
    }
    @Test void refusesInvalidClockAndRelativeEstimate() {
        assertNull(DeliveryEtaParser.parse("预计25:99送达",noon).start());
        assertNull(DeliveryEtaParser.parse("预计12:35-25:30送达",noon).start());
        assertNull(DeliveryEtaParser.parse("预计18分钟后送达",noon).start());
        assertEquals(noon.withMinute(35),DeliveryEtaParser.parse("下单11:50预计12:35送达",noon).start());
    }
}

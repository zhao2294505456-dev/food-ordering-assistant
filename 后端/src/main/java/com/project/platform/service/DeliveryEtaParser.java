package com.project.platform.service;

import java.time.*;
import java.util.regex.Pattern;

/** 只提取明确的预计到达时刻；不能用下单时间或相对分钟数冒充 ETA。 */
public final class DeliveryEtaParser {
    private DeliveryEtaParser() {}
    public record Candidate(LocalDateTime start, LocalDateTime end, String warning) {}
    private static final Pattern TIME = Pattern.compile("(?<![0-9])([01]?[0-9]|2[0-3]):([0-5][0-9])(?:[-~至到—–]([01]?[0-9]|2[0-3]):([0-5][0-9]))?");

    public static Candidate parse(String raw, LocalDateTime observed) {
        String text = raw == null ? "" : raw.replace('：', ':').replaceAll("[\\t ]+", "");
        text = text.replaceAll("(预计(?:送达|到达|送到)(?:时间)?)[\\r\\n]+", "$1");
        for (String line : text.split("[\\r\\n]+")) {
            if (!(line.contains("预计") || line.contains("预估")) || !(line.contains("送达") || line.contains("到达") || line.contains("送到"))) continue;
            int marker = line.contains("预计") ? line.indexOf("预计") : line.indexOf("预估");
            String labelled = line.substring(marker);
            var matcher = TIME.matcher(labelled);
            if (!matcher.find()) continue;
            if (matcher.group(3) == null && labelled.substring(matcher.end()).matches("^[-~至到—–].*")) continue;
            LocalDate date = observed.toLocalDate().plusDays(line.contains("明天") || line.contains("明日") ? 1 : 0);
            LocalDateTime start = date.atTime(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
            LocalDateTime end = matcher.group(3) == null ? start : date.atTime(Integer.parseInt(matcher.group(3)), Integer.parseInt(matcher.group(4)));
            if (end.isBefore(start)) end = end.plusDays(1);
            if (!line.contains("今天") && !line.contains("明") && observed.getHour() >= 22 && start.getHour() <= 3) {
                start = start.plusDays(1); end = end.plusDays(1);
            }
            return new Candidate(start, end, "日期按本次上传时间推定，请对照截图核对日期和时段；截图可能已过时。");
        }
        return new Candidate(null, null, "未识别到明确的预计送达时刻。仅有“还有若干分钟”或状态文字时不能推算，请对照平台手动填写。");
    }
}

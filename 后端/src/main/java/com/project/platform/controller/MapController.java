package com.project.platform.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.config.MapProperties;
import com.project.platform.config.Result;
import com.project.platform.service.GeoDistance;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 地图定位与附近拼单相关接口。
 * 坐标体系统一 GCJ-02；服务端只保管地理编码 Key，不下发给前端。
 * 未配置 Key 或外部接口异常时，前端可降级为手动选择地址与手动选点，不阻断发布拼单主流程。
 */
@RestController
@RequestMapping("/member/map")
public class MapController {

    /** 搜索结果与校园默认中心的最大允许直线距离（米），防止关键词匹配到其他城市。 */
    private static final double NEARBY_LIMIT_METERS = 15000;
    /** 高德个人 Key 的 QPS 很低，串行化调用并保持最小间隔，避免触发 CUQPS 限流。 */
    private static final long MIN_AMAP_INTERVAL_MS = 1100;

    private long lastAmapCallAt = 0L;

    private final MapProperties properties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public MapController(MapProperties properties) {
        this.properties = properties;
    }

    /** 前端读取地图服务商、坐标体系、是否开放搜索与默认中心位置。 */
    @GetMapping("/config")
    public Result config() {
        Map<String, Object> center = properties.getDefaultLat() == null || properties.getDefaultLng() == null
                ? null : Map.of("lat", properties.getDefaultLat(), "lng", properties.getDefaultLng());
        boolean searchAvailable = properties.isSearchEnabled()
                && properties.getAmapServiceKey() != null && !properties.getAmapServiceKey().isEmpty();
        Map<String, Object> result = new HashMap<>();
        result.put("provider", properties.getProvider());
        result.put("coordinate", properties.getCoordinate());
        result.put("searchEnabled", searchAvailable);
        result.put("webKey", properties.getAmapWebKey());
        result.put("defaultCenter", center);
        return Result.success(result);
    }

    /** 地址搜索：同时查询 POI 文本与输入提示，取离当前定位最近的结果；最后回退结构化地址。 */
    @GetMapping("/geocode")
    public Result geocode(@RequestParam String address,
                          @RequestParam(required = false) BigDecimal lat,
                          @RequestParam(required = false) BigDecimal lng) {
        if (!properties.isSearchEnabled()) throw new IllegalArgumentException("地图搜索未开启，可手动填写取餐地址");
        String key = properties.getAmapServiceKey();
        if (key.isEmpty()) throw new IllegalArgumentException("地图搜索未配置 Key，可手动填写取餐地址");
        String trimmed = address == null ? "" : address.trim();
        if (trimmed.isEmpty() || trimmed.length() > 120) throw new IllegalArgumentException("请输入要搜索的地点");
        if ((lat == null) != (lng == null)) throw new IllegalArgumentException("定位坐标不完整，请重新定位");
        boolean hasBias = lat != null
                || (properties.getDefaultLat() != null && properties.getDefaultLng() != null);
        double biasLat = 0;
        double biasLng = 0;
        if (lat != null) {
            if (!GeoDistance.isValid(lat, lng)) throw new IllegalArgumentException("定位坐标无效，请重新定位");
            biasLat = lat.doubleValue();
            biasLng = lng.doubleValue();
        } else if (hasBias) {
            biasLat = properties.getDefaultLat().doubleValue();
            biasLng = properties.getDefaultLng().doubleValue();
        }

        SearchOutcome poi = searchPoi(key, trimmed, biasLat, biasLng, hasBias);
        SearchOutcome tips = searchInputTips(key, trimmed, biasLat, biasLng, hasBias);
        List<Candidate> candidates = new ArrayList<>(poi.candidates());
        candidates.addAll(tips.candidates());
        if (!candidates.isEmpty()) {
            Candidate best = candidates.stream()
                    .min(Comparator.comparingDouble(Candidate::distance))
                    .orElseThrow();
            return Result.success(Map.of("address", best.address(), "lat", best.lat(), "lng", best.lng()));
        }
        if (poi.hadResults() || tips.hadResults()) {
            throw new IllegalArgumentException("未找到该地点，请换个关键词或手动选点");
        }
        Candidate geocode = searchGeocode(key, trimmed, biasLat, biasLng, hasBias);
        if (geocode != null) {
            return Result.success(Map.of("address", geocode.address(), "lat", geocode.lat(), "lng", geocode.lng()));
        }
        throw new IllegalArgumentException("未找到该地点，请换个关键词或手动选点");
    }

    /** 搜索候选：address、GCJ-02 坐标以及与当前定位的直线距离（米）。 */
    private record Candidate(String address, double lat, double lng, double distance) {}
    /** hadResults 表示高德返回了原始结果，但可能全部超出允许范围。 */
    private record SearchOutcome(List<Candidate> candidates, boolean hadResults) {}

    /** POI 关键词搜索（如校园楼栋、食堂、快递站）。 */
    private SearchOutcome searchPoi(String key, String keyword, double biasLat, double biasLng, boolean hasBias) {
        StringBuilder url = new StringBuilder("https://restapi.amap.com/v3/place/text?key=").append(key)
                .append("&keywords=").append(URLEncoder.encode(keyword, StandardCharsets.UTF_8))
                .append("&city=").append(URLEncoder.encode("上海", StandardCharsets.UTF_8))
                .append("&citylimit=true&offset=10&page=1&extensions=base");
        if (hasBias) {
            url.append("&location=").append(biasLng).append(',').append(biasLat)
                    .append("&radius=20000&sortrule=distance");
        }
        JsonNode root = requestJson(url.toString());
        ensureAmapOk(root);
        JsonNode pois = root.path("pois");
        if (!pois.isArray() || pois.isEmpty()) return new SearchOutcome(List.of(), false);
        List<Candidate> candidates = new ArrayList<>();
        for (JsonNode poi : pois) {
            String location = poi.path("location").asText("");
            if (location.isEmpty()) continue;
            double[] latLng;
            try {
                latLng = parseLocation(location);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            if (!withinRange(latLng[0], latLng[1], biasLat, biasLng, hasBias)) continue;
            candidates.add(new Candidate(poi.path("name").asText(keyword), latLng[0], latLng[1],
                    distanceTo(latLng[0], latLng[1], biasLat, biasLng, hasBias)));
        }
        return new SearchOutcome(candidates, true);
    }

    /** 输入提示接口：对校园楼栋等 POI 名称命中率高于 place/text。 */
    private SearchOutcome searchInputTips(String key, String keyword, double biasLat, double biasLng, boolean hasBias) {
        StringBuilder url = new StringBuilder("https://restapi.amap.com/v3/assistant/inputtips?key=").append(key)
                .append("&keywords=").append(URLEncoder.encode(keyword, StandardCharsets.UTF_8))
                .append("&city=").append(URLEncoder.encode("上海", StandardCharsets.UTF_8))
                .append("&citylimit=true");
        if (hasBias) {
            url.append("&location=").append(biasLng).append(',').append(biasLat);
        }
        JsonNode root = requestJson(url.toString());
        ensureAmapOk(root);
        JsonNode tips = root.path("tips");
        if (!tips.isArray() || tips.isEmpty()) return new SearchOutcome(List.of(), false);
        List<Candidate> candidates = new ArrayList<>();
        for (JsonNode item : tips) {
            String location = item.path("location").asText("");
            if (location.isEmpty()) continue;
            double[] latLng;
            try {
                latLng = parseLocation(location);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            if (!withinRange(latLng[0], latLng[1], biasLat, biasLng, hasBias)) continue;
            candidates.add(new Candidate(item.path("name").asText(keyword), latLng[0], latLng[1],
                    distanceTo(latLng[0], latLng[1], biasLat, biasLng, hasBias)));
        }
        return new SearchOutcome(candidates, true);
    }

    /** 结构化地址地理编码兜底，返回离当前定位最近的有效结果。 */
    private Candidate searchGeocode(String key, String keyword, double biasLat, double biasLng, boolean hasBias) {
        String url = "https://restapi.amap.com/v3/geocode/geo?key=" + key
                + "&city=" + URLEncoder.encode("上海", StandardCharsets.UTF_8)
                + "&address=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8);
        JsonNode root = requestJson(url);
        ensureAmapOk(root);
        JsonNode geocodes = root.path("geocodes");
        if (!geocodes.isArray() || geocodes.isEmpty()) return null;
        Candidate best = null;
        for (JsonNode item : geocodes) {
            String location = item.path("location").asText("");
            if (location.isEmpty()) continue;
            double[] latLng;
            try {
                latLng = parseLocation(location);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            if (!withinRange(latLng[0], latLng[1], biasLat, biasLng, hasBias)) continue;
            double distance = distanceTo(latLng[0], latLng[1], biasLat, biasLng, hasBias);
            if (best == null || distance < best.distance()) {
                best = new Candidate(item.path("formatted_address").asText(keyword),
                        latLng[0], latLng[1], distance);
            }
        }
        return best;
    }

    private boolean withinRange(double lat, double lng, double biasLat, double biasLng, boolean hasBias) {
        if (!hasBias) return true;
        Double distance = GeoDistance.haversineMeters(lat, lng, biasLat, biasLng);
        return distance == null || distance <= NEARBY_LIMIT_METERS;
    }

    private double distanceTo(double lat, double lng, double biasLat, double biasLng, boolean hasBias) {
        if (!hasBias) return 0d;
        Double distance = GeoDistance.haversineMeters(lat, lng, biasLat, biasLng);
        return distance == null ? Double.MAX_VALUE : distance;
    }

    /** 高德返回 status!=1 时给出可读提示，避免把限流/配额错误误报为“未找到地点”。 */
    private void ensureAmapOk(JsonNode root) {
        if ("1".equals(root.path("status").asText())) return;
        String info = root.path("info").asText("");
        String infocode = root.path("infocode").asText("");
        if ("10021".equals(infocode) || info.contains("CUQPS")) {
            throw new IllegalArgumentException("地图服务请求过于频繁，请稍后再试");
        }
        if ("10003".equals(infocode) || info.contains("DAILY")) {
            throw new IllegalArgumentException("地图服务今日配额已用尽，请稍后再试");
        }
        if ("30001".equals(infocode) || info.contains("ENGINE_RESPONSE_DATA_ERROR")
                || info.contains("INVALID_PARAMS")) {
            throw new IllegalArgumentException("未找到该地点，请换个关键词或手动选点");
        }
        throw new IllegalArgumentException("地图服务暂时不可用，请稍后再试或手动选点");
    }

    /** 定位或选点后逆地址解析，回填可读地址；失败时前端保留坐标并允许手动修改地址。 */
    @GetMapping("/reverse")
    public Result reverse(@RequestParam BigDecimal lat, @RequestParam BigDecimal lng) {
        if (!GeoDistance.isValid(lat, lng)) throw new IllegalArgumentException("坐标无效，无法解析地址");
        String key = properties.getAmapServiceKey();
        if (key.isEmpty()) throw new IllegalArgumentException("地图逆地址解析未配置，可手动填写地址");
        String location = lng + "," + lat;
        String url = "https://restapi.amap.com/v3/geocode/regeo?key=" + key + "&location=" + location + "&radius=100";
        JsonNode root = requestJson(url);
        ensureAmapOk(root);
        String address = root.path("regeocode").path("formatted_address").asText("");
        return Result.success(Map.of("address", address, "lat", lat, "lng", lng));
    }

    private JsonNode requestJson(String url) {
        try {
            throttleAmap();
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return objectMapper.readTree(response.body());
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("地图服务暂时不可用，可手动选择或填写取餐地址");
        }
    }

    private synchronized void throttleAmap() {
        long now = System.currentTimeMillis();
        long wait = lastAmapCallAt + MIN_AMAP_INTERVAL_MS - now;
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        lastAmapCallAt = System.currentTimeMillis();
    }

    private double[] parseLocation(String location) {
        String[] parts = location.split(",");
        if (parts.length != 2) throw new IllegalArgumentException("地点坐标解析失败，请手动选点");
        try {
            double lng = Double.parseDouble(parts[0].trim());
            double lat = Double.parseDouble(parts[1].trim());
            if (lat < -90 || lat > 90 || lng < -180 || lng > 180) throw new IllegalArgumentException("地点坐标超出有效范围");
            return new double[]{lat, lng};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("地点坐标解析失败，请手动选点");
        }
    }

    // 业务校验失败返回 422，与拼单模块保持一致，避免前端误判为登录失效。
    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException error) {
        return Result.error("422", error.getMessage());
    }
}

package com.project.platform.service;

import java.math.BigDecimal;

/**
 * 经纬度直线距离计算，坐标体系统一为 GCJ-02（火星坐标，与高德/腾讯地图一致）。
 * 这里计算的是两点约直线距离，用于拼单大厅的距离展示与就近排序，不代表步行或骑行路线长度。
 */
public final class GeoDistance {
    private static final double EARTH_RADIUS_METERS = 6371000.0;

    private GeoDistance() {}

    public static boolean isValidLat(BigDecimal lat) {
        return lat != null && lat.doubleValue() >= -90 && lat.doubleValue() <= 90;
    }

    public static boolean isValidLng(BigDecimal lng) {
        return lng != null && lng.doubleValue() >= -180 && lng.doubleValue() <= 180;
    }

    public static boolean isValid(BigDecimal lat, BigDecimal lng) {
        return isValidLat(lat) && isValidLng(lng);
    }

    /**
     * 计算两点直线距离（米）。任一坐标为空或非法时返回 null，由调用方按旧数据无坐标降级处理。
     */
    public static Double haversineMeters(Double lat1, Double lng1, Double lat2, Double lng2) {
        if (lat1 == null || lng1 == null || lat2 == null || lng2 == null) return null;
        if (lat1 < -90 || lat1 > 90 || lat2 < -90 || lat2 > 90) return null;
        if (lng1 < -180 || lng1 > 180 || lng2 < -180 || lng2 > 180) return null;
        double radLat1 = Math.toRadians(lat1);
        double radLat2 = Math.toRadians(lat2);
        double deltaLat = Math.toRadians(lat2 - lat1);
        double deltaLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2)
                + Math.cos(radLat1) * Math.cos(radLat2) * Math.sin(deltaLng / 2) * Math.sin(deltaLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return Math.round(EARTH_RADIUS_METERS * c * 10.0) / 10.0;
    }
}

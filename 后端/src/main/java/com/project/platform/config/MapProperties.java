package com.project.platform.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 地图服务配置。坐标体系统一使用 GCJ-02（火星坐标，与高德、腾讯地图一致）。
 * 密钥只通过环境变量或本机配置注入，不提交进源码仓库。
 */
@Data
@Component
@ConfigurationProperties(prefix = "campus.map")
public class MapProperties {
    /** 地图服务商：amap（高德）。 */
    private String provider = "amap";
    /** 坐标体系标识，前端与文档统一引用。 */
    private String coordinate = "GCJ-02";
    /** H5 前端 JS SDK / 定位用 Key，可空；为空时前端降级为手动选点与地址输入。 */
    private String amapWebKey = "";
    /** 服务端地理编码代理用 Key，仅保存在后端，不返回给前端。 */
    private String amapServiceKey = "";
    /** 无定位时的默认中心纬度，可空。 */
    private BigDecimal defaultLat;
    /** 无定位时的默认中心经度，可空。 */
    private BigDecimal defaultLng;
    /** 是否允许地址搜索/地理编码，关闭后前端只能手动选点或输入地址。 */
    private boolean searchEnabled = true;
}

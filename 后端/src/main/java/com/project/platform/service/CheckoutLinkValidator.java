package com.project.platform.service;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** 仅解析公开 HTTPS 链接，不请求分享地址，避免服务端代访问外部 URL。 */
public final class CheckoutLinkValidator {
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"'`，。；！？、（）【】「」《》“”‘’￥¥]+", Pattern.CASE_INSENSITIVE);
    private CheckoutLinkValidator() {}

    public static String normalize(String text, String platform) {
        List<String> roots = switch (platform) {
            case "meituan" -> List.of("meituan.com", "dpurl.cn");
            case "taobao" -> List.of("ele.me", "taobao.com", "tb.cn");
            default -> throw new IllegalArgumentException("不支持的下单平台");
        };
        return normalizeWithRoots(text, roots, "店铺");
    }

    /** 校验美团、淘宝闪购、京东的外部订单进度链接；只保存规范化后的 HTTPS 地址。 */
    public static String normalizeOrderShareLink(String text) {
        return normalizeWithRoots(text, List.of("meituan.com", "dpurl.cn", "ele.me", "taobao.com", "tb.cn", "jd.com", "3.cn"), "订单进度");
    }

    private static String normalizeWithRoots(String text, List<String> roots, String label) {
        if (text == null || text.isBlank()) return "";
        if (text.length() > 6000) throw new IllegalArgumentException("分享文案过长，请只粘贴" + label + "链接");
        // 分享文案可能带多个网址、HTML 转义或不可见分隔符；不展开短链、不代请求外部地址。
        var matcher = URL.matcher(text.replace("&amp;", "&").replaceAll("[\\u200B-\\u200D\\uFEFF]", "").replace('\u00A0', ' '));
        while (matcher.find()) {
          String candidate = matcher.group().replaceAll("[)\\]}.!,;?]+$", "");
          try {
            URI uri = new URI(candidate);
            String host = uri.getHost();
            boolean http = "http".equalsIgnoreCase(uri.getScheme());
            if (host == null || uri.getRawUserInfo() != null || candidate.contains("\\")
                    || !uri.getRawAuthority().matches("(?i)" + Pattern.quote(host) + "(?::" + (http ? 80 : 443) + ")?")
                    || (uri.getPort() != -1 && uri.getPort() != (http ? 80 : 443))) {
                throw new IllegalArgumentException();
            }
            String domain = host.toLowerCase(Locale.ROOT);
            if (roots.stream().noneMatch(root -> domain.equals(root) || domain.endsWith("." + root))) {
                throw new IllegalArgumentException();
            }
            String normalized = new URI("https://" + domain + (!http && uri.getPort() == 443 ? ":443" : "")
                    + (uri.getRawPath() == null ? "" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())
                    + (uri.getRawFragment() == null ? "" : "#" + uri.getRawFragment())).toASCIIString();
            if (normalized.length() > 2048) throw new IllegalArgumentException();
            return normalized;
          } catch (Exception ignored) {
            // 跳过非本平台的网址，继续查找完整文案中的官方链接。
          }
        }
        throw new IllegalArgumentException("未找到所选平台的有效链接：请粘贴美团、淘宝闪购或京东的官方分享链接；纯口令请使用平台App的复制链接功能");
    }
}

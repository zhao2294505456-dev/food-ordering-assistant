package com.project.platform.service;

import com.project.platform.vo.GroupBillView;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** OCR结果只作可编辑建议，不将未识别字段替换成虚构金额。 */
public final class BillTextParser {
    private static final Pattern MONEY = Pattern.compile("[-−]?\\s*[¥￥]?\\s*(\\d{1,5}(?:[.．]\\d{1,2})?)(?:元)?");
    private static final Pattern ITEM = Pattern.compile("^(.+?)\\s*(?:[¥￥]\\s*\\d{1,5}(?:\\.\\d{1,2})?\\s+)?[¥￥]\\s*(\\d{1,5}(?:\\.\\d{1,2})?)\\s*(?:元)?$");
    private static final Pattern ITEM_DECIMAL = Pattern.compile("^(.+?)\\s+(\\d{1,5}\\.\\d{1,2})\\s*(?:元)?$");
    private static final Pattern PAID = Pattern.compile("(?:实付(?:款)?|实际支付|支付金额|已付款|已支付|付款金额|实收|立即支付|去支付)\\s*[:：]?\\s*[^\\d\\r\\n]{0,4}(\\d{1,5}(?:\\.\\d{1,2})?)");
    private static final Pattern INLINE_QTY = Pattern.compile("[xX×]\\s*(\\d{1,2})\\s*$");
    private static final Pattern STANDALONE_QTY = Pattern.compile("^[xX×]\\s*(\\d{1,2})$");
    private static final Pattern DISCOUNT_PRICE_LINE = Pattern.compile("^(?:优惠后|券后|折后|到手价?|预估到手)?\\s*[¥￥]\\s*(\\d{1,5}(?:\\.\\d{1,2})?)(?:\\s+[¥￥]\\s*\\d{1,5}(?:\\.\\d{1,2})?)*(?:\\s+(?:[-−⊕⊖+]*\\s*)?(\\d{1,2})\\s*[⊕+]?)?$");

    private BillTextParser() {}

    public static GroupBillView.Recognition parse(String text) {
        BigDecimal actual = null, discountTotal = null, discountParts = BigDecimal.ZERO;
        BigDecimal delivery = null, packaging = null;
        List<GroupBillView.OcrItem> items = new ArrayList<>();
        String pendingName = null;
        int pendingQty = 1;
        for (String raw : text.replace('．', '.').split("\\R")) {
            String line = normalizeLine(raw);
            if (line.isEmpty()) continue;
            if (line.matches(".*(订单号|订单编号|手机号|收货地址|联系电话|下单时间|支付时间|预计送达|收货人|请选择收货地址|超\\d+分钟免单|送达起赔|蜂鸟准时达|购卡后|爆涨立减|共\\d+件).*")) {
                pendingName = null; pendingQty = 1; continue;
            }
            if (line.matches(".*(实付|实际支付|支付金额|已付款|已支付|付款金额|实收|立即支付|去支付).*")) {
                var paid = PAID.matcher(line);
                if (paid.find()) { BigDecimal value = safe(paid.group(1)); if (value != null) actual = value; }
                pendingName = null; pendingQty = 1; continue;
            }
            if (line.matches(".*(优惠合计|优惠总额|共优惠).*")) {
                if (!line.matches(".*(合计|总计).*")) discountTotal = lastMoney(line);
                pendingName = null; pendingQty = 1; continue;
            }
            if (line.matches(".*已优惠.*")) {
                pendingName = null; pendingQty = 1; continue;
            }
            if (line.matches(".*(满减|红包|优惠券|共同优惠|店铺优惠|店铺活动|闪购红包|商家券).*")) {
                BigDecimal amount = lastMoney(line);
                if (amount != null) discountParts = discountParts.add(amount);
                pendingName = null; pendingQty = 1; continue;
            }
            if (line.matches(".*(包装费|打包费|餐盒费).*")) { packaging = lastMoney(line); pendingName = null; pendingQty = 1; continue; }
            if (line.matches(".*(配送费|运费).*")) {
                delivery = line.matches(".*(免配送费|免运费).*") ? BigDecimal.ZERO : lastMoney(line);
                pendingName = null; pendingQty = 1; continue;
            }
            if (line.matches(".*(合计|总计|应付|总金额|商品总额|商品金额|商品小计).*")) { pendingName = null; pendingQty = 1; continue; }

            var qtyLine = STANDALONE_QTY.matcher(line);
            if (qtyLine.matches()) {
                int parsedQty = parseQty(qtyLine.group(1));
                if (!items.isEmpty() && pendingName == null) {
                    var last = items.get(items.size() - 1);
                    items.set(items.size() - 1, new GroupBillView.OcrItem(last.name(), last.amount(), parsedQty));
                } else {
                    pendingQty = parsedQty;
                }
                continue;
            }
            // 结算截图里菜品下方的“优惠后 ¥2.53”是按共同优惠分摊后的参考价，避免误当成新菜品。
            if (line.matches("^(?:优惠后|券后|折后)\\s*[¥￥]?\\s*\\d.*")) {
                continue;
            }
            var match = ITEM.matcher(line);
            boolean found = match.matches();
            if (!found) { match = ITEM_DECIMAL.matcher(line); found = match.matches(); }
            if (found && !match.group(1).matches("[\\d\\s.xX×¥￥]+")) {
                String rawName = match.group(1);
                int qty = extractInlineQty(rawName);
                String name = cleanDishName(rawName);
                BigDecimal amount = safe(match.group(2));
                if (!name.isBlank() && amount != null && amount.signum() > 0 && !isZeroOptionName(name)) {
                    items.add(new GroupBillView.OcrItem(name, amount, qty));
                }
                pendingName = null; pendingQty = 1;
            } else if (line.matches("[¥￥]\\s*\\d+(?:\\.\\d{1,2})?(?:元)?") && pendingName != null) {
                BigDecimal amount = lastMoney(line);
                if (amount != null && amount.signum() > 0 && !isZeroOptionName(pendingName)) {
                    items.add(new GroupBillView.OcrItem(pendingName, amount, pendingQty));
                }
                pendingName = null; pendingQty = 1;
            } else if (line.length() <= 80 && !line.matches("[\\d\\s.xX×¥￥]+")) {
                String cleaned = cleanDishName(line);
                if (!cleaned.isBlank() && !isCartOrHeaderNoise(cleaned)) {
                    pendingName = cleaned;
                    pendingQty = extractInlineQty(line);
                }
            }
        }
        List<String> warnings = new ArrayList<>();
        if (actual == null) warnings.add("未识别到明确的实付金额，请根据订单页补充；合计不一定是优惠后的实付。");
        if (items.isEmpty()) warnings.add("未识别到完整餐品，请补充或修正餐品行。");
        if (packaging != null && packaging.signum() > 0) warnings.add("识别到包装费总额 ¥" + packaging.setScale(2, java.math.RoundingMode.HALF_UP) + "，可按人数均摊或按实际餐盒归属调整。");
        warnings.add("商品归属无法从截图判断，请逐项选择购买者；识别结果可能漏项或重复，请核对后发布。");
        return new GroupBillView.Recognition(text, actual, discountTotal == null ? discountParts : discountTotal,
                delivery, packaging, items, warnings);
    }

    /** 选餐购物车截图解析：不强制价格，重点提取已选商品名称与数量。 */
    public static List<GroupBillView.SelectionCandidate> parseSelection(String text) {
        List<String> lines = new ArrayList<>();
        for (String raw : text.replace('．', '.').split("\\R")) {
            String line = normalizeLine(raw);
            if (!line.isEmpty()) lines.add(line);
        }
        int start = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("已选商品") || lines.get(i).matches(".*口袋\\s*1.*")) {
                start = i + 1;
                break;
            }
        }
        List<GroupBillView.SelectionCandidate> items = new ArrayList<>();
        String pendingName = null;
        int pendingQty = 1;
        for (int i = start; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.matches(".*(口袋\\s*[2-9]|勾选后|未选必选品|去结算|选好了|券后约|免配送费|立即支付|合计).*")) {
                break;
            }
            if (isCartOrHeaderNoise(line)) continue;

            var qtyOnly = STANDALONE_QTY.matcher(line);
            if (qtyOnly.matches()) {
                int qty = parseQty(qtyOnly.group(1));
                if (!items.isEmpty() && pendingName == null) {
                    var last = items.get(items.size() - 1);
                    items.set(items.size() - 1, new GroupBillView.SelectionCandidate(last.name(), last.specification(), qty, last.amount()));
                } else {
                    pendingQty = qty;
                }
                continue;
            }
            var priceLine = DISCOUNT_PRICE_LINE.matcher(line);
            if (priceLine.matches() && pendingName != null) {
                BigDecimal amount = safe(priceLine.group(1));
                int qty = priceLine.group(2) != null ? parseQty(priceLine.group(2)) : pendingQty;
                items.add(new GroupBillView.SelectionCandidate(pendingName, "", qty, amount == null ? BigDecimal.ZERO : amount));
                pendingName = null; pendingQty = 1;
                continue;
            }
            if (line.matches(".*(优惠后|券后|折后).*") && pendingName != null) {
                BigDecimal amount = firstMoney(line);
                int qty = extractTrailingQty(line, pendingQty);
                items.add(new GroupBillView.SelectionCandidate(pendingName, "", qty, amount == null ? BigDecimal.ZERO : amount));
                pendingName = null; pendingQty = 1;
                continue;
            }
            var inline = ITEM.matcher(line);
            if (!inline.matches()) inline = ITEM_DECIMAL.matcher(line);
            if (inline.matches() && !inline.group(1).matches("[\\d\\s.xX×¥￥]+")) {
                String name = cleanDishName(inline.group(1));
                BigDecimal amount = safe(inline.group(2));
                if (!name.isBlank() && !isCartOrHeaderNoise(name) && !isZeroOptionName(name)) {
                    items.add(new GroupBillView.SelectionCandidate(name, "", extractInlineQty(inline.group(1)), amount == null ? BigDecimal.ZERO : amount));
                }
                pendingName = null; pendingQty = 1;
                continue;
            }
            if (line.matches("^\\d{1,2}$")) {
                int qty = parseQty(line);
                if (!items.isEmpty() && pendingName == null) {
                    var last = items.get(items.size() - 1);
                    items.set(items.size() - 1, new GroupBillView.SelectionCandidate(last.name(), last.specification(), qty, last.amount()));
                } else {
                    pendingQty = qty;
                }
                continue;
            }
            String cleaned = cleanDishName(line);
            if (cleaned.length() >= 2 && cleaned.length() <= 60 && cleaned.matches(".*[\\p{IsHan}A-Za-z].*")
                    && !cleaned.matches(".*[¥￥].*") && !isCartOrHeaderNoise(cleaned) && !isZeroOptionName(cleaned)) {
                if (pendingName != null && pendingName.length() >= 2) {
                    items.add(new GroupBillView.SelectionCandidate(pendingName, "", pendingQty, BigDecimal.ZERO));
                }
                pendingName = cleaned;
                pendingQty = extractInlineQty(line);
            }
        }
        if (pendingName != null && pendingName.length() >= 2) {
            items.add(new GroupBillView.SelectionCandidate(pendingName, "", pendingQty, BigDecimal.ZERO));
        }
        return items;
    }

    private static String normalizeLine(String raw) {
        return raw.trim().replaceAll("[\\t ]+", " ")
                .replaceAll("^[\\[【(（]?(?:折|特|券|热|爆|惠)[\\]】)）]\\s*", "")
                .replaceAll("^(?:折|特价|折扣)\\s+", "")
                .replaceAll("(?<=\\p{IsHan})\\s+(?=\\p{IsHan})", "");
    }

    private static String cleanDishName(String raw) {
        return raw.replaceAll("^[\\[【(（]?(?:折|特|券|热|爆|惠)[\\]】)）]\\s*", "")
                .replaceAll("^(?:折|特价|折扣)\\s+", "")
                .replaceAll("[\\s#?¥￥]+$", "")
                .replaceAll("\\s*[xX×]\\s*\\d+\\s*$", "")
                .trim();
    }

    private static boolean isZeroOptionName(String name) {
        return name.contains("主食口味") || name.equals("不辣") || name.equals("微辣") || name.equals("中辣");
    }

    private static boolean isCartOrHeaderNoise(String line) {
        return line.matches(".*(省心凑|再买.*再减|凑单|猜你喜欢|外送|自取|专享.*折|返红包|点餐|评价|商家|店铺榜|好友拼单|已选商品|清空|口袋\\s*\\d|闪购|美团|蜂鸟|请选择收货地址|平台赠送).*");
    }

    private static int extractInlineQty(String text) {
        Matcher m = INLINE_QTY.matcher(text.trim());
        return m.find() ? parseQty(m.group(1)) : 1;
    }

    private static int extractTrailingQty(String line, int fallback) {
        Matcher m = Pattern.compile("(?:[xX×]|\\s)(\\d{1,2})\\s*$").matcher(line.trim());
        if (m.find() && !line.trim().endsWith("." + m.group(1))) {
            return parseQty(m.group(1));
        }
        return fallback;
    }

    private static int parseQty(String raw) {
        try {
            int v = Integer.parseInt(raw);
            return (v >= 1 && v <= 99) ? v : 1;
        } catch (NumberFormatException ignored) {
            return 1;
        }
    }

    private static BigDecimal firstMoney(String line) {
        var match = MONEY.matcher(line);
        return match.find() ? safe(match.group(1)) : null;
    }

    private static BigDecimal lastMoney(String line) {
        var match = MONEY.matcher(line);
        BigDecimal result = null;
        while (match.find()) { BigDecimal value = safe(match.group(1)); if (value != null) result = value; }
        return result;
    }

    private static BigDecimal safe(String value) {
        try {
            BigDecimal result = new BigDecimal(value.replace('．', '.'));
            return result.signum() >= 0 && result.compareTo(new BigDecimal("9999.99")) <= 0 ? result : null;
        } catch (NumberFormatException error) { return null; }
    }
}

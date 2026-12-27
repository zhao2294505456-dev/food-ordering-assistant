package com.project.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.platform.vo.GroupBillView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.*;

/** 使用 DeepSeek 多模态视觉能力解析选餐购物车和实付账单截图；未配置或失败时由调用方回退本地 OCR。 */
@Component
public class AssistantVisionClient {
    static final String ENDPOINT = "https://api.deepseek.com/chat/completions";
    private final String key;
    private final String model;
    private final RestTemplate http;
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    public AssistantVisionClient(@Value("${DEEPSEEK_API_KEY:}") String key,
                                 @Value("${DEEPSEEK_MODEL:deepseek-flash}") String model) {
        this(key, model, client());
    }

    AssistantVisionClient(String key, String model, RestTemplate http) {
        this.key = key == null ? "" : key.trim();
        this.model = model == null || model.isBlank() ? "deepseek-flash" : model.trim();
        this.http = http;
    }

    private static RestTemplate client() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(35000);
        return new RestTemplate(factory);
    }

    public boolean configured() {
        return !key.isBlank();
    }

    public Optional<List<GroupBillView.SelectionCandidate>> recognizeSelection(byte[] pngBytes) {
        if (!configured() || pngBytes == null || pngBytes.length == 0) return Optional.empty();
        String prompt = """
            请识别这张外卖选餐或购物车截图中的“已选商品”，只输出 JSON 对象。
            规则：
            1. 只提取用户已经加入购物车/已选中的餐品；完全忽略顶部的“省心凑”“猜你喜欢”“推荐加购”商品、导航栏、按钮和0元口味备注行。
            2. 选餐阶段不需要价格，重点准确提取每件已选餐品的名称（去掉“折”“特价”角标）、口味规格（没有填空字符串）、购买数量（1到99的整数，看右侧加减号中间或×后的数字）。
            3. 格式：{"items":[{"name":"蒜泥粉丝大茄子","specification":"","quantity":1},{"name":"五花肉小串","specification":"","quantity":10}]}。
            4. 如果图中没有已选餐品，返回 {"items":[]}，不要编造。
            """;
        try {
            JsonNode root = callVision(prompt, pngBytes);
            JsonNode arr = root.path("items");
            if (!arr.isArray()) return Optional.empty();
            List<GroupBillView.SelectionCandidate> items = new ArrayList<>();
            for (JsonNode node : arr) {
                String name = text(node.path("name"), 80);
                if (name.isEmpty()) continue;
                String spec = text(node.path("specification"), 120);
                int qty = intRange(node.path("quantity"), 1, 99, 1);
                items.add(new GroupBillView.SelectionCandidate(name, spec, qty, BigDecimal.ZERO));
                if (items.size() >= 100) break;
            }
            return Optional.of(items);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public Optional<GroupBillView.Recognition> recognizeBill(byte[] pngBytes) {
        if (!configured() || pngBytes == null || pngBytes.length == 0) return Optional.empty();
        String prompt = """
            请识别这张美团外卖或淘宝闪购的下单/实付结算截图，只输出 JSON 对象，严格用于拼单分摊核对。
            规则：
            1. items：列出所有收费餐品，每项包含 name（去掉“折”角标）、quantity（1到99的整数，看×后的数字）、amount（该餐品在扣共同优惠券/红包前的实际折后行小计，忽略灰色划线原价；如果图上同时有黑色价格如¥4.1和红色“优惠后”小字如¥2.53，优先填黑色价格4.10并把下方的店铺券+闪购红包/满减合计填进discountAmount，避免重复扣优惠）。忽略0元口味备注行（如“主食口味选择-不辣 ¥0”）。
            2. packagingAmount：打包费/包装费总额（元），没有则填"0.00"。
            3. deliveryFee：配送费实收金额（元），如果标注“免配送费/惊喜免配送费”填"0.00"。
            4. discountAmount：共同优惠总额（元，如店铺活动/券 + 闪购红包 + 满减之和；不要把已优惠总省钱额和单项优惠重复相加），没有填"0.00"。
            5. actualAmount：明确标注的整单实付/立即支付/合计应付金额（元）；如果图中没有明确金额填 null，绝不编造。
            6. 尽量确保 sum(items.amount) + packagingAmount - discountAmount + deliveryFee == actualAmount。
            7. JSON格式示例：
            {"items":[{"name":"招牌羊肉串","quantity":1,"amount":"4.10"},{"name":"五花肉小串","quantity":10,"amount":"10.00"}],"packagingAmount":"2.90","deliveryFee":"0.00","discountAmount":"13.00","actualAmount":"23.80"}
            """;
        try {
            JsonNode root = callVision(prompt, pngBytes);
            JsonNode arr = root.path("items");
            if (!arr.isArray()) return Optional.empty();
            List<GroupBillView.OcrItem> items = new ArrayList<>();
            for (JsonNode node : arr) {
                String name = text(node.path("name"), 80);
                BigDecimal amount = money(node.path("amount"));
                int qty = intRange(node.path("quantity"), 1, 99, 1);
                if (!name.isEmpty() && amount != null && amount.signum() > 0) {
                    items.add(new GroupBillView.OcrItem(name, amount, qty));
                }
                if (items.size() >= 100) break;
            }
            BigDecimal packaging = money(root.path("packagingAmount"));
            BigDecimal delivery = money(root.path("deliveryFee"));
            BigDecimal discount = money(root.path("discountAmount"));
            BigDecimal actual = money(root.path("actualAmount"));
            List<String> warnings = new ArrayList<>();
            warnings.add("已使用 DeepSeek 视觉识别，结果仅供核对；发布前请对照上方实付截图确认金额与归属。");
            if (actual == null) warnings.add("未识别到明确的实付金额，请根据截图补充。");
            if (items.isEmpty()) warnings.add("未识别到完整餐品，请手动补充。");
            return Optional.of(new GroupBillView.Recognition(
                "（已通过 DeepSeek 视觉识别，完整截图见上方“实付订单截图”）",
                actual,
                discount == null ? BigDecimal.ZERO : discount,
                delivery == null ? BigDecimal.ZERO : delivery,
                packaging == null ? BigDecimal.ZERO : packaging,
                items,
                warnings
            ));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public Optional<String> recognizeDeliveryEta(byte[] pngBytes) {
        if (!configured() || pngBytes == null || pngBytes.length == 0) return Optional.empty();
        try {
            JsonNode root = callVision("""
                只识别这张美团订单截图中明确标注的预计送达时刻或时段，输出 JSON {"etaText":"预计送达12:35-12:45"}。
                保留截图中的今天/明天文字。没有明确时刻时 etaText 填空字符串。
                不得用手机状态栏时间、下单时间、预约下单时间、已送达时间推测，不得将“还有18分钟”换算成具体时刻。
                不输出收件人、地址、电话、订单号、骑手信息或其他内容。
                """, pngBytes);
            String value = text(root.path("etaText"), 160);
            return value.isBlank() ? Optional.empty() : Optional.of(value);
        } catch (Exception ignored) { return Optional.empty(); }
    }

    private JsonNode callVision(String prompt, byte[] pngBytes) throws Exception {
        String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngBytes);
        List<Map<String, Object>> userContent = List.of(
            Map.of("type", "text", "text", prompt),
            Map.of("type", "image_url", "image_url", Map.of("url", dataUrl))
        );
        List<Map<String, Object>> messages = List.of(
            Map.of("role", "system", "content", "你是严谨的外卖截图结构化解析助手，只输出合法 JSON 对象，不编造不存在的菜品或金额。"),
            Map.of("role", "user", "content", userContent)
        );
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(key);
        var payload = Map.of(
            "model", model,
            "messages", messages,
            "response_format", Map.of("type", "json_object"),
            "max_tokens", 1200,
            "thinking", Map.of("type", "disabled"),
            "stream", false
        );
        JsonNode response = http.postForObject(ENDPOINT, new HttpEntity<>(payload, headers), JsonNode.class);
        if (response == null) throw new IllegalStateException("空响应");
        JsonNode choice = response.path("choices").path(0);
        if (!"stop".equals(choice.path("finish_reason").asText())) throw new IllegalStateException("响应不完整");
        String content = choice.path("message").path("content").asText();
        if (content == null || content.isBlank() || content.length() > 8000) throw new IllegalStateException("响应无效");
        JsonNode parsed = json.readTree(content);
        if (parsed == null || !parsed.isObject()) throw new IllegalStateException("JSON格式无效");
        return parsed;
    }

    private String text(JsonNode node, int max) {
        if (node == null || node.isNull() || node.isMissingNode() || !node.isTextual()) return "";
        String value = node.asText().trim().replaceAll("[\\r\\n]+", " ");
        return value.length() > max ? value.substring(0, max) : value;
    }

    private int intRange(JsonNode node, int min, int max, int fallback) {
        if (node == null || node.isNull() || node.isMissingNode()) return fallback;
        try {
            int v = node.isNumber() ? node.asInt() : Integer.parseInt(node.asText().trim());
            return (v >= min && v <= max) ? v : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private BigDecimal money(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (!node.isTextual() && !node.isNumber()) return null;
        String raw = node.asText().trim().replaceAll("^[¥￥]", "");
        if (raw.isEmpty()) return null;
        if (!raw.matches("\\d{1,4}(\\.\\d{1,2})?")) return null;
        BigDecimal value = new BigDecimal(raw);
        return value.signum() >= 0 && value.compareTo(new BigDecimal("9999.99")) <= 0 ? value : null;
    }
}

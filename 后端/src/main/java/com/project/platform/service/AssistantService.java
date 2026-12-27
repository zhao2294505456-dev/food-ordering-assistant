package com.project.platform.service;

import com.project.platform.dto.AssistantRequest;
import com.project.platform.mapper.AssistantMapper;
import com.project.platform.mapper.GroupOrderMapper;
import com.project.platform.vo.AssistantView;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

@Service
public class AssistantService {
    private final AssistantMapper mapper;
    private final GroupOrderMapper groups;
    private final GroupOrderService orders;
    private final AssistantModelClient model;
    private final LongSupplier clock;
    private final Map<Integer, long[]> usage = new HashMap<>();
    private final Semaphore slots = new Semaphore(4);
    private static final Pattern GAP = Pattern.compile(
        "(?:还差|还缺|差|缺)\\s*(?:[¥￥]\\s*(\\d{1,4}(?:\\.\\d{1,2})?)(?![\\d.])\\s*(?:元|块)?|(\\d{1,4}(?:\\.\\d{1,2})?)(?![\\d.个人位份单家次分秒小时天栋号楼米公步年月日])\\s*(?:元|块)?)");
    private static final Pattern CLEAR_GAP = Pattern.compile("(不限金额|取消缺口|去掉缺口|清空缺口|不管差多少|不要金额限制)");

    @Autowired
    public AssistantService(AssistantMapper mapper, GroupOrderMapper groups,
                            GroupOrderService orders, AssistantModelClient model) {
        this(mapper, groups, orders, model, System::currentTimeMillis);
    }

    AssistantService(AssistantMapper mapper, GroupOrderMapper groups,
                     GroupOrderService orders, AssistantModelClient model, LongSupplier clock) {
        this.mapper = mapper; this.groups = groups; this.orders = orders; this.model = model; this.clock = clock;
    }

    public AssistantView.Reply chat(Integer userId, AssistantRequest.Chat request) {
        if (request == null) throw new IllegalArgumentException("请填写问题");
        String message = field(request.message(), 1000, "问题");
        if (message.isEmpty()) throw new IllegalArgumentException("请填写问题");
        String shop = field(request.shopName(), 80, "店名");
        String pickup = field(request.pickupPoint(), 120, "取餐点");
        String groupId = field(request.groupId(), 36, "拼单编号");
        if (request.history() != null) {
            if (request.history().size() > 6) throw new IllegalArgumentException("对话上下文过长");
            for (var turn : request.history()) {
                if (turn == null || !Set.of("user", "assistant").contains(turn.role() == null ? "" : turn.role())
                    || field(turn.content(), 1000, "对话").isEmpty()) throw new IllegalArgumentException("对话格式无效");
            }
        }
        Integer gap = request.gapCents();
        if (gap != null && (gap < 1 || gap > 999999)) throw new IllegalArgumentException("缺口需为1至999999整数分");
        String status = "";
        if (!groupId.isEmpty()) {
            // 在模型调用前校验成员权限；不发送成员、清单、账单、二维码或举报。
            var detail = orders.detail(groupId, userId);
            shop = detail.order().getShopName(); pickup = detail.order().getPickupPoint();
            status = detail.order().getStatus();
        }
        throttle(userId);
        boolean ai = false;
        boolean modelSetGap = false;
        boolean clearedGap = CLEAR_GAP.matcher(message).find();
        if (clearedGap) gap = null;
        String answer = "";
        String notice = model.configured() ? "" : "DeepSeek尚未配置，当前使用基础筛选。可在下方填写店名、取餐点和缺口。";
        boolean recommend = message.matches("(?s).*(搭子|找拼单|附近|还差|还缺|缺|凑单|推荐|帮我找).*");
        if (model.configured()) {
            if (!slots.tryAcquire()) throw new IllegalArgumentException("凑凑正忙，请稍后再试");
            try {
                var intent = model.interpret(request, shop, pickup, gap, status);
                recommend = intent.recommend(); ai = true;
                answer = intent.answer();
                if (groupId.isEmpty() && !intent.shopName().isEmpty()) shop = intent.shopName();
                if (groupId.isEmpty() && !intent.pickupPoint().isEmpty()) pickup = intent.pickupPoint();
                if (intent.clearGap()) {
                    gap = null; clearedGap = true;
                } else if (intent.gapCents() != null) {
                    gap = intent.gapCents(); modelSetGap = true;
                }
            } catch (IllegalStateException error) {
                notice = "DeepSeek暂时不可用，已切换基础筛选。请在下方核对条件后重试。";
            } finally { slots.release(); }
        }
        if (!clearedGap && !modelSetGap) {
            Integer parsed = extractGap(message);
            if (parsed != null) gap = parsed;
        }
        String mode = ai ? "DEEPSEEK" : "BASIC";
        if (!recommend) return reply(ai && !answer.isBlank() ? answer : help(status, message), mode, notice, shop, pickup, gap, List.of());
        if (!status.isEmpty() && !"OPEN".equals(status)) {
            return reply("这单已锁定或结束，不能继续招募。" + help(status, "") + "如需为其他门店找搭子，请返回拼单大厅打开凑凑。",
                mode, notice, shop, pickup, gap, List.of());
        }
        if (shop.isEmpty() && pickup.isEmpty()) {
            return reply("先告诉我具体门店和共同取餐点吧。填写下方条件后，我会在仍可加入的帖子里找一到两个搭子。当前没有定位数据，请填写取餐点名称。",
                mode, notice, shop, pickup, gap, List.of());
        }
        if (shop.isEmpty()) {
            return reply("已记下取餐点「" + pickup + "」，再告诉我具体门店名称（精确到分店）就能帮你找搭子啦。",
                mode, notice, shop, pickup, gap, List.of());
        }
        if (pickup.isEmpty()) {
            return reply("已记下门店「" + shop + "」，再告诉我共同取餐点就能帮你找搭子啦。当前没有定位数据，请直接填写取餐点名称。",
                mode, notice, shop, pickup, gap, List.of());
        }
        var candidates = mapper.candidates(userId, shop, pickup, gap == null ? 0 : gap);
        String text = candidates.isEmpty()
            ? "暂时没有「" + shop + " · " + pickup + "」仍在招募且可加入的其他帖子。可以核对店名和取餐点是否与大厅一致，或回大厅发布需求。"
            : "找到" + candidates.size() + "个「" + shop + " · " + pickup + "」的候选拼单。请先核对具体分店、平台与用餐时间，再和发起人商量。";
        if (gap != null) text += "你填写的缺口是¥" + yuan(gap) + "。公开参考金额只是凑单意向，是否达到起送门槛需在外部平台核对。";
        else text += "还差多少钱也可以告诉我，我会优先推荐公开金额能补足缺口的帖子。";
        return reply(text, mode, notice, shop, pickup, gap, candidates);
    }

    public AssistantView.Offer offer(String id, Integer userId) {
        var detail = orders.detail(id, userId);
        if (!detail.order().getOwnerId().equals(userId)) throw new IllegalArgumentException("仅发起人可以管理推荐金额");
        var offer = mapper.offer(id);
        return offer == null ? new AssistantView.Offer(null, false, 0) : offer;
    }

    @Transactional
    public AssistantView.Offer saveOffer(String id, Integer userId, AssistantRequest.Offer request) {
        var group = groups.lock(id);
        if (group == null || !group.getOwnerId().equals(userId)) throw new IllegalArgumentException("仅发起人可以管理推荐金额");
        if (request == null) throw new IllegalArgumentException("请填写推荐设置");
        if (request.enabled() && (!"OPEN".equals(group.getStatus())
            || (group.getDeadline() != null && !group.getDeadline().isAfter(LocalDateTime.now())))) {
            throw new IllegalArgumentException("仅未截止且招募中的拼单可以公开参考金额");
        }
        var previous = mapper.offer(id);
        if (request.version() != (previous == null ? 0 : previous.version())) throw new IllegalArgumentException("推荐设置已更新，请刷新后重试");
        Integer cents = null;
        if (request.enabled()) {
            var value = request.amount();
            if (value == null || value.signum() <= 0 || value.compareTo(new BigDecimal("9999.99")) > 0
                || value.stripTrailingZeros().scale() > 2) throw new IllegalArgumentException("参考金额需为0.01至9999.99元，最多两位小数");
            cents = value.movePointRight(2).intValueExact();
        }
        mapper.saveOffer(id, cents, request.enabled());
        return mapper.offer(id);
    }

    private synchronized void throttle(Integer userId) {
        long now = clock.getAsLong();
        usage.entrySet().removeIf(entry -> now - entry.getValue()[0] >= 60000);
        if (!usage.containsKey(userId) && usage.size() >= 10000) throw new IllegalArgumentException("凑凑正忙，请稍后再试");
        long[] count = usage.computeIfAbsent(userId, ignored -> new long[]{now, 0});
        if (++count[1] > 8) throw new IllegalArgumentException("每分钟最多询问8次，请稍后再试");
    }

    private Integer extractGap(String message) {
        var matcher = GAP.matcher(message);
        if (!matcher.find()) return null;
        String raw = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
        int cents = new BigDecimal(raw).movePointRight(2).intValueExact();
        return cents >= 1 && cents <= 999999 ? cents : null;
    }

    private String help(String status, String message) {
        if (message.contains("骑手") || message.contains("配送") || message.contains("到哪") || message.contains("多久到")) {
            return "骑手实时位置和送达时间请通过本单的「外卖订单进度链接」去美团或淘宝闪购查看。本站没有外部骑手同步。";
        }
        return switch (status) {
            case "OPEN" -> "先去美团或淘宝闪购选餐，再回本单提交餐品。至少两人参与后，由发起人确认清单、锁定并在外部平台统一下单。";
            case "READY" -> "清单已锁定，由发起人在外部平台统一下单，回来上传实付截图并核对、发布分摊账单。";
            case "ORDERED" -> "进入分摊账单核对应付；全员确认后，成员在外部补款并登记，发起人逐笔核对收款，最后由发起人确认结束。已核对收款不等于拼单已结束。";
            case "COMPLETED" -> "发起人已确认结束。可查看历史清单、分摊和对账记录。";
            default -> "我可以按门店、取餐点和金额缺口帮你找搭子。加入拼单后，各自在外部平台选餐并回本站提交清单；发起人统一下单、发布分摊，成员补款并登记，发起人核对后最终结束。";
        };
    }

    private String field(String value, int max, String label) {
        String result = value == null ? "" : value.trim();
        if (result.length() > max) throw new IllegalArgumentException(label + "过长");
        return result;
    }
    private String yuan(int cents) { return BigDecimal.valueOf(cents, 2).toPlainString(); }
    private AssistantView.Reply reply(String text, String mode, String notice, String shop, String pickup,
                                      Integer gap, List<AssistantView.Candidate> candidates) {
        return new AssistantView.Reply(text, mode, notice, shop, pickup, gap, candidates);
    }
}

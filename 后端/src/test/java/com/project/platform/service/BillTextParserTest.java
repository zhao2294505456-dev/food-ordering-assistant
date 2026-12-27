package com.project.platform.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class BillTextParserTest {
    @Test void extractsReceiptInsteadOfTreatingOrderNumberAsMoney() {
        var result = BillTextParser.parse("订单号 202612010044\n牛肉饭 ×1 ￥30.00\n鸡肉饭 ×1 ￥20.00\n满减优惠 -10.00\n配送费 ￥4.00\n包装费 ￥0.00\n实付 ￥44.00");
        assertEquals(new BigDecimal("44.00"), result.actualAmount());
        assertEquals(new BigDecimal("10.00"), result.discountAmount());
        assertEquals(2, result.items().size());
        assertEquals("牛肉饭", result.items().get(0).name());
    }
    @Test void aggregateDiscountDoesNotDoubleCountItsParts() {
        var result = BillTextParser.parse("店铺优惠 -8.00\n红包 -2.00\n优惠合计 ￥10.00\n实付 ￥44.00");
        assertEquals(new BigDecimal("10.00"), result.discountAmount());
    }
    @Test void missingFieldsStayMissingAndTotalIsNotClaimedAsPaid() {
        var result = BillTextParser.parse("合计 ￥50.00\n订单编号 123456789012345");
        assertNull(result.actualAmount());
        assertNull(result.deliveryFee());
        assertTrue(result.items().isEmpty());
        assertFalse(result.warnings().isEmpty());
    }
    @Test void handlesSpacedChineseAndDoesNotConfuseSavingsWithPaidAmount() {
        var result = BillTextParser.parse("牛 肉 饭 # 30.00\n实 付 #44.00 共优惠10.00");
        assertEquals("牛肉饭", result.items().get(0).name());
        assertEquals(new BigDecimal("44.00"), result.actualAmount());
    }

    @Test void parsesTaobaoFlashSaleCheckoutReceiptWithQuantitiesAndDiscounts() {
        String text = """
            请选择收货地址
            折 招牌羊肉串 ¥8 ¥4.1
            × 1
            优惠后 ¥2.53
            折 五花肉小串 ¥15.8 ¥10
            × 10
            优惠后 ¥6.16
            折 蒜泥粉丝大茄子 ¥21.11 ¥19.8
            × 1
            优惠后 ¥12.21
            主食口味选择-不辣 ¥0
            打包费 ¥2.9
            配送费 ¥4.5 惊喜免配送费
            店铺活动/券 加群可再领2元 -¥2
            闪购红包 购卡红包再减5.2元 -¥11
            合计 已优惠 ¥28.51 ¥23.8
            立即支付 ¥23.8
            """;
        var result = BillTextParser.parse(text);
        assertEquals(3, result.items().size());
        assertEquals("招牌羊肉串", result.items().get(0).name());
        assertEquals(1, result.items().get(0).quantity());
        assertEquals(new BigDecimal("4.1"), result.items().get(0).amount());
        assertEquals("五花肉小串", result.items().get(1).name());
        assertEquals(10, result.items().get(1).quantity());
        assertEquals(new BigDecimal("10"), result.items().get(1).amount());
        assertEquals("蒜泥粉丝大茄子", result.items().get(2).name());
        assertEquals(new BigDecimal("19.8"), result.items().get(2).amount());
        assertEquals(new BigDecimal("2.9"), result.packagingAmount());
        assertEquals(BigDecimal.ZERO, result.deliveryFee());
        assertEquals(new BigDecimal("13"), result.discountAmount());
        assertEquals(new BigDecimal("23.8"), result.actualAmount());
    }

    @Test void parsesTaobaoCartSelectionIgnoringPromoRecommendations() {
        String cart = """
            省心凑 再买0.2，再减5
            炭烤蒜苗
            ¥2.50
            第四宗师土豆片
            ¥2.50
            已选商品
            口袋1
            折 蒜泥粉丝大茄子
            优惠后 ¥11.04 ¥21.11 1
            折 五花肉小串
            优惠后 ¥5.57 ¥15.8 10
            折 招牌羊肉串
            优惠后 ¥2.29 ¥8 1
            口袋2
            未选必选品
            """;
        var items = BillTextParser.parseSelection(cart);
        assertEquals(3, items.size());
        assertEquals("蒜泥粉丝大茄子", items.get(0).name());
        assertEquals(1, items.get(0).quantity());
        assertEquals("五花肉小串", items.get(1).name());
        assertEquals(10, items.get(1).quantity());
        assertEquals("招牌羊肉串", items.get(2).name());
        assertEquals(1, items.get(2).quantity());
    }
}

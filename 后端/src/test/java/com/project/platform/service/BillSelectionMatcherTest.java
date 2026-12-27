package com.project.platform.service;

import com.project.platform.entity.GroupSelection;
import com.project.platform.vo.GroupBillView;
import com.project.platform.vo.GroupOrderView;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BillSelectionMatcherTest {
    GroupSelection item(String id, int user, String name, String spec, int quantity, String price) {
        var row = new GroupSelection(); row.setId(id); row.setUserId(user); row.setName(name); row.setSpecification(spec); row.setQuantity(quantity); row.setUnitPrice(new BigDecimal(price)); return row;
    }
    GroupBillView.Recognition receipt(String text) { return BillTextParser.parse(text); }
    @Test void sharedSameVariantSplitsActualLineByQuantityWithExactCentTotal() {
        var result = BillSelectionMatcher.attach(receipt("牛肉饭 ￥60.01\n实付 ￥60.01"), List.of(
                item("a", 1, "牛肉饭", "微辣", 1, "20"), item("b", 2, "牛肉饭", "微辣", 2, "20.00")));
        assertEquals(2, result.assignedItems().size());
        assertEquals(new BigDecimal("20.00"), result.assignedItems().get(0).amount());
        assertEquals(new BigDecimal("40.01"), result.assignedItems().get(1).amount());
        assertEquals(2, result.assignedItems().get(1).userId());
    }
    @Test void differentVariantsOrReferencePricesRemainUnassigned() {
        for (var other : List.of(item("b", 2, "牛肉饭", "大份", 1, "20"), item("b", 2, "牛肉饭", "微辣", 1, "25"))) {
            var result = BillSelectionMatcher.attach(receipt("牛肉饭 ￥40.00"), List.of(item("a", 1, "牛肉饭", "微辣", 1, "20"), other));
            assertEquals(1, result.assignedItems().size()); assertNull(result.assignedItems().get(0).userId());
        }
    }
    @Test void duplicateRecognizedNamesAreNotAssignedTwice() {
        var result = BillSelectionMatcher.attach(receipt("牛肉饭 ￥20.00\n牛肉饭 ￥20.00"), List.of(item("a", 1, "牛肉饭", "", 1, "20")));
        assertEquals(2, result.assignedItems().size()); assertTrue(result.assignedItems().stream().allMatch(row -> row.userId() == null));
    }
    @Test void unknownFoodRemainsVisibleAndUnassigned() {
        var result = BillSelectionMatcher.attach(receipt("牛肉饭 ￥20.00\n鸡肉饭 ￥10.00"), List.of(item("a", 1, "牛肉饭", "", 1, "20")));
        assertEquals(1, result.assignedItems().get(0).userId()); assertNull(result.assignedItems().get(1).userId());
        assertTrue(result.warnings().stream().anyMatch(value -> value.contains("未匹配")));
    }

    @Test void eliminatesRemainingQuantityForOwnerWhenTwoPartnersEachPickedOneOfThree() {
        var members = List.of(
            new GroupOrderView.Member(1, "发起人A", null),
            new GroupOrderView.Member(2, "搭子B", null),
            new GroupOrderView.Member(3, "搭子C", null)
        );
        var recognized = new GroupBillView.Recognition("", new BigDecimal("10.00"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            List.of(new GroupBillView.OcrItem("招牌羊肉串", new BigDecimal("10.00"), 3)), List.of());
        var result = BillSelectionMatcher.attach(recognized, List.of(
            item("b1", 2, "招牌羊肉串", "", 1, "0"),
            item("c1", 3, "招牌羊肉串", "", 1, "0")
        ), members, 1);

        assertEquals(3, result.assignedItems().size());
        assertEquals(2, result.assignedItems().get(0).userId());
        assertEquals(3, result.assignedItems().get(1).userId());
        assertEquals(1, result.assignedItems().get(2).userId());
        BigDecimal sum = result.assignedItems().stream().map(GroupBillView.AssignedItem::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(new BigDecimal("10.00"), sum);
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("排除法")));
    }

    @Test void eliminatesUnmatchedDishesInTwoPersonOrderAndDoesNotGuessWhenAmbiguous() {
        var twoMembers = List.of(new GroupOrderView.Member(1, "发起人A", null), new GroupOrderView.Member(2, "搭子B", null));
        var recognized = new GroupBillView.Recognition("", new BigDecimal("23.80"), new BigDecimal("13.00"), BigDecimal.ZERO, new BigDecimal("2.90"),
            List.of(
                new GroupBillView.OcrItem("招牌羊肉串", new BigDecimal("4.10"), 1),
                new GroupBillView.OcrItem("五花肉小串", new BigDecimal("10.00"), 10),
                new GroupBillView.OcrItem("蒜泥粉丝大茄子", new BigDecimal("19.80"), 1)
            ), List.of());
        var twoResult = BillSelectionMatcher.attach(recognized, List.of(item("b1", 2, "招牌羊肉串", "", 1, "0")), twoMembers, 1);
        assertEquals(2, twoResult.assignedItems().get(0).userId());
        assertEquals(1, twoResult.assignedItems().get(1).userId());
        assertEquals(1, twoResult.assignedItems().get(2).userId());

        // 三人拼单且有两人未提交选餐时，不瞎猜归属
        var threeMembers = List.of(
            new GroupOrderView.Member(1, "A", null),
            new GroupOrderView.Member(2, "B", null),
            new GroupOrderView.Member(3, "C", null)
        );
        var ambiguous = BillSelectionMatcher.attach(recognized, List.of(item("b1", 2, "招牌羊肉串", "", 1, "0")), threeMembers, 1);
        assertEquals(2, ambiguous.assignedItems().get(0).userId());
        assertNull(ambiguous.assignedItems().get(1).userId());
        assertNull(ambiguous.assignedItems().get(2).userId());
    }
}

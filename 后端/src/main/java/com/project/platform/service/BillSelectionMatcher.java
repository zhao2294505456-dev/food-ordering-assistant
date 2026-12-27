package com.project.platform.service;

import com.project.platform.entity.GroupSelection;
import com.project.platform.vo.GroupBillView;
import com.project.platform.vo.GroupOrderView;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 依据共同选餐记录关联账单餐品归属，并支持在可唯一排除时用“排除法”自动补全剩余餐品或剩余份数的归属；
 * 无法唯一确定或存在重名/规格差异时留给下单人核对。
 */
public final class BillSelectionMatcher {
    private BillSelectionMatcher() {}

    public static GroupBillView.Recognition attach(GroupBillView.Recognition result, List<GroupSelection> selections) {
        return attach(result, selections, List.of(), null);
    }

    public static GroupBillView.Recognition attach(GroupBillView.Recognition result,
                                                   List<GroupSelection> selections,
                                                   List<GroupOrderView.Member> members,
                                                   Integer ownerId) {
        Map<String, List<GroupSelection>> candidates = selections.stream().collect(Collectors.groupingBy(item -> key(item.getName())));
        Map<String, Long> counts = result.items().stream().collect(Collectors.groupingBy(item -> key(item.name()), Collectors.counting()));
        List<Integer> memberIds = members == null ? List.of() : members.stream()
                .map(GroupOrderView.Member::userId).filter(Objects::nonNull).distinct().sorted().toList();
        Set<Integer> submittedUsers = selections.stream().map(GroupSelection::getUserId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<Integer> unsubmitted = memberIds.stream().filter(uid -> !submittedUsers.contains(uid)).toList();
        // 仅当本单恰好只有 1 位成员未提交选餐（常见如发起人未填、搭子都填了）时，才可作为整单排除法的唯一归属对象。
        Integer soleUnsubmitted = (!selections.isEmpty() && unsubmitted.size() == 1) ? unsubmitted.get(0) : null;

        List<GroupBillView.AssignedItem> assigned = new ArrayList<>();
        int matched = 0;
        int eliminated = 0;
        for (var line : result.items()) {
            int receiptQty = Math.max(1, line.quantity());
            List<GroupSelection> rows = candidates.getOrDefault(key(line.name()), List.of()).stream()
                    .sorted(Comparator.comparing(GroupSelection::getUserId).thenComparing(GroupSelection::getId)).toList();
            if (rows.isEmpty()) {
                if (soleUnsubmitted != null) {
                    assigned.add(new GroupBillView.AssignedItem(trimLabel(line.name()), line.amount(), soleUnsubmitted));
                    eliminated++;
                } else {
                    assigned.add(new GroupBillView.AssignedItem(line.name(), line.amount(), null));
                }
                continue;
            }
            boolean oneOwner = rows.stream().map(GroupSelection::getUserId).distinct().count() == 1;
            boolean sameSpec = rows.stream().map(item -> key(item.getSpecification())).distinct().count() == 1;
            boolean allZeroPrice = rows.stream().allMatch(item -> item.getUnitPrice() == null || item.getUnitPrice().signum() == 0);
            boolean samePrice = allZeroPrice || rows.stream().map(item -> item.getUnitPrice().stripTrailingZeros()).distinct().count() == 1;
            boolean sameVariant = sameSpec && samePrice;
            if (counts.get(key(line.name())) != 1 || (!oneOwner && !sameVariant)) {
                assigned.add(new GroupBillView.AssignedItem(line.name(), line.amount(), null));
                continue;
            }
            int selectedQty = rows.stream().mapToInt(GroupSelection::getQuantity).sum();
            long totalCents = BillCalculator.cents(line.amount(), "识别餐品金额");
            if (!memberIds.isEmpty() && receiptQty > selectedQty) {
                int remQty = receiptQty - selectedQty;
                Set<Integer> rowUsers = rows.stream().map(GroupSelection::getUserId).collect(Collectors.toSet());
                List<Integer> notInDish = memberIds.stream().filter(uid -> !rowUsers.contains(uid)).toList();
                Integer remOwner = null;
                if (soleUnsubmitted != null && !rowUsers.contains(soleUnsubmitted)) {
                    remOwner = soleUnsubmitted;
                } else if (notInDish.size() == 1) {
                    remOwner = notInDish.get(0);
                }
                long[] weights = new long[rows.size() + 1];
                for (int i = 0; i < rows.size(); i++) weights[i] = rows.get(i).getQuantity();
                weights[rows.size()] = remQty;
                long[] amounts = BillCalculator.allocate(totalCents, weights);
                for (int i = 0; i < rows.size(); i++) {
                    var item = rows.get(i);
                    String label = item.getName() + (item.getSpecification().isBlank() ? "" : "（" + item.getSpecification() + "）");
                    assigned.add(new GroupBillView.AssignedItem(trimLabel(label), BillCalculator.money(amounts[i]), item.getUserId()));
                }
                String remSuffix = remOwner != null ? "（余下" + remQty + "份·排除法）" : "（余下" + remQty + "份·待分配）";
                assigned.add(new GroupBillView.AssignedItem(trimLabel(line.name() + remSuffix), BillCalculator.money(amounts[rows.size()]), remOwner));
                if (remOwner != null) eliminated++;
                matched++;
            } else {
                long[] weights = rows.stream().mapToLong(GroupSelection::getQuantity).toArray();
                long[] amounts = BillCalculator.allocate(totalCents, weights);
                for (int i = 0; i < rows.size(); i++) {
                    var item = rows.get(i);
                    String label = item.getName() + (item.getSpecification().isBlank() ? "" : "（" + item.getSpecification() + "）");
                    assigned.add(new GroupBillView.AssignedItem(trimLabel(label), BillCalculator.money(amounts[i]), item.getUserId()));
                }
                matched++;
            }
        }
        List<String> warnings = new ArrayList<>(result.warnings());
        if (!selections.isEmpty()) {
            warnings.removeIf(value -> value.startsWith("商品归属无法"));
            warnings.add("已依据共同清单关联" + matched + "种餐品；同款餐品按各自数量分配实际金额，请核对实际份数和金额。");
            if (eliminated > 0) {
                warnings.add("已按排除法自动为余下" + eliminated + "项餐品或份数预填归属，发布前请核对。");
            }
            if (assigned.stream().anyMatch(item -> item.userId() == null)) {
                warnings.add("部分餐品存在重名、规格差异或未匹配，请选择购买者；多人共有的一行可拆成多行分配。");
            }
            if (matched < candidates.size()) {
                warnings.add("共同清单中有餐品未与截图对应，请检查截图是否完整、餐品是否缺货或改名，必要时补充账单行。");
            }
        }
        return new GroupBillView.Recognition(result.text(), result.actualAmount(), result.discountAmount(),
                result.deliveryFee(), result.packagingAmount(), result.items(), warnings, assigned);
    }

    private static String trimLabel(String label) {
        return label.length() > 80 ? label.substring(0, 80) : label;
    }

    private static String key(String value) {
        if (value == null) return "";
        return value.replaceAll("^[\\[【(（]?(?:折|特|券|热|爆|惠)[\\]】)）]\\s*", "")
                .replaceAll("^(?:折|特价|折扣)\\s+", "")
                .replaceAll("[\\s（）()·\\[\\]【】]", "")
                .toLowerCase(Locale.ROOT);
    }
}

package com.smartdrone.application.dispatch;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Ghép các đơn cùng tuyến (cùng trạm gửi và trạm nhận) vào chung một chuyến drone sao cho tổng khối lượng
 * không vượt tải tối đa. Hàm thuần (không đọc DB) nên test được.
 *
 * Quy tắc:
 *  - Xếp theo First-Fit Decreasing: đơn nặng trước, mỗi đơn vào chuyến đầu tiên còn đủ chỗ.
 *  - Một chuyến "đến hạn" (khởi hành được) khi có đơn đã chờ đủ cửa sổ, có đơn bị ép đi ngay (đơn gấp),
 *    hoặc chuyến đã đầy tải. Chuyến chưa đến hạn thì giữ lại để chờ thêm đơn.
 *  - Đơn đến hạn kéo theo các đơn còn lại cùng chuyến, kể cả đơn chưa chờ đủ.
 *  - Đơn nặng hơn tải tối đa (hoặc chưa biết khối lượng) đi riêng một chuyến, không ghép.
 */
public final class BatchPlanner {
    private BatchPlanner() { }

    /** Một đơn chờ ghép. weightGrams null = chưa biết khối lượng (không ghép với ai). */
    public record Load(UUID orderId, Integer weightGrams, Instant readySince) { }

    /** Một chuyến: các đơn trong chuyến và khối lượng tổng; due = có thể khởi hành ngay. */
    public record Flight(List<Load> loads, int totalGrams, boolean due) { }

    /** Xếp các đơn cùng tuyến thành các chuyến không vượt tải tối đa và đánh dấu chuyến nào đã đến lúc khởi hành. */
    public static List<Flight> pack(List<Load> loads, int maxPayloadGrams, Duration window, Instant now,
            Set<UUID> forceDue) {
        var bins = new ArrayList<List<Load>>();
        var totals = new ArrayList<Integer>();
        var sorted = loads.stream()
                .sorted(Comparator.comparing((Load l) -> l.weightGrams() == null ? Integer.MAX_VALUE : l.weightGrams())
                        .reversed().thenComparing(Load::readySince).thenComparing(Load::orderId))
                .toList();
        for (Load load : sorted) {
            if (load.weightGrams() == null || load.weightGrams() >= maxPayloadGrams) {
                bins.add(new ArrayList<>(List.of(load)));
                totals.add(load.weightGrams() == null ? maxPayloadGrams : load.weightGrams());
                continue;
            }
            int target = -1;
            for (int i = 0; i < bins.size(); i++) {
                boolean solo = bins.get(i).size() == 1 && bins.get(i).getFirst().weightGrams() == null;
                if (!solo && totals.get(i) + load.weightGrams() <= maxPayloadGrams) { target = i; break; }
            }
            if (target < 0) {
                bins.add(new ArrayList<>(List.of(load)));
                totals.add(load.weightGrams());
            } else {
                bins.get(target).add(load);
                totals.set(target, totals.get(target) + load.weightGrams());
            }
        }
        var flights = new ArrayList<Flight>();
        for (int i = 0; i < bins.size(); i++) {
            var members = bins.get(i).stream().sorted(Comparator.comparing(Load::readySince)).toList();
            boolean full = totals.get(i) >= maxPayloadGrams;
            boolean due = full || members.stream().anyMatch(l -> forceDue.contains(l.orderId())
                    || !l.readySince().plus(window).isAfter(now));
            flights.add(new Flight(members, totals.get(i), due));
        }
        // Chuyến có đơn chờ lâu nhất đi trước: ổn định và công bằng khi thiếu drone.
        flights.sort(Comparator.comparing((Flight f) -> f.loads().getFirst().readySince())
                .thenComparing(f -> f.loads().getFirst().orderId()));
        return flights;
    }
}

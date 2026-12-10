package com.smartdrone.application.advice;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** Quy tắc chọn khung giờ và xếp hạng phương án. Không đụng DB nên dễ test. */
public final class DispatchAdvicePlanner {

    /** Vận tốc đi đường bộ giả định (km/h), chưa hiệu chuẩn bằng dữ liệu thật. */
    public static final double GROUND_SPEED_KMH = 20;

    /** Hai phương án lệch nhau ít hơn ngần này coi như giao cùng lúc. */
    public static final Duration SAME_TIME = Duration.ofMinutes(5);

    private DispatchAdvicePlanner() { }

    /** Số phút đi hết quãng đường, làm tròn lên. */
    public static int minutes(double km, double speedKmh) {
        return (int) Math.ceil(km / speedKmh * 60.0);
    }

    /** Khung giờ đầu tiên còn chỗ, bắt đầu trong [from, until] và đúng mốc chia khung. */
    public static Optional<Instant> earliestSlot(Instant from, Instant until, Duration slotLength,
                                                 Predicate<Instant> hasRoom) {
        long step = slotLength.toSeconds();
        // Có phần lẻ dưới giây thì cũng phải sang mốc sau.
        long seconds = from.getEpochSecond() + (from.getNano() > 0 ? 1 : 0);
        long start = Math.ceilDiv(seconds, step) * step;
        for (Instant slot = Instant.ofEpochSecond(start); !slot.isAfter(until); slot = slot.plus(slotLength)) {
            if (hasRoom.test(slot)) return Optional.of(slot);
        }
        return Optional.empty();
    }

    /**
     * Xếp hạng: giao sớm hơn trước, rồi tới giá thấp hơn, rồi tới đường bộ ngắn hơn, rồi tới trạm ít tải hơn.
     * Thời gian so theo từng nấc 5 phút tính từ phương án sớm nhất; so từng đôi "lệch dưới 5 phút" thì thứ tự có thể mâu thuẫn vòng tròn.
     */
    public static List<DispatchOption> rank(List<DispatchOption> options) {
        if (options.isEmpty()) return List.of();
        Instant best = options.stream().map(DispatchOption::estimatedDeliveryAt)
                .min(Comparator.naturalOrder()).orElseThrow();
        var sorted = options.stream().sorted(Comparator
                .comparingLong((DispatchOption o) ->
                        Duration.between(best, o.estimatedDeliveryAt()).dividedBy(SAME_TIME))
                .thenComparingLong(o -> o.price() == null ? 0 : o.price())
                .thenComparingInt(DispatchOption::groundMinutes)
                .thenComparingInt(DispatchOption::loadPercent)
                .thenComparing(DispatchOption::estimatedDeliveryAt)
                .thenComparing(DispatchOption::pickupStationId)
                .thenComparing(DispatchOption::dropoffStationId)).toList();
        List<DispatchOption> result = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            result.add(sorted.get(i).withLabel(String.valueOf((char) ('A' + i))));
        }
        return List.copyOf(result);
    }
}

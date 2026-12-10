package com.smartdrone.application.advice;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import com.smartdrone.application.ai.AiDataAccessGuard;

import tools.jackson.databind.JsonNode;

/**
 * Giải thích các phương án. Mọi câu so sánh do Java tính và viết; AI chỉ chọn phương án và chọn câu nào là lý do.
 * Không để AI tự viết văn: thử với model nhỏ thì con số được chép đúng nhưng hay nói ngược chiều ("rẻ hơn" thành
 * "đắt hơn"), kiểm tra con số không phát hiện được.
 */
final class DispatchExplanation {
    /** AI chỉ được cân nhắc phương án giao chậm hơn phương án đề xuất tối đa ngần này. */
    static final Duration MAX_DELAY = Duration.ofMinutes(30);
    private static final int MAX_OTHERS = 3;
    private static final int MAX_REASONS = 3;
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm dd/MM").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final Pattern MONEY = Pattern.compile("(\\d{1,3}(?:,\\d{3})*) VND");

    /** Một câu so sánh phương án đề xuất với phương án other; favours là phương án có lợi. */
    record Evidence(String other, String favours, String text) { }

    /** Kết luận để hiển thị. */
    record Conclusion(String preferred, List<String> reasons, List<String> tradeoffs) { }

    private final DispatchOption best;
    private final List<DispatchOption> others;
    private final boolean hasAlternative;
    private final List<Evidence> evidence = new ArrayList<>();

    /** options đã xếp hạng và không rỗng; phần tử đầu là phương án đề xuất. */
    DispatchExplanation(List<DispatchOption> options) {
        best = options.getFirst();
        var rest = options.subList(1, options.size());
        var close = rest.stream().filter(o -> delay(o).compareTo(MAX_DELAY) <= 0).limit(MAX_OTHERS).toList();
        hasAlternative = !close.isEmpty();
        others = hasAlternative ? close : rest.stream().limit(MAX_OTHERS).toList();
        others.forEach(this::compare);
    }

    /** Có gì để hỏi ý kiến AI không; các phương án ngang nhau mọi mặt thì AI không có lý do nào để chọn. */
    boolean hasAlternative() {
        return hasAlternative && !evidence.isEmpty();
    }

    List<Evidence> evidence() {
        return List.copyOf(evidence);
    }

    /** Khối dispatch_options gửi AI: không có tên trạm, mã đơn hay thông tin khách. */
    String optionsText() {
        StringBuilder sb = new StringBuilder();
        line(sb, best);
        others.forEach(o -> line(sb, o));
        return sb.toString();
    }

    /**
     * Khối comparisons gửi AI: các câu so sánh đánh số từ 1, ghi rõ ủng hộ phương án nào. Không ghi thì model nhỏ
     * hay chọn phương án này mà dẫn câu ủng hộ phương án kia.
     */
    String comparisonsText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < evidence.size(); i++) {
            Evidence e = evidence.get(i);
            sb.append(i + 1).append(". [ủng hộ ").append(e.favours()).append("] ").append(e.text()).append('\n');
        }
        return sb.toString();
    }

    /**
     * Kiểm kết quả AI: phương án phải có thật, lý do phải là số thứ tự có thật và có ít nhất một câu thực sự ủng hộ
     * phương án đã chọn. Không đạt thì rỗng, nơi gọi dùng fallback().
     */
    Optional<Conclusion> verify(JsonNode model) {
        String preferred = model.path("preferred").asString("").strip();
        boolean known = preferred.equals(best.label())
                || others.stream().anyMatch(o -> o.label().equals(preferred));
        if (!known) return Optional.empty();
        List<String> reasons = new ArrayList<>();
        for (JsonNode n : model.path("reasons")) {
            int index;
            try {
                index = Integer.parseInt(n.asString("").strip());
            } catch (NumberFormatException ex) {
                return Optional.empty();
            }
            if (index < 1 || index > evidence.size()) return Optional.empty();
            Evidence e = evidence.get(index - 1);
            String text = display(e.text());
            if (preferred.equals(e.favours()) && !reasons.contains(text)) reasons.add(text);
        }
        if (reasons.isEmpty()) return Optional.empty();
        return Optional.of(new Conclusion(preferred, List.copyOf(reasons.subList(0, Math.min(MAX_REASONS, reasons.size()))),
                tradeoffs(preferred)));
    }

    /** Lời giải thích không dùng AI: giữ phương án đề xuất, nêu các điểm lợi đã tính. */
    Conclusion fallback() {
        var reasons = evidence.stream().filter(e -> best.label().equals(e.favours()))
                .map(e -> display(e.text())).limit(MAX_REASONS).toList();
        if (reasons.isEmpty()) {
            reasons = List.of(others.isEmpty() ? "Đây là cặp trạm duy nhất dùng được."
                    : evidence.isEmpty() ? "Các phương án gần như ngang nhau về giờ giao, giá, đường bộ và tải trạm, nên không cần hỏi AI."
                    : "Các phương án còn lại không tốt hơn theo thứ tự ưu tiên giao sớm, giá, đường bộ, tải trạm.");
        }
        return new Conclusion(best.label(), reasons, tradeoffs(best.label()));
    }

    /** Điểm bất lợi của phương án được chọn; luôn do Java nêu, không phụ thuộc AI có nhắc tới hay không. */
    private List<String> tradeoffs(String preferred) {
        boolean isBest = preferred.equals(best.label());
        return evidence.stream()
                .filter(e -> !e.favours().equals(preferred))
                .filter(e -> isBest || e.other().equals(preferred))
                .map(e -> display(e.text())).limit(MAX_REASONS).toList();
    }

    private void compare(DispatchOption o) {
        String a = best.label(), b = o.label();
        Duration delay = delay(o);
        // Lệch dưới 5 phút coi như giao cùng lúc, không phải điểm hơn kém.
        if (delay.compareTo(DispatchAdvicePlanner.SAME_TIME) >= 0) {
            add(o, a, a + " giao sớm hơn " + b + " " + minutes(delay.toMinutes()));
        }
        if (best.price() != null && o.price() != null && !best.price().equals(o.price())) {
            long gap = o.price() - best.price();
            String winner = gap > 0 ? a : b;
            add(o, winner, winner + " rẻ hơn " + (gap > 0 ? b : a) + " " + AiDataAccessGuard.money(Math.abs(gap)));
        }
        if (best.needsCustomerConsent() != o.needsCustomerConsent()) {
            String winner = best.needsCustomerConsent() ? b : a;
            add(o, winner, (winner.equals(a) ? b : a) + " cần khách đồng ý giá mới, " + winner + " thì không");
        }
        int ground = o.groundMinutes() - best.groundMinutes();
        if (ground != 0) {
            String winner = ground > 0 ? a : b;
            add(o, winner, winner + " đi đường bộ ít hơn " + (ground > 0 ? b : a) + " " + minutes(Math.abs(ground)));
        }
        if (best.loadPercent() != o.loadPercent()) {
            String winner = best.loadPercent() < o.loadPercent() ? a : b;
            add(o, winner, "Trạm của " + winner + " ít bận hơn trạm của " + (winner.equals(a) ? b : a) + " ("
                    + Math.min(best.loadPercent(), o.loadPercent()) + "% so với "
                    + Math.max(best.loadPercent(), o.loadPercent()) + "%)");
        }
        if (best.detour() != o.detour()) {
            String winner = best.detour() ? b : a;
            add(o, winner, (winner.equals(a) ? b : a) + " phải bay vòng tránh vùng cấm, " + winner + " thì không");
        }
    }

    private void add(DispatchOption other, String favours, String text) {
        evidence.add(new Evidence(other.label(), favours, text));
    }

    /** Phương án này giao chậm hơn phương án đề xuất bao lâu (âm nếu sớm hơn vài phút). */
    private Duration delay(DispatchOption o) {
        return Duration.between(best.estimatedDeliveryAt(), o.estimatedDeliveryAt());
    }

    private static void line(StringBuilder sb, DispatchOption o) {
        sb.append(o.label()).append(": giao ").append(TIME.format(o.estimatedDeliveryAt()))
                .append(", giá ").append(AiDataAccessGuard.money(o.price()))
                .append(", trạm đã đặt ").append(o.loadPercent()).append("%\n");
    }

    /** "96 phút" thành "1 giờ 36 phút". */
    private static String minutes(long total) {
        if (total < 60) return total + " phút";
        return total / 60 + " giờ" + (total % 60 == 0 ? "" : " " + total % 60 + " phút");
    }

    /** Số tiền gửi AI viết "5,000 VND" để không bị che; hiển thị cho người Việt thì "5.000 ₫". */
    private static String display(String text) {
        return MONEY.matcher(text).replaceAll(m -> m.group(1).replace(',', '.') + " ₫") + ".";
    }
}

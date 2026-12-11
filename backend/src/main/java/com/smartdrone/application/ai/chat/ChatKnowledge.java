package com.smartdrone.application.ai.chat;

import java.util.List;
import org.springframework.stereotype.Component;
import com.smartdrone.application.ai.AiDataBlock;
import com.smartdrone.application.packages.PackageProperties;
import com.smartdrone.application.pickup.PickupProperties;
import com.smartdrone.application.scheduling.ScheduleProperties;

/**
 * Quy tắc chức năng lấy từ code và cấu hình đang chạy (giới hạn gói hàng, lịch giao, mã nhận hàng),
 * không phải chính sách thương mại tự đặt ra. Đổi cấu hình thì câu trả lời của trợ lý đổi theo.
 */
@Component
public class ChatKnowledge {
    /** Số hotline thật được chèn sau khi lọc dữ liệu cá nhân; AI chỉ được viết ký hiệu giữ chỗ. */
    public static final String HOTLINE_PLACEHOLDER = "{{HOTLINE}}";
    public static final String HOTLINE = "0899.989.650";
    public static final String VERSION = "functional-rules-2026-12-11-v4";
    public record Source(String id, String title, String reference) { }

    private final PackageProperties pkg;
    private final ScheduleProperties schedule;
    private final PickupProperties pickup;

    public ChatKnowledge(PackageProperties pkg, ScheduleProperties schedule, PickupProperties pickup) {
        this.pkg = pkg; this.schedule = schedule; this.pickup = pickup;
    }

    /** Danh sách nguồn quy tắc mà trợ lý dựa vào (để hiển thị nguồn cho khách). */
    public List<Source> sources() {
        return List.of(
            new Source("scope", "Phạm vi dữ liệu khách hàng", "OrderQueryService.get"),
            new Source("read-only", "Chat chỉ hỏi đáp", "CustomerChatService"),
            new Source("package", "Giới hạn gói hàng", "PackageProperties"),
            new Source("schedule", "Khung giờ và số lần giao", "ScheduleProperties"),
            new Source("pickup", "Mã nhận hàng cần máy chủ xác minh", "PickupChallengeService"));
    }

    /** Khối dữ liệu quy tắc chức năng đã kiểm chứng (giới hạn kiện, khung giờ, mã nhận hàng...) gửi kèm cho AI. */
    public AiDataBlock block() {
        return new AiDataBlock("verified_functional_rules", """
            Nguồn: %s, chỉ các quy tắc chức năng đã triển khai.
            Khách hàng chỉ được tra cứu đơn của mình sau khi đăng nhập.
            Chatbot chỉ trả lời, không thực hiện hủy đơn, đổi quyền hoặc xác nhận đã giao.

            Giới hạn gói hàng (hệ thống kiểm tra khi tạo đơn):
            - Cân nặng tối đa %s (%d gram).
            - Kích thước tối đa dài %s cm x rộng %s cm x cao %s cm.
            - Ảnh gói hàng: tối thiểu %d, tối đa %d ảnh (JPEG, PNG hoặc WEBP).

            Cách tạo yêu cầu giao hàng trên web:
            1. Đăng nhập tài khoản khách hàng, chọn mục "Tạo yêu cầu giao hàng".
            2. Điền địa chỉ lấy hàng, thông tin người nhận, thông tin gói hàng (mô tả, cân nặng, kích thước, ảnh).
            3. Bấm tiếp tục để xem phí giao dự kiến, kiểm tra lại rồi gửi.
            4. Đơn ở trạng thái chờ duyệt; nhân viên điều phối duyệt và chọn trạm. Nếu giá tăng, khách cần đồng ý giá mới trong chi tiết đơn trước khi đơn được duyệt.
            5. Khách chỉ sửa hoặc hủy được đơn khi đơn còn chờ duyệt.

            Lịch giao:
            - Mỗi khung giờ giao dài %d phút, hoạt động 24/24.
            - Khung giờ phải bắt đầu sau thời điểm đặt ít nhất %d phút và không xa quá %d ngày.
            - Mỗi đơn được giao tối đa %d lần (tính cả lần đầu); quá số lần này đơn chỉ còn hoàn hàng.

            Khi đơn gặp sự cố (khách hỏi vì sao và cần làm gì):
            - Lý do chỉ lấy từ dòng "lý do" trong history của khối order; không có thì nói đơn chưa ghi lý do, không đoán.
            - Bị từ chối (REJECTED): đơn đã kết thúc. Khách sửa thông tin theo lý do rồi tạo đơn mới.
            - Giao thất bại (FAILED): điều phối viên quyết định xếp lịch giao lại (nếu còn lượt) hoặc hoàn hàng. Khách không phải chọn hay đồng ý gì, chỉ cần chờ cập nhật trong chi tiết đơn; không khuyên tạo đơn mới khi kiện chưa được hoàn.
            - Đang hoàn hàng (RETURNING): kiện đang được đưa về trạm gửi. Khách chờ đơn chuyển sang đã hoàn hàng.
            - Đã hoàn hàng (RETURNED): đơn đã kết thúc, kiện đã về trạm gửi. Muốn giao nữa thì tạo đơn mới.
            - Thời điểm cụ thể khách nhận lại kiện, phí hoàn hàng và bồi thường: chưa có thông tin xác nhận.

            Tư vấn đóng gói (khi khách hỏi cách đóng gói một món hàng):
            - Trả lời 3 đến 4 ý ngắn, đúng với đặc điểm món hàng khách nêu.
            - Dễ vỡ: bọc và chèn lót chống sốc. Chất lỏng: vặn kín, bọc thêm túi chống tràn. Giấy tờ: túi chống nước. Đồ điện tử: túi chống ẩm, chèn chặt.
            - Món cần giữ lạnh hoặc giữ nóng: ý ĐẦU TIÊN bắt buộc là "Dịch vụ chưa có thông tin hỗ trợ giữ lạnh hay giữ nhiệt, hãy kiểm tra yêu cầu bảo quản trước khi gửi."
            - Pin, sạc dự phòng: tắt nguồn, che cổng sạc và cực pin để tránh chập, chèn chặt; không gửi pin phồng, móp hay rò rỉ. KHÔNG khuyên sạc đầy pin.
            - Nhắc giới hạn cân nặng và kích thước ở trên.
            - Chưa có danh sách hàng cấm được phê duyệt: không khẳng định món nào bị cấm hay được phép gửi; không chắc thì liên hệ Hotline: {{HOTLINE}}.
            - Không hứa kiện hàng sẽ không hư hỏng.

            Mã nhận hàng:
            - Khi đơn ở trạng thái chờ nhận hàng tại trạm, khách mở chi tiết đơn trên web để xem mã OTP %d chữ số và mã QR.
            - Đưa mã cho nhân viên trạm để nhân viên xác minh và giao hàng; không chia sẻ mã cho người khác.
            - Mã có hiệu lực %d phút, hết hạn thì mở lại chi tiết đơn để lấy mã mới. Nhập sai %d lần thì mã bị khóa; mở lại chi tiết đơn để lấy mã mới.
            - Không bao giờ gửi hoặc yêu cầu mã OTP/QR trong chat.

            Chưa có nguồn chính sách thương mại được nhóm phê duyệt về bồi thường, bảo hiểm hay cam kết thời gian giao.
            Phí giao chỉ được nêu theo khối order (giá của đơn đó); không tự đặt ra bảng giá chung.
            Với các chính sách chưa có: nói chưa có thông tin xác nhận và đề nghị liên hệ Hotline: {{HOTLINE}}.
            Khi hướng dẫn liên hệ, luôn viết đúng ký hiệu {{HOTLINE}} thay cho số điện thoại (hệ thống sẽ tự điền số); không nói "nhóm vận hành" và không tự bịa số khác.
            Nếu không có khối order mà khách hỏi về một đơn cụ thể: đề nghị chuyển sang "Hỏi về đơn hàng" và chọn đơn.
            """.formatted(VERSION,
                kg(pkg.maxWeightGrams()), pkg.maxWeightGrams(),
                num(pkg.maxLengthCm()), num(pkg.maxWidthCm()), num(pkg.maxHeightCm()),
                pkg.minPhotos(), pkg.maxPhotos(),
                schedule.slotMinutes(), schedule.minLeadMinutes(), schedule.maxDaysAhead(), schedule.maxAttempts(),
                pickup.otpDigits(), pickup.challengeTtl().toMinutes(), pickup.maxFailedAttempts()));
    }

    /** Đổi gram sang chuỗi kg. */
    private static String kg(int grams) {
        return num(grams / 1000.0) + " kg";
    }

    /** In số gọn: số nguyên thì bỏ phần .0. */
    private static String num(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }
}

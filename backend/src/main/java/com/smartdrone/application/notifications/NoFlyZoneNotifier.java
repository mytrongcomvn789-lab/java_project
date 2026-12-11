package com.smartdrone.application.notifications;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.smartdrone.application.airspace.NoFlyZoneChanged;
import com.smartdrone.application.notifications.dto.NotificationView;
import com.smartdrone.application.realtime.NotificationRealtimePublisher;
import com.smartdrone.domain.entity.CustomerNotification;

/**
 * Sau khi lệnh cấm bay đã commit: báo cho điều phối viên và nhân viên các trạm có đơn bị ảnh hưởng.
 * Không bao giờ ném lỗi ra ngoài (vùng cấm đã lưu, thông báo chỉ là phần báo thêm).
 */
@Component
public class NoFlyZoneNotifier {
    private static final Logger log = LoggerFactory.getLogger(NoFlyZoneNotifier.class);

    private final NoFlyZoneNotificationRecorder recorder;
    private final NotificationRealtimePublisher realtime;

    public NoFlyZoneNotifier(NoFlyZoneNotificationRecorder recorder, NotificationRealtimePublisher realtime) {
        this.recorder = recorder;
        this.realtime = realtime;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNoFlyZoneChanged(NoFlyZoneChanged event) {
        List<CustomerNotification> saved;
        try {
            saved = recorder.record(event);
        } catch (RuntimeException ex) {
            log.warn("NO_FLY_NOTIFICATION_FAILED wards={}", event.wardNames(), ex);
            return;
        }
        saved.forEach(n -> realtime.publish(n.getUserId(), NotificationView.from(n)));
    }
}

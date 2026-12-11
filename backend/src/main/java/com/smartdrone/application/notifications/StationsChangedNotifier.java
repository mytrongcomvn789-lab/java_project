package com.smartdrone.application.notifications;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.smartdrone.application.notifications.dto.NotificationView;
import com.smartdrone.application.orders.OrderStationsChanged;
import com.smartdrone.application.realtime.NotificationRealtimePublisher;

/** Sau khi đổi trạm đã commit: báo cho khách. Không ném lỗi ra ngoài (trạm đã đổi, thông báo chỉ báo thêm). */
@Component
public class StationsChangedNotifier {
    private static final Logger log = LoggerFactory.getLogger(StationsChangedNotifier.class);

    private final StationsChangedNotificationRecorder recorder;
    private final NotificationRealtimePublisher realtime;

    public StationsChangedNotifier(StationsChangedNotificationRecorder recorder,
            NotificationRealtimePublisher realtime) {
        this.recorder = recorder;
        this.realtime = realtime;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStationsChanged(OrderStationsChanged event) {
        try {
            var saved = recorder.record(event);
            realtime.publish(saved.getUserId(), NotificationView.from(saved));
        } catch (RuntimeException ex) {
            log.warn("STATIONS_CHANGED_NOTIFICATION_FAILED order={}", event.orderId(), ex);
        }
    }
}

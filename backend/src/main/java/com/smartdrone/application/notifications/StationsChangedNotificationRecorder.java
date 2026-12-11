package com.smartdrone.application.notifications;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.orders.OrderStationsChanged;
import com.smartdrone.domain.entity.CustomerNotification;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.infrastructure.persistence.CustomerNotificationRepository;
import com.smartdrone.infrastructure.persistence.StationRepository;

/** Ghi thông báo đổi trạm cho khách trong transaction riêng. */
@Service
public class StationsChangedNotificationRecorder {
    public static final String EVENT = "STATIONS_CHANGED";

    private final StationRepository stations;
    private final CustomerNotificationRepository notifications;
    private final Clock clock;

    public StationsChangedNotificationRecorder(StationRepository stations,
            CustomerNotificationRepository notifications, Clock clock) {
        this.stations = stations;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public CustomerNotification record(OrderStationsChanged event) {
        var body = new StringBuilder("Đơn của bạn được đổi trạm.");
        if (!event.pickupStationId().equals(event.oldPickupStationId())) {
            var station = stations.findById(event.pickupStationId()).orElse(null);
            body.append(" Trạm gửi mới: ").append(describe(station))
                    .append(". Nếu bạn tự mang kiện tới, hãy mang tới trạm mới.");
        }
        if (!event.dropoffStationId().equals(event.oldDropoffStationId())) {
            body.append(" Trạm nhận mới: ")
                    .append(describe(stations.findById(event.dropoffStationId()).orElse(null))).append('.');
        }
        body.append(" Phí giao giữ nguyên.");
        String text = body.length() <= 500 ? body.toString() : body.substring(0, 499) + "…";
        return notifications.save(new CustomerNotification(UUID.randomUUID(), event.customerId(), event.orderId(),
                EVENT, event.status(), event.version(), "Đơn hàng được đổi trạm", text, clock.instant()));
    }

    private static String describe(Station station) {
        if (station == null) return "(không rõ)";
        String address = station.getAddress();
        return address == null || address.isBlank() ? station.getName() : station.getName() + " – " + address;
    }
}

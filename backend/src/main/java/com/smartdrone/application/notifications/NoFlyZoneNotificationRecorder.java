package com.smartdrone.application.notifications;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.airspace.NoFlyZoneChanged;
import com.smartdrone.application.airspace.dto.AffectedOrder;
import com.smartdrone.domain.entity.CustomerNotification;
import com.smartdrone.domain.enums.OrderStatus;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.CustomerNotificationRepository;
import com.smartdrone.infrastructure.persistence.StaffStationAssignmentRepository;

/** Ghi thông báo cấm bay trong transaction riêng: mỗi người nhận một thông báo gộp các đơn của trạm mình. */
@Service
public class NoFlyZoneNotificationRecorder {
    public static final String EVENT = "NO_FLY_ZONE";

    private final StaffStationAssignmentRepository assignments;
    private final CustomerNotificationRepository notifications;
    private final Clock clock;

    public NoFlyZoneNotificationRecorder(StaffStationAssignmentRepository assignments,
            CustomerNotificationRepository notifications, Clock clock) {
        this.assignments = assignments;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<CustomerNotification> record(NoFlyZoneChanged event) {
        var stationIds = event.orders().stream()
                .flatMap(o -> java.util.stream.Stream.of(o.pickupStationId(), o.dropoffStationId()))
                .collect(Collectors.toSet());
        Map<UUID, Set<UUID>> stationsByStaff = new LinkedHashMap<>();
        assignments.findStaffAt(EnumSet.of(RoleName.DISPATCHER, RoleName.STATION_OPERATOR), stationIds)
                .forEach(row -> stationsByStaff.computeIfAbsent(row.getStaffId(), k -> new LinkedHashSet<>())
                        .add(row.getStationId()));
        var out = new ArrayList<CustomerNotification>();
        stationsByStaff.forEach((staffId, mine) -> {
            List<AffectedOrder> orders = event.orders().stream()
                    .filter(o -> mine.contains(o.pickupStationId()) || mine.contains(o.dropoffStationId())).toList();
            AffectedOrder first = orders.getFirst();
            String title = "Cấm bay mới: " + orders.size() + " đơn bị ảnh hưởng";
            String body = "Đã cấm bay " + String.join(", ", event.wardNames()) + ". " + first.reason()
                    + (orders.size() > 1 ? " (và " + (orders.size() - 1) + " đơn khác)" : "")
                    + ". Đơn không bị hủy. Điều phối viên đổi trạm ngay trên đơn; "
                    + "đơn đang chuẩn bị thì báo giao thất bại rồi mới đổi.";
            out.add(notifications.save(new CustomerNotification(UUID.randomUUID(), staffId, first.orderId(), EVENT,
                    OrderStatus.valueOf(first.status()), 0, cut(title, 150), cut(body, 500), clock.instant())));
        });
        return out;
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}

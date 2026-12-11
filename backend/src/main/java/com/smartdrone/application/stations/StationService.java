package com.smartdrone.application.stations;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.airspace.AirspaceService;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.stations.dto.StationInput;
import com.smartdrone.application.stations.dto.StationStatusInput;
import com.smartdrone.application.stations.dto.StationView;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.StationStatusEvent;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.domain.enums.StationStatus;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.StationStatusEventRepository;

@Service
public class StationService implements StationDirectory {
    private final StationRepository stations;
    private final StaffStationScope scope;
    private final StationStatusEventRepository events;
    private final AuditService audit;
    private final AirspaceService airspace;

    public StationService(StationRepository stations, StaffStationScope scope,
            StationStatusEventRepository events, AuditService audit, AirspaceService airspace) {
        this.airspace = airspace;
        this.stations = stations;
        this.scope = scope;
        this.events = events;
        this.audit = audit;
    }

    /** Danh sách mọi trạm, sắp theo tên. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('CUSTOMER','DISPATCHER','STATION_OPERATOR','LOGISTICS_MANAGER','SYSTEM_ADMIN')")
    public List<StationView> list() {
        return stations.findAll(Sort.by(Sort.Order.asc("name"), Sort.Order.asc("id")))
                .stream().map(this::view).toList();
    }

    /** Tạo trạm mới và ghi audit. */
    @Transactional
    @PreAuthorize("hasRole('LOGISTICS_MANAGER')")
    public StationView create(StationInput input) {
        requireFlyableSpot(input);
        var station = stations.saveAndFlush(new Station(input.name(), input.latitude(), input.longitude(),
                input.capacity(), input.address()));
        audit.recordForCurrentUser("STATION_CREATED", "STATION", station.getId().toString(), describe(input));
        return view(station);
    }

    /** Sửa thông tin trạm và ghi audit. */
    @Transactional
    @PreAuthorize("hasRole('LOGISTICS_MANAGER')")
    public StationView update(UUID id, StationInput input) {
        var station = stations.findById(id).orElseThrow(StationService::notFound);
        // Trạm đã nằm sẵn trong vùng cấm vẫn sửa được tên, sức chứa; chỉ chặn việc dời vào vùng cấm.
        if (station.getLatitude() != input.latitude() || station.getLongitude() != input.longitude()) {
            requireFlyableSpot(input);
            station.relocate(input.latitude(), input.longitude());
        }
        station.update(input.name(), input.capacity(), input.address());
        var saved = stations.saveAndFlush(station);
        audit.recordForCurrentUser("STATION_UPDATED", "STATION", id.toString(), describe(input));
        return view(saved);
    }

    /** Đổi trạng thái trạm (nhân viên chỉ đổi trạm được phân công), ghi lịch sử trạng thái và audit. */
    @Transactional
    @PreAuthorize("hasAnyRole('LOGISTICS_MANAGER','STATION_OPERATOR')")
    public StationView changeStatus(UUID actorId, RoleName actorRole, UUID id, StationStatusInput input) {
        var station = stations.findById(id).orElseThrow(StationService::notFound);
        // Operator chỉ đổi được trạm mình được phân công; không có dòng phân công thì bị chặn.
        if (actorRole == RoleName.STATION_OPERATOR
                && !scope.stationIdsFor(actorId, actorRole).contains(id)) {
            throw new ApiException(ErrorCode.FORBIDDEN, "Bạn chỉ được đổi trạng thái trạm được phân công");
        }
        var from = station.getStatus();
        if (from == input.status()) {
            return view(station); // không đổi gì thì không ghi audit
        }
        station.changeStatus(input.status());
        var saved = stations.saveAndFlush(station);
        events.save(new StationStatusEvent(id, from, input.status(), actorId, actorRole, Instant.now()));
        audit.record(actorId, "STATION_STATUS_CHANGED", "STATION", id.toString(),
                "status=" + from + "->" + input.status());
        return view(saved);
    }

    /** Trạm có tồn tại và đang hoạt động không. */
    @Override
    @Transactional(readOnly = true)
    public boolean isActive(UUID stationId) {
        return stations.existsByIdAndStatus(stationId, StationStatus.ACTIVE);
    }

    private StationView view(Station s) {
        return StationView.from(s, airspace.noFlyAt(s).map(w -> w.name()).orElse(null));
    }

    /** Vị trí trạm phải là tọa độ thật (khác 0,0) và không nằm trong phường cấm bay. */
    private void requireFlyableSpot(StationInput input) {
        if (input.latitude() == 0 && input.longitude() == 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "Cần chọn vị trí trạm trên bản đồ");
        }
        airspace.noFlyAt(input.latitude(), input.longitude()).ifPresent(w -> {
            throw new ApiException(ErrorCode.NO_FLY_ZONE, "Không thể đặt trạm trong vùng cấm bay " + w.name());
        });
    }

    /** Mô tả ngắn nội dung trạm để ghi audit. */
    private static String describe(StationInput input) {
        return "name=" + input.name() + ", address=" + input.address()
                + ", capacity=" + input.capacity()
                + ", location=" + input.latitude() + "," + input.longitude();
    }

    /** Lỗi không tìm thấy trạm. */
    private static ApiException notFound() {
        return new ApiException(ErrorCode.RESOURCE_NOT_FOUND);
    }
}

package com.smartdrone.application.stations.dto;

import java.util.UUID;

import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.StationStatus;

/** Tọa độ trạm là thông tin công khai (khách cần biết trạm gần nhất); 0,0 nghĩa là chưa có vị trí. */
public record StationView(UUID id, String name, String address, int capacity, StationStatus status,
                          double latitude, double longitude) {
    /** Dựng dữ liệu trạm trả về từ entity. */
    public static StationView from(Station station) {
        return new StationView(station.getId(), station.getName(), station.getAddress(),
                station.getCapacity(), station.getStatus(), station.getLatitude(), station.getLongitude());
    }
}

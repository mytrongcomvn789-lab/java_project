package com.smartdrone.application.airspace;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.airspace.WardBoundaryCatalog.Ward;
import com.smartdrone.application.airspace.dto.RoutePlan;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.eta.EtaProperties;
import com.smartdrone.domain.entity.AirspaceChanges;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.entity.WardFlightRestriction;
import com.smartdrone.infrastructure.persistence.StationRepository;
import com.smartdrone.infrastructure.persistence.WardFlightRestrictionRepository;

/** Kết quả đường bay (thẳng, vòng, bị chặn), trạm không dùng được và bộ nhớ đệm vùng cấm. */
class AirspaceServiceTest {
    private final WardBoundaryCatalog catalog = mock(WardBoundaryCatalog.class);
    private final WardFlightRestrictionRepository restrictions = mock(WardFlightRestrictionRepository.class);
    private final StationRepository stations = mock(StationRepository.class);

    @BeforeEach
    void oneBannedSquare() {
        Ward square = FlightRoutePlannerTest.square(); // 106.69..106.71, 10.79..10.81
        when(catalog.find("SQ")).thenReturn(Optional.of(square));
        when(restrictions.findByNoFlyTrue()).thenReturn(List.of(
                new WardFlightRestriction("SQ", "Vùng vuông", true, null, UUID.randomUUID(), Instant.now())));
        new AirspaceChanges().changed(this); // bỏ bộ đệm của test trước
    }

    private AirspaceService service(double maxRatio) {
        return new AirspaceService(catalog, restrictions, stations, mock(AuditService.class), Clock.systemUTC(),
                mock(AirspaceImpact.class), mock(ApplicationEventPublisher.class), new EtaProperties(40.0, 10),
                150, 40, maxRatio);
    }

    private Station station(String name, double lat, double lng) {
        var s = new Station(name, lat, lng, 4);
        var id = UUID.randomUUID();
        ReflectionTestUtils.setField(s, "id", id);
        when(stations.findById(id)).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    void duongKhongCatVungCamThiBayThang() {
        var plan = service(1.6).plan(10.83, 106.66, 10.83, 106.74);
        assertEquals(RoutePlan.Status.DIRECT, plan.status());
        assertEquals(plan.straightKm(), plan.km());
        assertEquals(2, plan.waypoints().size());
    }

    @Test
    void duongCatVungCamThiBayVong() {
        var plan = service(1.6).plan(10.80, 106.66, 10.80, 106.74);
        assertEquals(RoutePlan.Status.DETOUR, plan.status());
        assertTrue(plan.km() > plan.straightKm());
        assertNull(plan.reason());
    }

    @Test
    void duongVongQuaNguongThiBiChan() {
        var plan = service(1.01).plan(10.80, 106.66, 10.80, 106.74);
        assertEquals(RoutePlan.Status.BLOCKED, plan.status());
        assertTrue(plan.reason().startsWith("Đường vòng quá dài ("), plan.reason());
        assertTrue(plan.reason().contains("km đường thẳng"), plan.reason());
    }

    @Test
    void diemNamTrongVungCamThiBiChan() {
        var plan = service(1.6).plan(10.80, 106.70, 10.80, 106.74);
        assertTrue(plan.blocked());
        assertTrue(plan.reason().contains("Vùng vuông"), plan.reason());
    }

    @Test
    void tramThieuToaDoHoacTrongVungCamKhongDungDuoc() {
        var airspace = service(1.6);
        var ok = station("Ngoài", 10.80, 106.66);
        var noSpot = station("Chưa đặt", 0, 0);
        var inside = station("Trong vùng", 10.80, 106.70);

        var missing = airspace.check(noSpot.getId(), ok.getId());
        assertFalse(missing.allowed(), "thiếu tọa độ không còn được coi là hợp lệ");
        assertTrue(missing.reason().startsWith("Trạm chưa có tọa độ"), missing.reason());
        var ex = assertThrows(ApiException.class, () -> airspace.requireRouteAllowed(ok.getId(), noSpot.getId()));
        assertEquals(ErrorCode.NO_FLY_ZONE, ex.getErrorCode());

        var grounded = airspace.check(ok.getId(), inside.getId());
        assertFalse(grounded.allowed());
        assertTrue(grounded.reason().contains("nằm trong vùng cấm bay Vùng vuông"), grounded.reason());

        when(stations.findAll()).thenReturn(List.of(ok, noSpot, inside));
        assertEquals(java.util.Set.of(inside.getId()), airspace.groundedStationIds());
    }

    @Test
    void vungCamDuocNhoTrongBoDemChoToiKhiCoThayDoi() {
        var airspace = service(1.6);
        when(stations.findAll()).thenReturn(List.of());
        airspace.activeNoFly();
        airspace.activeNoFly();
        airspace.groundedStationIds();
        airspace.groundedStationIds();
        verify(restrictions, times(1)).findByNoFlyTrue();
        verify(stations, times(1)).findAll();

        new AirspaceChanges().changed(this);
        airspace.activeNoFly();
        airspace.groundedStationIds();
        verify(restrictions, times(2)).findByNoFlyTrue();
        verify(stations, times(2)).findAll();
    }

    @Test
    void chiLoiKyThuatCuaBoTimDuongMoiQuayVeDuongThang() {
        var broken = new AirspaceService(catalog, restrictions, stations, mock(AuditService.class), Clock.systemUTC(),
                mock(AirspaceImpact.class), mock(ApplicationEventPublisher.class), new EtaProperties(40.0, 10),
                150, 40, 1.6) {
            @Override
            Optional<FlightRoutePlanner.Route> search(FlightRoutePlanner p, double a, double b, double c, double d) {
                throw new IllegalStateException("lỗi hình học");
            }
        };
        assertEquals(RoutePlan.Status.DIRECT, broken.plan(10.80, 106.66, 10.80, 106.74).status());
    }
}

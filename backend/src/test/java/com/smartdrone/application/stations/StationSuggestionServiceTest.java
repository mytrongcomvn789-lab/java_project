package com.smartdrone.application.stations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.smartdrone.application.common.ApiException;
import com.smartdrone.domain.entity.Station;
import com.smartdrone.domain.enums.StationStatus;
import com.smartdrone.infrastructure.persistence.StationRepository;

class StationSuggestionServiceTest {

    private StationRepository repo;
    private StationSuggestionService service;
    private final Station near = station("Gần", 10.77, 106.70);
    private final Station far = station("Xa", 10.95, 106.95);
    private final Station noCoords = station("Chưa có tọa độ", 0, 0);

    private static Station station(String name, double lat, double lon) {
        Station s = new Station(name, lat, lon, 5);
        ReflectionTestUtils.setField(s, "id", UUID.randomUUID());
        return s;
    }

    @BeforeEach
    void setUp() {
        repo = mock(StationRepository.class);
        when(repo.findByStatus(StationStatus.ACTIVE)).thenReturn(List.of(far, noCoords, near));
        service = new StationSuggestionService(repo);
    }

    @Test
    void sortsByDistanceAndPutsStationsWithoutCoordinatesLast() {
        var result = service.nearest(10.78, 106.70);
        assertEquals(List.of(near.getId(), far.getId(), noCoords.getId()),
                result.stream().map(StationSuggestionService.Candidate::stationId).toList());
        assertNull(result.get(2).distanceKm());
        assertTrue(result.get(0).distanceKm() < result.get(1).distanceKm());
    }

    @Test
    void withoutOriginCoordinatesFallsBackToNameOrder() {
        var names = service.nearest(null, null).stream().map(StationSuggestionService.Candidate::name).toList();
        assertEquals(List.of("Chưa có tọa độ", "Gần", "Xa"), names);
    }

    @Test
    void routeUsesDifferentStationsEvenWhenBothEndsAreNearTheSameOne() {
        var route = service.suggestRoute(10.77, 106.70, 10.771, 106.701);
        assertEquals(near.getId(), route.pickupStationId());
        assertNotEquals(route.pickupStationId(), route.dropoffStationId());
    }

    @Test
    void routeNeedsAtLeastTwoActiveStations() {
        when(repo.findByStatus(StationStatus.ACTIVE)).thenReturn(List.of(near));
        assertThrows(ApiException.class, () -> service.suggestRoute(10.77, 106.70, 10.8, 106.8));
    }
}

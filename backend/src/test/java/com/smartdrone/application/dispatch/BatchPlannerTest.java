package com.smartdrone.application.dispatch;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.smartdrone.application.dispatch.BatchPlanner.Flight;
import com.smartdrone.application.dispatch.BatchPlanner.Load;

class BatchPlannerTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Duration WINDOW = Duration.ofMinutes(10);
    private static final int MAX = 5000;

    private static Load load(int grams, long waitedMinutes) {
        return new Load(UUID.randomUUID(), grams, NOW.minus(Duration.ofMinutes(waitedMinutes)));
    }

    private static int totalOrders(List<Flight> flights) {
        return flights.stream().mapToInt(f -> f.loads().size()).sum();
    }

    @Test
    void threeAndTwoKgShareOneFlightAndFullLoadLeavesWithoutWaiting() {
        var flights = BatchPlanner.pack(List.of(load(3000, 0), load(2000, 0)), MAX, WINDOW, NOW, Set.of());
        assertEquals(1, flights.size());
        assertEquals(5000, flights.getFirst().totalGrams());
        assertTrue(flights.getFirst().due(), "đủ 5kg thì không cần chờ thêm");
    }

    @Test
    void neverExceedsMaxPayload() {
        var flights = BatchPlanner.pack(List.of(load(3000, 20), load(3000, 20), load(2000, 20), load(1500, 20)),
                MAX, WINDOW, NOW, Set.of());
        assertEquals(4, totalOrders(flights));
        flights.forEach(f -> assertTrue(f.totalGrams() <= MAX, "chuyến vượt tải: " + f.totalGrams()));
        assertEquals(2, flights.size(), "3+2 và 3+1,5");
    }

    @Test
    void notFullAndNotWaitedEnoughKeepsWaiting() {
        var flights = BatchPlanner.pack(List.of(load(3000, 2), load(1000, 1)), MAX, WINDOW, NOW, Set.of());
        assertEquals(1, flights.size());
        assertFalse(flights.getFirst().due());
    }

    @Test
    void oldestOrderExpiringReleasesTheWholeFlightIncludingFreshOrders() {
        var flights = BatchPlanner.pack(List.of(load(3000, 10), load(1000, 0)), MAX, WINDOW, NOW, Set.of());
        assertEquals(1, flights.size());
        assertEquals(2, flights.getFirst().loads().size());
        assertTrue(flights.getFirst().due());
    }

    @Test
    void urgentOrderLeavesImmediatelyAndCarriesOthers() {
        var urgent = load(1000, 0);
        var other = load(2000, 0);
        var flights = BatchPlanner.pack(List.of(urgent, other), MAX, WINDOW, NOW, Set.of(urgent.orderId()));
        assertEquals(1, flights.size());
        assertTrue(flights.getFirst().due());
    }

    @Test
    void windowZeroMeansNoWaitingButStillBatchesAvailableOrders() {
        var flights = BatchPlanner.pack(List.of(load(1000, 0), load(1500, 0)), MAX, Duration.ZERO, NOW, Set.of());
        assertEquals(1, flights.size());
        assertTrue(flights.getFirst().due());
    }

    @Test
    void unknownOrOverweightOrderTravelsAlone() {
        var unknown = new Load(UUID.randomUUID(), null, NOW);
        var heavy = load(6000, 0);
        var small = load(1000, 0);
        var flights = BatchPlanner.pack(List.of(unknown, heavy, small), MAX, WINDOW, NOW, Set.of());
        assertEquals(3, flights.size());
        flights.forEach(f -> assertEquals(1, f.loads().size()));
    }

    @Test
    void emptyInputGivesNoFlights() {
        assertTrue(BatchPlanner.pack(List.of(), MAX, WINDOW, NOW, Set.of()).isEmpty());
    }
}

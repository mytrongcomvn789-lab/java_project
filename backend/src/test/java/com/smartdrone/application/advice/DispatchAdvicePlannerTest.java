package com.smartdrone.application.advice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class DispatchAdvicePlannerTest {
    private static final Instant T0 = Instant.parse("2026-12-10T08:00:00Z");
    private static final Duration SLOT = Duration.ofMinutes(30);

    /** Phương án giao sau T0 ngần này phút. */
    private static DispatchOption option(String name, int afterMinutes, Long price, int load) {
        return option(name, afterMinutes, price, load, 3);
    }

    private static DispatchOption option(String name, int afterMinutes, Long price, int load, int toPickup) {
        return new DispatchOption(null, UUID.randomUUID(), name, UUID.randomUUID(), "Nhận", 1.0, 1.0, 5, false,
                toPickup, 8, 3, T0, T0.plus(SLOT), T0.plus(Duration.ofMinutes(afterMinutes)), price, 0L, false, load,
                false, null);
    }

    private static List<String> names(DispatchOption... options) {
        return DispatchAdvicePlanner.rank(List.of(options)).stream()
                .map(o -> o.label() + ":" + o.pickupStationName()).toList();
    }

    @Test
    void earlierDeliveryWinsEvenWhenItCostsMore() {
        assertEquals(List.of("A:nhanh", "B:rẻ"),
                names(option("rẻ", 20, 10_000L, 0), option("nhanh", 10, 90_000L, 90)));
    }

    @Test
    void differencesUnderFiveMinutesAreDecidedByPrice() {
        assertEquals(List.of("A:rẻ", "B:đắt"),
                names(option("đắt", 10, 50_000L, 0), option("rẻ", 14, 40_000L, 90)));
        assertEquals(List.of("A:đắt", "B:rẻ"), // lệch đúng 5 phút thì không còn coi là cùng lúc
                names(option("rẻ", 15, 40_000L, 0), option("đắt", 10, 50_000L, 90)));
    }

    @Test
    void equalTimeAndPriceAreDecidedByStationLoad() {
        assertEquals(List.of("A:vắng", "B:đông"),
                names(option("đông", 10, 40_000L, 80), option("vắng", 10, 40_000L, 20)));
    }

    @Test
    void shorterGroundTravelWinsBeforeStationLoadButAfterPrice() {
        assertEquals(List.of("A:gần", "B:xa"),
                names(option("xa", 10, 40_000L, 0, 6), option("gần", 10, 40_000L, 80, 0)));
        assertEquals(List.of("A:xa", "B:gần"),
                names(option("gần", 10, 40_000L, 0, 0), option("xa", 10, 39_000L, 0, 6)));
    }

    @Test
    void ordersWithoutPriceStillRankByTimeAndLoad() {
        assertEquals(List.of("A:vắng", "B:đông"), names(option("đông", 10, null, 80), option("vắng", 11, null, 20)));
    }

    @Test
    void noOptionsGivesEmptyList() {
        assertTrue(DispatchAdvicePlanner.rank(List.of()).isEmpty());
    }

    @Test
    void slotIsRoundedUpToTheNextBoundary() {
        Instant until = T0.plus(Duration.ofDays(1));
        assertEquals(T0, DispatchAdvicePlanner.earliestSlot(T0, until, SLOT, s -> true).orElseThrow());
        assertEquals(T0.plus(SLOT),
                DispatchAdvicePlanner.earliestSlot(T0.plusNanos(1), until, SLOT, s -> true).orElseThrow());
    }

    @Test
    void fullSlotsAreSkippedAndSearchStopsAtTheLimit() {
        assertEquals(T0.plus(SLOT), DispatchAdvicePlanner
                .earliestSlot(T0, T0.plus(SLOT), SLOT, s -> !s.equals(T0)).orElseThrow());
        assertTrue(DispatchAdvicePlanner.earliestSlot(T0, T0.plus(SLOT), SLOT, s -> false).isEmpty());
    }

    @Test
    void travelMinutesRoundUp() {
        assertEquals(15, DispatchAdvicePlanner.minutes(10, 40));
        assertEquals(16, DispatchAdvicePlanner.minutes(10.1, 40));
    }
}

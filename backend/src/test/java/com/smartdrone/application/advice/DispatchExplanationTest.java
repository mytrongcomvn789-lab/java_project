package com.smartdrone.application.advice;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.ai.*;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.domain.enums.RoleName;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class DispatchExplanationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-10T06:34:00Z"); // 13:34 giờ Việt Nam
    private final DispatchAdviceService advice = mock(DispatchAdviceService.class);
    private final AiService ai = mock(AiService.class);
    private final AuditService audit = mock(AuditService.class);
    private final DispatchExplanationService service =
            new DispatchExplanationService(advice, ai, audit, Clock.systemUTC());
    private final UUID actor = UUID.randomUUID(), order = UUID.randomUUID();

    private static DispatchOption option(String label, int afterMinutes, long price, boolean consent, int load) {
        return new DispatchOption(label, UUID.randomUUID(), "TRAM-GUI", UUID.randomUUID(), "TRAM-NHAN", 1.0, 1.0,
                5, false, 3, 8, 3, T0, T0, T0.plus(Duration.ofMinutes(afterMinutes)), price, 0L, consent, load,
                false, null);
    }

    /** A nhanh hơn 6 phút nhưng đắt hơn và bận hơn B; C chậm hơn rất nhiều. */
    private final List<DispatchOption> tradeoff = List.of(option("A", 0, 72_000, true, 66),
            option("B", 6, 57_000, false, 0), option("C", 96, 52_000, false, 0));
    // Bằng chứng: 1 thời gian (A), 2 giá (B), 3 đồng ý giá (B), 4 tải (B).

    @BeforeEach
    void setup() {
        options(tradeoff);
    }

    private void options(List<DispatchOption> list) {
        when(advice.options(actor, order)).thenReturn(
                new DispatchAdviceService.DispatchOptions(order, 0, T0, 20, list, List.of()));
    }

    private void aiSays(String text) {
        JsonNode node = JSON.readTree(text);
        when(ai.run(eq(actor), eq(RoleName.DISPATCHER), eq(AiTask.DISPATCH_ADVICE), anyList()))
                .thenReturn(new AiResult(node, "qwen", false, false, AiSource.PROVIDER, AiUsage.NONE,
                        UUID.randomUUID(), T0, null));
    }

    private static List<String> texts(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    @Test
    void differentAiOpinionIsReportedButTheRecommendationStays() {
        aiSays("{\"preferred\":\"B\",\"reasons\":[2,4]}");
        var r = service.explain(actor, order);
        assertEquals("A", r.result().path("recommended").asString());
        assertEquals("B", r.result().path("preferred").asString());
        assertEquals("AI_VERIFIED", r.result().path("mode").asString());
        assertEquals(AiSource.PROVIDER, r.source());
        assertEquals(List.of("B rẻ hơn A 15.000 ₫.", "Trạm của B ít bận hơn trạm của A (0% so với 66%)."),
                texts(r.result().path("reasons")));
        assertEquals(List.of("A giao sớm hơn B 6 phút."), texts(r.result().path("tradeoffs")));
    }

    @Test
    void agreeingAiStillShowsTheDownsides() {
        aiSays("{\"preferred\":\"A\",\"reasons\":[\"1\"]}");
        var r = service.explain(actor, order).result();
        assertEquals(List.of("A giao sớm hơn B 6 phút."), texts(r.path("reasons")));
        assertTrue(texts(r.path("tradeoffs")).contains("A cần khách đồng ý giá mới, B thì không."));
    }

    /** Phương án không có thật, số không có, lý do trái với lựa chọn, câu văn tự viết, thiếu trường. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"preferred\":\"Z\",\"reasons\":[1]}",
            "{\"preferred\":\"C\",\"reasons\":[1]}", // chậm hơn 96 phút, không được đưa cho AI
            "{\"preferred\":\"A\",\"reasons\":[99]}",
            "{\"preferred\":\"A\",\"reasons\":[0]}",
            "{\"preferred\":\"B\",\"reasons\":[1]}",
            "{\"preferred\":\"A\",\"reasons\":[\"A rẻ hơn B 20.000 ₫\"]}",
            "{\"preferred\":\"A\",\"reasons\":[]}",
            "{\"preferred\":\"A\"}"})
    void unsupportedAiAnswersAreReplacedByVerifiedText(String answer) {
        aiSays(answer);
        var r = service.explain(actor, order);
        assertEquals("DETERMINISTIC_FALLBACK", r.result().path("mode").asString());
        assertEquals(AiSource.FALLBACK, r.source());
        assertEquals("AI_RESPONSE_INVALID", r.fallbackReason());
        assertEquals("A", r.result().path("preferred").asString());
        assertEquals(List.of("A giao sớm hơn B 6 phút."), texts(r.result().path("reasons")));
    }

    @Test
    void aiOffFallsBackButLimitsAreNotHidden() {
        when(ai.run(any(), any(), any(), anyList())).thenThrow(new ApiException(ErrorCode.AI_NOT_CONFIGURED));
        var r = service.explain(actor, order);
        assertTrue(r.degraded());
        assertEquals("AI_NOT_CONFIGURED", r.fallbackReason());

        reset(ai);
        when(ai.run(any(), any(), any(), anyList())).thenThrow(new ApiException(ErrorCode.AI_RATE_LIMITED));
        assertEquals(ErrorCode.AI_RATE_LIMITED,
                assertThrows(ApiException.class, () -> service.explain(actor, order)).getErrorCode());
    }

    @Test
    void aiIsNotAskedWhenNothingCompetesWithTheRecommendation() {
        options(List.of(tradeoff.get(0), tradeoff.get(2)));
        var r = service.explain(actor, order);
        assertEquals("RULES", r.result().path("mode").asString());
        assertEquals(AiSource.FORMULA, r.source());
        assertEquals(List.of("A giao sớm hơn C 1 giờ 36 phút."), texts(r.result().path("reasons")));

        options(List.of(tradeoff.get(0)));
        assertEquals(List.of("Đây là cặp trạm duy nhất dùng được."),
                texts(service.explain(actor, order).result().path("reasons")));
        options(List.of());
        assertTrue(service.explain(actor, order).result().path("preferred").isNull());
        verifyNoInteractions(ai);
    }

    @Test
    void aiIsNotAskedWhenTheOptionsAreEquallyGood() {
        options(List.of(option("A", 0, 46_000, false, 0), option("B", 1, 46_000, false, 0)));
        var r = service.explain(actor, order);
        assertEquals("RULES", r.result().path("mode").asString());
        assertFalse(r.degraded());
        assertTrue(texts(r.result().path("reasons")).getFirst().contains("ngang nhau"));
        verifyNoInteractions(ai);
    }

    @Test
    void shorterGroundTravelIsGivenAsAReason() {
        var near = new DispatchOption("A", UUID.randomUUID(), "TRAM-GUI", UUID.randomUUID(), "TRAM-NHAN", 0.0, 0.0,
                5, false, 0, 8, 0, T0, T0, T0, 34_000L, 0L, false, 20, false, null);
        var e = new DispatchExplanation(List.of(near, option("B", 0, 34_000, false, 0)));
        assertEquals(List.of("A đi đường bộ ít hơn B 6 phút."), e.fallback().reasons());
        assertEquals(List.of("Trạm của B ít bận hơn trạm của A (0% so với 20%)."), e.fallback().tradeoffs());
    }

    @Test
    void promptCarriesOnlyTheNumbersNeededAndSurvivesRedaction() {
        var e = new DispatchExplanation(tradeoff);
        String prompt = e.optionsText() + e.comparisonsText();
        assertFalse(prompt.contains("TRAM"), prompt);
        assertFalse(prompt.contains(tradeoff.get(0).pickupStationId().toString()));
        assertFalse(prompt.contains("C"), prompt);
        assertTrue(prompt.contains("A: giao 13:34 10/12, giá 72,000 VND, trạm đã đặt 66%"), prompt);
        assertEquals(prompt, PersonalDataRedactor.redact(prompt, false), "không được che nhầm giá hay giờ");
    }

    @Test
    void adviceIsAuditedToCompareWithTheApprovedPair() {
        aiSays("{\"preferred\":\"B\",\"reasons\":[2]}");
        service.explain(actor, order);
        verify(audit).recordIndependently(eq(actor), eq("DISPATCH_ADVICE"), eq("ORDER"), eq(order.toString()),
                contains("recommended=" + tradeoff.get(0).pickupStationId()));
    }
}

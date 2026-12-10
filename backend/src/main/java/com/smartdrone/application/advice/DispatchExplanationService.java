package com.smartdrone.application.advice;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import com.smartdrone.application.admin.AuditService;
import com.smartdrone.application.ai.AiDataBlock;
import com.smartdrone.application.ai.AiResult;
import com.smartdrone.application.ai.AiService;
import com.smartdrone.application.ai.AiSource;
import com.smartdrone.application.ai.AiTask;
import com.smartdrone.application.ai.AiUsage;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.domain.enums.RoleName;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Ý kiến của AI về các phương án điều phối. Phương án đề xuất luôn do thuật toán chọn; AI chọn khác thì chỉ hiện là
 * ý kiến khác. AI tắt/lỗi thì dùng lời giải thích do Java viết. Lỗi quyền, hạn mức không bị che.
 * Không mở transaction ở đây: gọi AI có thể mất hàng chục giây, không được giữ kết nối DB.
 */
@Service
@PreAuthorize("hasRole('DISPATCHER')")
public class DispatchExplanationService {
    private static final Set<ErrorCode> RECOVERABLE = Set.of(ErrorCode.AI_NOT_CONFIGURED, ErrorCode.AI_TIMEOUT,
            ErrorCode.AI_PROVIDER_UNAVAILABLE, ErrorCode.AI_RESPONSE_INVALID);

    private final DispatchAdviceService advice;
    private final AiService ai;
    private final AuditService audit;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();

    public DispatchExplanationService(DispatchAdviceService advice, AiService ai, AuditService audit, Clock clock) {
        this.advice = advice;
        this.ai = ai;
        this.audit = audit;
        this.clock = clock;
    }

    /** Tính lại phương án rồi giải thích; result kèm bảng phương án để chữ cái trong lời giải thích luôn khớp. */
    public AiResult explain(UUID actorId, UUID orderId) {
        var dispatch = advice.options(actorId, orderId);
        if (dispatch.options().isEmpty()) {
            return envelope(dispatch, new DispatchExplanation.Conclusion(null,
                    List.of("Không có cặp trạm gần nào dùng được."), List.of()), "RULES", null, null);
        }
        var explanation = new DispatchExplanation(dispatch.options());
        DispatchExplanation.Conclusion conclusion = null;
        AiResult generated = null;
        String fallbackReason = null;
        if (explanation.hasAlternative()) {
            try {
                generated = ai.run(actorId, RoleName.DISPATCHER, AiTask.DISPATCH_ADVICE, List.of(
                        new AiDataBlock("dispatch_options", explanation.optionsText()),
                        new AiDataBlock("comparisons", explanation.comparisonsText())));
                if (generated.degraded()) fallbackReason = generated.fallbackReason();
                else {
                    conclusion = explanation.verify(generated.result()).orElse(null);
                    if (conclusion == null) fallbackReason = ErrorCode.AI_RESPONSE_INVALID.name();
                }
            } catch (ApiException ex) {
                if (ex.getErrorCode() == null || !RECOVERABLE.contains(ex.getErrorCode())) throw ex;
                fallbackReason = ex.getErrorCode().name();
            }
        }
        String mode = conclusion != null ? "AI_VERIFIED" : fallbackReason != null ? "DETERMINISTIC_FALLBACK" : "RULES";
        if (conclusion == null) conclusion = explanation.fallback();
        record(actorId, orderId, dispatch.options(), conclusion.preferred(), mode);
        return envelope(dispatch, conclusion, mode, generated, fallbackReason);
    }

    /** Lưu phương án đề xuất và ý kiến AI để sau này so với cặp trạm được duyệt. */
    private void record(UUID actorId, UUID orderId, List<DispatchOption> options, String preferred, String mode) {
        audit.recordIndependently(actorId, "DISPATCH_ADVICE", "ORDER", orderId.toString(),
                "mode=" + mode + " recommended=" + pair(options.getFirst()) + " preferred="
                        + options.stream().filter(o -> o.label().equals(preferred)).findFirst()
                        .map(DispatchExplanationService::pair).orElse("-"));
    }

    private static String pair(DispatchOption o) {
        return o.pickupStationId() + ">" + o.dropoffStationId();
    }

    private AiResult envelope(DispatchAdviceService.DispatchOptions dispatch, DispatchExplanation.Conclusion c,
                              String mode, AiResult generated, String fallbackReason) {
        ObjectNode result = json.createObjectNode();
        result.put("mode", mode);
        result.put("recommended", dispatch.options().isEmpty() ? null : dispatch.options().getFirst().label());
        result.put("preferred", c.preferred());
        result.set("reasons", json.valueToTree(c.reasons()));
        result.set("tradeoffs", json.valueToTree(c.tradeoffs()));
        result.set("dispatch", json.valueToTree(dispatch));
        AiSource source = switch (mode) {
            case "AI_VERIFIED" -> generated.source();
            case "DETERMINISTIC_FALLBACK" -> AiSource.FALLBACK;
            default -> AiSource.FORMULA;
        };
        return new AiResult(result, generated == null ? null : generated.model(),
                generated != null && generated.mock(), source == AiSource.FALLBACK, source,
                generated == null ? AiUsage.NONE : generated.usage(),
                generated == null ? UUID.randomUUID() : generated.requestId(), clock.instant(), fallbackReason);
    }
}

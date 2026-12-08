package com.smartdrone.api.error;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;
import com.smartdrone.application.common.TraceContext;

// Đổi mọi lỗi thành JSON chuẩn (ProblemDetail + code + message + traceId).
// "message" được giữ để web hiện tại (apiClient.ts) đọc được lỗi như trước.
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Đổi lỗi nghiệp vụ ApiException thành JSON lỗi chuẩn (code, message, traceId) đúng HTTP status. */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Object> handleApiException(ApiException ex) {
        if (ex.getErrorCode() != null) {
            return build(ex.getErrorCode(), ex.getMessage(), null);
        }
        // Lỗi chung kiểu ApiException(HttpStatus, message): code lấy theo tên status.
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(ex.getStatus(), ex.getMessage());
        problem.setTitle(ex.getStatus().getReasonPhrase());
        problem.setProperty("code", ex.getStatus().name());
        problem.setProperty("message", ex.getMessage());
        problem.setProperty("traceId", TraceContext.current());
        return respond(problem);
    }

    // Task 2.6 dùng @PreAuthorize: AccessDeniedException phải ra 403 chứ không phải 500.
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex) {
        return build(ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.getDefaultMessage(), null);
    }

    /** Lỗi xác thực lọt tới controller: trả 401 AUTH_REQUIRED. */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Object> handleAuthentication(AuthenticationException ex) {
        return build(ErrorCode.AUTH_REQUIRED, ErrorCode.AUTH_REQUIRED.getDefaultMessage(), null);
    }

    // Lưới an toàn cho lỗi database mà service chưa tự bắt (task 2.4): trả 409/412 thay vì 500.
    // Service nào cần thông báo riêng (vd: EMAIL_ALREADY_EXISTS) vẫn tự bắt và ném ApiException như cũ.
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Object> handleOptimisticLock(OptimisticLockingFailureException ex) {
        log.warn("Xung đột phiên bản dữ liệu: {}", ex.getMessage());
        return build(ErrorCode.VERSION_CONFLICT, ErrorCode.VERSION_CONFLICT.getDefaultMessage(), null);
    }

    // Deadlock, hết thời gian chờ khóa... (lớp cha của lỗi optimistic lock ở trên).
    @ExceptionHandler(ConcurrencyFailureException.class)
    public ResponseEntity<Object> handleConcurrency(ConcurrencyFailureException ex) {
        log.warn("Xung đột truy cập đồng thời: {}", ex.getMessage());
        return build(ErrorCode.DATA_CONFLICT, ErrorCode.DATA_CONFLICT.getDefaultMessage(), null);
    }

    // Trùng unique, vi phạm khóa ngoại/ràng buộc. Không trả chi tiết SQL ra ngoài.
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleDataIntegrity(DataIntegrityViolationException ex) {
        log.warn("Vi phạm ràng buộc dữ liệu: {}", ex.getMostSpecificCause().getMessage());
        return build(ErrorCode.DATA_CONFLICT, ErrorCode.DATA_CONFLICT.getDefaultMessage(), null);
    }

    /** Lỗi không lường trước: ghi log kèm traceId, trả 500 với thông báo chung, không lộ chi tiết nội bộ. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex) {
        String traceId = TraceContext.current();
        log.error("Lỗi không mong đợi, traceId={}", traceId, ex);
        // Không trả chi tiết lỗi nội bộ ra ngoài.
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                ErrorCode.INTERNAL_ERROR.getStatus(), ErrorCode.INTERNAL_ERROR.getDefaultMessage());
        problem.setTitle(ErrorCode.INTERNAL_ERROR.getDefaultMessage());
        problem.setProperty("code", ErrorCode.INTERNAL_ERROR.name());
        problem.setProperty("message", ErrorCode.INTERNAL_ERROR.getDefaultMessage());
        problem.setProperty("traceId", traceId);
        return respond(problem);
    }

    /** Lỗi validate body (@Valid): trả 400 kèm danh sách lỗi theo từng trường. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> Map.of(
                        "field", fe.getField(),
                        "message", fe.getDefaultMessage() == null ? "Không hợp lệ" : fe.getDefaultMessage()))
                .toList();
        String detail = errors.isEmpty() ? ErrorCode.VALIDATION_ERROR.getDefaultMessage() : errors.get(0).get("message");
        return build(ErrorCode.VALIDATION_ERROR, detail, errors);
    }

    /** Body không đọc được (JSON sai cú pháp, sai kiểu): trả 400 VALIDATION_ERROR. */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return build(ErrorCode.VALIDATION_ERROR, "Nội dung yêu cầu không phải JSON hợp lệ", null);
    }

    // Lỗi MVC chuẩn (405, 404, 415...) cũng được bổ sung code/message/traceId.
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (body instanceof ProblemDetail problem) {
            if (problem.getProperties() == null || !problem.getProperties().containsKey("code")) {
                problem.setProperty("code", "REQUEST_ERROR");
            }
            problem.setProperty("message", problem.getDetail());
            problem.setProperty("traceId", TraceContext.current());
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
    }

    /** Dựng ProblemDetail chuẩn từ mã lỗi, nội dung và danh sách lỗi theo trường (nếu có). */
    private ResponseEntity<Object> build(ErrorCode code, String detail, List<Map<String, String>> errors) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.getStatus(), detail);
        problem.setTitle(code.getDefaultMessage());
        problem.setProperty("code", code.name());
        problem.setProperty("message", detail);
        problem.setProperty("traceId", TraceContext.current());
        if (errors != null) {
            problem.setProperty("errors", errors);
        }
        return respond(problem);
    }

    /** Trả ProblemDetail với Content-Type application/problem+json. */
    private ResponseEntity<Object> respond(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(problem);
    }
}

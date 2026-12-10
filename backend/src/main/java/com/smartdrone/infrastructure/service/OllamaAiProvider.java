package com.smartdrone.infrastructure.service;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.smartdrone.application.ai.AiProperties;
import com.smartdrone.application.ai.AiProvider;
import com.smartdrone.application.ai.AiRequest;
import com.smartdrone.application.ai.AiResponse;
import com.smartdrone.application.ai.AiSource;
import com.smartdrone.application.ai.AiUsage;
import com.smartdrone.application.common.ApiException;
import com.smartdrone.application.common.ErrorCode;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Gọi Ollama chạy cục bộ qua POST /api/chat (không SDK, không cần khóa). Dữ liệu không rời khỏi máy chạy Ollama.
 * Chỉ dẫn hệ thống nằm ở message role=system, dữ liệu ở message role=user (không bao giờ nối vào chỉ dẫn).
 * Ép trả JSON bằng format=json; nội dung vẫn được AiOutputValidator kiểm schema như với Gemini.
 *
 * Không retry: lỗi thường gặp là Ollama chưa chạy hoặc chưa tải model (retry vô ích), còn quá hạn thì retry chỉ làm
 * người dùng chờ gấp đôi. Số câu hỏi gửi cùng lúc bị giới hạn bởi maxConcurrent; chờ quá queueTimeout thì báo bận.
 * Không ghi nội dung prompt hay câu trả lời vào log.
 */
public class OllamaAiProvider implements AiProvider {
    private static final Logger log = LoggerFactory.getLogger(OllamaAiProvider.class);

    private final AiProperties.Ollama cfg;
    private final RestClient client;
    private final Clock clock;
    private final Semaphore slots;
    private final ObjectMapper mapper = new ObjectMapper();

    /** Tạo provider với HTTP client có timeout kết nối/đọc và hàng chờ giới hạn số câu hỏi đồng thời. */
    public OllamaAiProvider(AiProperties.Ollama cfg, Clock clock) {
        this.cfg = cfg;
        this.clock = clock;
        this.slots = new Semaphore(cfg.maxConcurrent(), true);
        HttpClient http = HttpClient.newBuilder().connectTimeout(cfg.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(cfg.readTimeout());
        this.client = RestClient.builder().requestFactory(factory).baseUrl(trimSlash(cfg.baseUrl())).build();
    }

    /** Chờ lượt (nếu đang có đủ maxConcurrent câu hỏi), gọi Ollama, đổi lỗi thành mã AI_* và đọc kết quả. */
    @Override
    public AiResponse generate(AiRequest request) {
        if (!acquire()) {
            log.warn("Ollama đang bận: đã có {} câu hỏi đang xử lý, chờ quá {}", cfg.maxConcurrent(), cfg.queueTimeout());
            throw new ApiException(ErrorCode.AI_RATE_LIMITED);
        }
        try {
            return call(request);
        } finally {
            slots.release();
        }
    }

    /** Lấy một lượt gọi; false nếu chờ quá queueTimeout. */
    private boolean acquire() {
        try {
            return slots.tryAcquire(cfg.queueTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
        }
    }

    private record Raw(HttpStatusCode status, String body) { }

    /** Một lần gọi /api/chat. */
    private AiResponse call(AiRequest request) {
        String body = buildBody(request);
        long start = System.nanoTime();
        Raw raw;
        try {
            raw = client.post().uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((req, res) -> new Raw(res.getStatusCode(),
                            new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (ResourceAccessException ex) {
            if (isTimeout(ex)) {
                log.warn("Ollama quá hạn {}: model={}", cfg.readTimeout(), cfg.model());
                throw new ApiException(ErrorCode.AI_TIMEOUT);
            }
            log.warn("Không kết nối được Ollama tại {} (đã chạy Ollama chưa?)", cfg.baseUrl());
            throw new ApiException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
        } catch (RestClientException | java.io.UncheckedIOException ex) {
            log.warn("Gọi Ollama lỗi: {}", ex.getClass().getSimpleName());
            throw new ApiException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
        }
        long latencyMs = (System.nanoTime() - start) / 1_000_000;
        int s = raw.status().value();
        if (s == 404) {
            // Ollama trả 404 khi chưa tải model. Chi tiết lỗi của Ollama không trả ra ngoài.
            log.warn("Ollama chưa có model {}: chạy 'ollama pull {}'", cfg.model(), cfg.model());
            throw new ApiException(ErrorCode.AI_NOT_CONFIGURED);
        }
        if (!raw.status().is2xxSuccessful()) {
            log.warn("Ollama lỗi HTTP {}: model={}", s, cfg.model());
            throw new ApiException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
        }
        return parse(request, raw.body(), latencyMs);
    }

    /** Dựng body /api/chat: message system và user tách riêng, ép JSON, giới hạn token, cửa sổ ngữ cảnh. */
    String buildBody(AiRequest r) {
        ObjectNode root = mapper.createObjectNode();
        root.put("model", cfg.model());
        root.put("stream", false);
        root.put("format", "json");
        root.put("keep_alive", cfg.keepAlive().toSeconds() + "s");
        ArrayNode messages = root.putArray("messages");
        messages.addObject().put("role", "system").put("content", r.systemInstruction());
        messages.addObject().put("role", "user").put("content", String.join("\n\n", r.contentParts()));
        ObjectNode options = root.putObject("options");
        options.put("temperature", cfg.temperature());
        options.put("num_predict", Math.min(r.maxOutputTokens(), cfg.maxOutputTokens()));
        // Mặc định của Ollama chỉ 2048-4096 token và cắt bớt đầu prompt mà không báo; quy tắc + dữ liệu đơn dễ vượt.
        options.put("num_ctx", cfg.contextTokens());
        return mapper.writeValueAsString(root);
    }

    /** Đọc phản hồi: lấy nội dung câu trả lời và số token; bị cắt giữa chừng hoặc sai cấu trúc thì AI_RESPONSE_INVALID. */
    private AiResponse parse(AiRequest request, String raw, long latencyMs) {
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.AI_RESPONSE_INVALID);
        }
        if (root.hasNonNull("error")) throw new ApiException(ErrorCode.AI_RESPONSE_INVALID);
        String doneReason = root.path("done_reason").asString("");
        if (doneReason.equals("length")) {
            log.warn("Ollama hết max-output-tokens trước khi trả lời xong: model={}", cfg.model());
            throw new ApiException(ErrorCode.AI_RESPONSE_INVALID); // JSON bị cắt dở
        }
        String text = root.path("message").path("content").asString("");
        if (text.isBlank()) throw new ApiException(ErrorCode.AI_RESPONSE_INVALID);
        int in = root.path("prompt_eval_count").asInt(0);
        int out = root.path("eval_count").asInt(0);
        return new AiResponse(request.requestId(), text.strip(), cfg.model(), AiSource.PROVIDER, false,
                new AiUsage(in, out, in + out), latencyMs, clock.instant());
    }

    /** Lỗi có phải do hết thời gian chờ không (xét cả các nguyên nhân lồng bên trong). */
    private static boolean isTimeout(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof HttpTimeoutException || c instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    /** Bỏ dấu / ở cuối URL. */
    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}

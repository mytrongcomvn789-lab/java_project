package com.smartdrone.api.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import com.smartdrone.application.ai.AiProvider;
import com.smartdrone.application.auth.AccessTokenIssuer;
import com.smartdrone.domain.entity.User;
import com.smartdrone.domain.enums.RoleName;
import com.smartdrone.infrastructure.persistence.RoleRepository;
import com.smartdrone.infrastructure.persistence.UserRepository;
import com.smartdrone.infrastructure.service.OllamaAiProvider;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Chọn provider OLLAMA nhưng Ollama không chạy: backend vẫn khởi động, AI trả 503 AI_PROVIDER_UNAVAILABLE rõ ràng
 * (không 500, không treo) và các API không dùng AI vẫn hoạt động.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ai-ollama-down-test;MODE=MSSQLServer;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.jwt.key=apddmp-ai-ollama-down-signing-key-over-32-characters",
        "smartdrone.ai.provider=OLLAMA",
        "smartdrone.ai.ollama.base-url=http://127.0.0.1:1",
        "smartdrone.ai.ollama.connect-timeout=PT2S",
        "smartdrone.ai.fallback-enabled=false",
        "logging.level.com.smartdrone.api.filter.RequestLoggingFilter=WARN"
})
@ActiveProfiles("h2")
class AiOllamaUnavailableIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @LocalServerPort int port;
    @Autowired AiProvider provider;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired AccessTokenIssuer tokens;

    @Test
    void ollamaDownGivesClear503AndRestOfSystemKeepsWorking() throws Exception {
        assertInstanceOf(OllamaAiProvider.class, provider);
        User u = users.saveAndFlush(new User(UUID.randomUUID() + "@ai.test", "x", "t",
                roles.findByName(RoleName.CUSTOMER).orElseThrow()));
        String token = tokens.issue(u);
        var http = HttpClient.newHttpClient();

        var chat = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ai/chat"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString("{\"message\":\"Gửi hàng tối đa bao nhiêu kg?\"}")).build();
        HttpResponse<String> r = http.send(chat, HttpResponse.BodyHandlers.ofString());
        assertEquals(503, r.statusCode(), r.body());
        JsonNode body = JSON.readTree(r.body());
        assertEquals("AI_PROVIDER_UNAVAILABLE", body.get("code").asString());
        assertFalse(r.body().contains("127.0.0.1:1"), "không lộ địa chỉ Ollama ra ngoài");

        var orders = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/orders"))
                .header("Authorization", "Bearer " + token).timeout(Duration.ofSeconds(10)).GET().build();
        assertEquals(200, http.send(orders, HttpResponse.BodyHandlers.ofString()).statusCode(),
                "AI lỗi không được làm hỏng nghiệp vụ khác");
    }
}

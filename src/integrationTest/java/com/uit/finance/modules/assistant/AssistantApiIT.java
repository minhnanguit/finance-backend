package com.uit.finance.modules.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.uit.finance.ApiClient;
import com.uit.finance.TestIdentityProvider;
import com.uit.finance.TestcontainersConfiguration;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * Endpoint thật, token có chữ ký thật; Gemini được thay bằng một HTTP server nhỏ trong JVM trả câu
 * trả lời dựng sẵn, nên đi qua cả {@code GeminiInterpreter} (ADR-010).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class AssistantApiIT {

  private static final String PATH = "/api/v1/assistant/parse-transaction";
  private static final String QUOTA_PATH = "/api/v1/assistant/quota";
  private static final int DAILY_LIMIT = 2;
  private static final String SECRET_TEXT = "an pho bi mat 45 nghin";

  private static final HttpServer GEMINI = startGemini();
  private static final AtomicInteger STATUS = new AtomicInteger(200);
  private static final AtomicReference<String> REPLY = new AtomicReference<>("");
  private static final AtomicReference<String> LAST_KEY = new AtomicReference<>();

  @LocalServerPort int port;
  @Autowired StringRedisTemplate redis;

  private ApiClient api;

  private static HttpServer startGemini() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/",
          exchange -> {
            LAST_KEY.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            exchange.getRequestBody().readAllBytes();
            byte[] body = REPLY.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(STATUS.get(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @AfterAll
  static void stopGemini() {
    GEMINI.stop(0);
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    TestIdentityProvider idp = TestIdentityProvider.instance();
    registry.add("app.security.issuer-uri", () -> TestIdentityProvider.ISSUER);
    registry.add("app.security.jwk-set-uri", idp::jwkSetUri);
    registry.add("app.security.audience", () -> TestIdentityProvider.AUDIENCE);
    registry.add(
        "app.assistant.gemini.base-url", () -> "http://127.0.0.1:" + GEMINI.getAddress().getPort());
    registry.add("app.assistant.gemini.api-key", () -> "test-key");
    registry.add("app.assistant.quota.daily-limit", () -> DAILY_LIMIT);
    registry.add("app.assistant.budget.per-minute", () -> 1000);
  }

  @BeforeEach
  void client() {
    api = new ApiClient(port);
    STATUS.set(200);
  }

  private String token() {
    String subject = "sub-" + UUID.randomUUID();
    return TestIdentityProvider.instance().validToken(subject, subject + "@example.com", "Tester");
  }

  private static Map<String, Object> request(String text) {
    return Map.of(
        "text",
        text,
        "today",
        "2026-11-29",
        "timeZone",
        "Asia/Ho_Chi_Minh",
        "categories",
        List.of(Map.of("id", "food", "name", "Ăn uống", "kind", "EXPENSE")),
        "accounts",
        List.of(Map.of("id", "cash", "name", "Tiền mặt", "currency", "VND")));
  }

  /** Câu trả lời kiểu Gemini: JSON của giao dịch nằm trong một chuỗi ở candidates[0]. */
  private static String geminiReply(String transactionsJson) {
    String escaped = transactionsJson.replace("\\", "\\\\").replace("\"", "\\\"");
    return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"" + escaped + "\"}]}}]}";
  }

  private ResponseEntity<String> post(String token, Object body) {
    return api.post(PATH, body, UUID.randomUUID().toString(), token);
  }

  @Test
  @DisplayName("tách được giao dịch, kiểm lại id lạ, gửi khoá qua header, không log câu nói")
  void parsesTransaction(CapturedOutput output) {
    REPLY.set(
        geminiReply(
            "{\"transactions\":[{\"type\":\"EXPENSE\",\"amount\":\"45000\",\"categoryId\":\"c1\","
                + "\"accountId\":\"invented\",\"occurredOn\":\"2026-11-28\",\"note\":\"Ăn phở\"}]}"));

    ResponseEntity<String> response = post(token(), request(SECRET_TEXT));

    assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
    JsonNode tx = api.json(response).get("transactions").get(0);
    assertThat(tx.get("type").asString()).isEqualTo("EXPENSE");
    assertThat(tx.get("amountMinor").asLong()).isEqualTo(45_000L);
    assertThat(tx.get("currency").asString()).isEqualTo("VND");
    assertThat(tx.get("categoryId").asString()).isEqualTo("food");
    assertThat(tx.get("accountId").isNull()).isTrue();
    assertThat(tx.get("occurredOn").asString()).isEqualTo("2026-11-28");
    assertThat(LAST_KEY.get()).isEqualTo("test-key");
    assertThat(output.getAll()).doesNotContain(SECRET_TEXT).doesNotContain("test-key");
  }

  @Test
  @DisplayName("response không nằm lại trong Redis của bộ lọc idempotency")
  void responseIsNotStoredInRedis() {
    REPLY.set(geminiReply("{\"transactions\":[]}"));
    String key = UUID.randomUUID().toString();

    ResponseEntity<String> response = api.post(PATH, request("cà phê 30k"), key, token());

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(redis.keys("idem:*" + key)).isEmpty();
  }

  @Test
  @DisplayName("Gemini lỗi thì trả 503 assistant.unavailable")
  void geminiErrorIsUnavailable() {
    STATUS.set(500);
    REPLY.set("{\"error\":{}}");

    ResponseEntity<String> response = post(token(), request("cà phê 30k"));

    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(api.json(response).get("code").asString()).isEqualTo("assistant.unavailable");
  }

  @Test
  @DisplayName("câu trả lời không phải JSON hợp lệ thì trả 503")
  void brokenJsonIsUnavailable() {
    REPLY.set(geminiReply("không phải json"));

    assertThat(post(token(), request("cà phê 30k")).getStatusCode().value()).isEqualTo(503);
  }

  private JsonNode quota(String token) {
    ResponseEntity<String> response = api.get(QUOTA_PATH, token);
    assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
    return api.json(response);
  }

  @Test
  @DisplayName("hết hạn mức ngày thì 429 assistant.quota_exceeded và GET quota báo còn 0")
  void dailyQuota() {
    REPLY.set(geminiReply("{\"transactions\":[]}"));
    String token = token();
    assertThat(quota(token).get("remaining").asInt()).isEqualTo(2);

    JsonNode first = api.json(post(token, request("cà phê 30k")));
    assertThat(first.get("quota").get("remaining").asInt()).isEqualTo(1);
    assertThat(post(token, request("cà phê 30k")).getStatusCode().value()).isEqualTo(200);
    ResponseEntity<String> third = post(token, request("cà phê 30k"));

    assertThat(third.getStatusCode().value()).isEqualTo(429);
    assertThat(api.json(third).get("code").asString()).isEqualTo("assistant.quota_exceeded");
    JsonNode after = quota(token);
    assertThat(after.get("remaining").asInt()).isZero();
    assertThat(after.get("limit").asInt()).isEqualTo(DAILY_LIMIT);
    assertThat(OffsetDateTime.parse(after.get("resetAt").asString()).toInstant())
        .isAfter(Instant.now());
  }

  @Test
  @DisplayName("Gemini lỗi thì không mất lượt")
  void failureDoesNotCostQuota() {
    STATUS.set(500);
    REPLY.set("{}");
    String token = token();

    assertThat(post(token, request("cà phê 30k")).getStatusCode().value()).isEqualTo(503);

    assertThat(quota(token).get("used").asInt()).isZero();
  }

  @Test
  @DisplayName("gọi quá nhanh thì 429 request.rate_limited kèm Retry-After, khác mã hết hạn mức")
  void perMinuteLimit() {
    REPLY.set(geminiReply("{\"transactions\":[]}"));
    String token = token();
    ResponseEntity<String> last = null;
    for (int i = 0; i < 11; i++) { // 11 lần: dù vắt qua ranh giới phút vẫn có một cửa sổ quá 5
      last = post(token, request("cà phê 30k"));
      if ("request.rate_limited".equals(api.json(last).path("code").asString(""))) {
        break;
      }
    }

    assertThat(last.getStatusCode().value()).isEqualTo(429);
    assertThat(api.json(last).get("code").asString()).isEqualTo("request.rate_limited");
    assertThat(last.getHeaders().getFirst("Retry-After")).isNotNull();
  }

  @Test
  @DisplayName("câu quá 500 ký tự bị từ chối 400")
  void tooLongTextIsRejected() {
    ResponseEntity<String> response = post(token(), request("a".repeat(501)));

    assertThat(response.getStatusCode().value()).isEqualTo(400);
  }

  @Test
  @DisplayName("không có token thì 401")
  void requiresToken() {
    assertThat(api.post(PATH, request("cà phê 30k")).getStatusCode().value()).isEqualTo(401);
  }
}

package com.uit.finance.modules.assistant.adapter.out.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sun.net.httpserver.HttpServer;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Budget;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Gemini;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Quota;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter.InterpretRequest;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter.Interpretation;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.ChoiceCodes;
import com.uit.finance.modules.assistant.domain.model.InterpretedTransaction;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GeminiInterpreterTest {

  private static final String CATEGORY_ID = "5f1c0000-0000-7000-8000-000000000001";
  private static final String REPLY =
      "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"transactions\\\":[{"
          + "\\\"type\\\":\\\"EXPENSE\\\",\\\"amount\\\":\\\"12.5\\\","
          + "\\\"currency\\\":\\\"USD\\\",\\\"categoryId\\\":\\\"c1\\\"}]}\"}]}}],\"usageMetadata\":{\"promptTokenCount\":300,\"candidatesTokenCount\":40,"
          + "\"thoughtsTokenCount\":5}}";

  private final AtomicReference<String> sent = new AtomicReference<>("");
  private volatile Duration pauseBetweenBytes = Duration.ZERO;
  private final AtomicInteger calls = new AtomicInteger();
  private volatile int status = 200;
  private volatile String retryAfter;
  private Instant now = Instant.parse("2026-12-02T03:00:00Z");
  private final Clock clock =
      new Clock() {
        @Override
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return now;
        }
      };
  private HttpServer server;
  private GeminiInterpreter interpreter;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.createContext(
        "/",
        exchange -> {
          sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] body = REPLY.getBytes(StandardCharsets.UTF_8);
          calls.incrementAndGet();
          if (retryAfter != null) {
            exchange.getResponseHeaders().add("Retry-After", retryAfter);
          }
          exchange.sendResponseHeaders(status, body.length);
          try (var out = exchange.getResponseBody()) {
            for (byte b : body) {
              out.write(b);
              if (!pauseBetweenBytes.isZero()) {
                out.flush();
                Thread.sleep(pauseBetweenBytes);
              }
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
    server.start();
    interpreter = interpreter("test-key", true, 2);
  }

  private GeminiInterpreter interpreter(String key, boolean enabled, int maxConcurrent) {
    return new GeminiInterpreter(
        new AssistantProperties(
            enabled,
            maxConcurrent,
            new Quota(20, ZoneId.of("Asia/Ho_Chi_Minh")),
            new Budget(8, 200, ZoneId.of("America/Los_Angeles")),
            new Gemini(
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "test-model",
                key,
                Duration.ofSeconds(1),
                Duration.ofSeconds(4),
                Duration.ofSeconds(1),
                0)),
        JsonMapper.builder().build(),
        clock);
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  private Reason reasonOf(GeminiInterpreter target) {
    AssistantUnavailableException error =
        catchThrowableOfType(
            AssistantUnavailableException.class, () -> target.interpret(request()));
    assertThat(error).isNotNull();
    return error.reason();
  }

  private static InterpretRequest request() {
    return new InterpretRequest(
        "ăn tối mười hai đô rưỡi",
        LocalDate.of(2026, 12, 2),
        null,
        ChoiceCodes.of(
            List.of(new CategoryChoice(CATEGORY_ID, "Ăn uống", TransactionKind.EXPENSE)),
            List.of(new AccountChoice("wallet-id", "Ví đô", "USD")),
            null));
  }

  @Test
  @DisplayName("gửi mã ngắn và danh sách tiền tệ, không gửi id thật")
  void sendsShortCodes() {
    Interpretation answer = interpreter.interpret(request());
    List<InterpretedTransaction> result = answer.transactions();

    assertThat(answer.usage().inputTokens()).isEqualTo(300);
    assertThat(answer.usage().outputTokens()).isEqualTo(45);

    assertThat(result).hasSize(1);
    assertThat(result.getFirst().amount()).isEqualTo("12.5");
    assertThat(result.getFirst().currency()).isEqualTo("USD");
    assertThat(result.getFirst().categoryCode()).isEqualTo("c1");
    assertThat(sent.get())
        .contains("\"c1\"", "\"a1\"", "\"VND\"", "\"USD\"", "\"OTHER\"")
        .doesNotContain(CATEGORY_ID)
        .doesNotContain("wallet-id");
  }

  @Test
  @DisplayName("trả lời nhỏ giọt vẫn bị cắt ở hạn chót tổng, không chờ theo timeout đọc")
  void tricklingReplyHitsTheDeadline() {
    pauseBetweenBytes = Duration.ofMillis(100);
    long started = System.nanoTime();

    assertThatThrownBy(() -> interpreter.interpret(request()))
        .isInstanceOf(AssistantUnavailableException.class);

    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
  }

  @Test
  @DisplayName("Gemini báo 429 thì ngừng gọi đúng Retry-After rồi gọi lại")
  void providerRateLimitPausesCalls() {
    status = 429;
    retryAfter = "120";
    assertThat(reasonOf(interpreter)).isEqualTo(Reason.PROVIDER);
    status = 200;

    now = now.plusSeconds(119);
    assertThat(reasonOf(interpreter)).isEqualTo(Reason.CIRCUIT_OPEN);
    assertThat(calls).hasValue(1);

    now = now.plusSeconds(2);
    assertThat(interpreter.interpret(request()).transactions()).hasSize(1);
  }

  @Test
  @DisplayName("429 không kèm Retry-After thì nghỉ 60 giây")
  void providerRateLimitWithoutHeader() {
    status = 429;
    reasonOf(interpreter);
    status = 200;

    now = now.plusSeconds(59);
    assertThat(reasonOf(interpreter)).isEqualTo(Reason.CIRCUIT_OPEN);
    now = now.plusSeconds(2);
    assertThat(interpreter.interpret(request()).transactions()).hasSize(1);
  }

  @Test
  @DisplayName("10 lần lỗi liền thì ngắt mạch, không gọi nữa")
  void repeatedFailuresOpenTheCircuit() {
    status = 500;
    for (int i = 0; i < 10; i++) {
      assertThat(reasonOf(interpreter)).isEqualTo(Reason.PROVIDER);
    }

    assertThat(reasonOf(interpreter)).isEqualTo(Reason.CIRCUIT_OPEN);
    assertThat(calls).hasValue(10);
  }

  @Test
  @DisplayName("quá số lời gọi đồng thời thì từ chối ngay, xong việc thì nhận lại")
  void tooManyConcurrentCalls() throws Exception {
    GeminiInterpreter single = interpreter("test-key", true, 1);
    pauseBetweenBytes = Duration.ofMillis(1);
    CompletableFuture<Interpretation> first =
        CompletableFuture.supplyAsync(() -> single.interpret(request()));
    while (calls.get() == 0) {
      Thread.sleep(5);
    }

    assertThat(reasonOf(single)).isEqualTo(Reason.BUSY);

    first.exceptionally(e -> null).get(5, TimeUnit.SECONDS);
    pauseBetweenBytes = Duration.ZERO;
    Thread.sleep(200);
    assertThat(single.interpret(request()).transactions()).hasSize(1);
  }

  @Test
  @DisplayName("tắt hoặc thiếu khoá thì không gọi")
  void disabledOrWithoutKey() {
    assertThat(reasonOf(interpreter("test-key", false, 1))).isEqualTo(Reason.DISABLED);
    assertThat(reasonOf(interpreter("", true, 1))).isEqualTo(Reason.NOT_CONFIGURED);
    assertThat(calls).hasValue(0);
  }
}

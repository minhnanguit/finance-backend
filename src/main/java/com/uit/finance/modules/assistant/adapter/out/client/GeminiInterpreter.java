package com.uit.finance.modules.assistant.adapter.out.client;

import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Gemini;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.Usage;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
import com.uit.finance.modules.assistant.domain.model.InterpretedTransaction;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.SlidingWindowType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Gọi Gemini {@code generateContent} ở chế độ JSON theo schema (ADR-010 §2). Mọi lỗi (thiếu khoá,
 * timeout, 4xx/5xx, JSON hỏng) thành {@link AssistantUnavailableException}: app sẽ dùng bộ đọc trên
 * máy. Khoá đi bằng header {@code x-goog-api-key}, không nằm trong URL để không lọt vào log.
 */
@Component
class GeminiInterpreter implements TransactionInterpreter {

  private static final Duration DEFAULT_PAUSE = Duration.ofSeconds(60);
  private static final Duration MAX_PAUSE = Duration.ofHours(1);

  private final boolean enabled;
  private final Gemini config;
  private final RestClient http;
  private final ObjectMapper json;
  private final Clock clock;
  private final CircuitBreaker circuit;
  private final Bulkhead bulkhead;

  /** Gemini báo hết giới hạn (429) thì không gọi tới thời điểm này. */
  private final AtomicReference<Instant> pausedUntil = new AtomicReference<>(Instant.MIN);

  GeminiInterpreter(AssistantProperties properties, ObjectMapper json, Clock clock) {
    this.enabled = properties.enabled();
    this.config = properties.gemini();
    this.json = json;
    this.clock = clock;
    this.circuit =
        CircuitBreaker.of(
            "gemini",
            CircuitBreakerConfig.custom()
                .slidingWindowType(SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(20)
                // Ít người dùng thì không đợi đủ 20 lần lỗi, mỗi lần 4,5 giây, mới ngắt.
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(3)
                .build());
    this.bulkhead =
        Bulkhead.of(
            "gemini",
            BulkheadConfig.custom()
                .maxConcurrentCalls(properties.maxConcurrent())
                .maxWaitDuration(Duration.ZERO)
                .build());
    SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
    requestFactory.setConnectTimeout(config.connectTimeout());
    requestFactory.setReadTimeout(config.readTimeout());
    this.http =
        RestClient.builder()
            .baseUrl(config.baseUrl())
            .requestFactory(requestFactory)
            .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {})
            .build();
  }

  @Override
  public void requireAvailable() {
    if (!enabled) {
      throw new AssistantUnavailableException(Reason.DISABLED, "disabled");
    }
    if (!config.configured()) {
      throw new AssistantUnavailableException(Reason.NOT_CONFIGURED, "not configured");
    }
  }

  @Override
  public Interpretation interpret(InterpretRequest request) {
    requireAvailable();
    if (clock.instant().isBefore(pausedUntil.get())) {
      throw new AssistantUnavailableException(Reason.CIRCUIT_OPEN, "provider rate limit");
    }
    if (!bulkhead.tryAcquirePermission()) {
      throw new AssistantUnavailableException(Reason.BUSY, "too many concurrent calls");
    }
    if (!circuit.tryAcquirePermission()) {
      bulkhead.releasePermission();
      throw new AssistantUnavailableException(Reason.CIRCUIT_OPEN, "circuit open");
    }
    long started = System.nanoTime();
    try {
      Interpretation answer = callWithDeadline(request);
      circuit.onSuccess(System.nanoTime() - started, TimeUnit.NANOSECONDS);
      return answer;
    } catch (RuntimeException e) {
      circuit.onError(System.nanoTime() - started, TimeUnit.NANOSECONDS, e);
      throw e;
    }
  }

  /**
   * Gọi trên một virtual thread riêng để luồng request chờ có hạn được. Chỗ của bulkhead chỉ trả
   * khi lời gọi thật sự kết thúc, không phải khi luồng request thôi chờ.
   */
  private Interpretation callWithDeadline(InterpretRequest request) {
    CompletableFuture<Interpretation> answer = new CompletableFuture<>();
    Thread call =
        Thread.startVirtualThread(
            () -> {
              try {
                answer.complete(callGemini(request));
              } catch (Throwable e) {
                answer.completeExceptionally(e);
              } finally {
                bulkhead.onComplete();
              }
            });
    try {
      return answer.get(config.deadline().toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      call.interrupt();
      throw providerFailure("deadline");
    } catch (InterruptedException e) {
      call.interrupt();
      Thread.currentThread().interrupt();
      throw providerFailure("interrupted");
    } catch (ExecutionException e) {
      if (e.getCause() instanceof AssistantUnavailableException unavailable) {
        throw unavailable;
      }
      throw new IllegalStateException("Gemini call failed", e.getCause());
    }
  }

  private static AssistantUnavailableException providerFailure(String detail) {
    return new AssistantUnavailableException(Reason.PROVIDER, detail);
  }

  private void pause(@Nullable String retryAfter) {
    Duration pause = DEFAULT_PAUSE;
    if (retryAfter != null && retryAfter.strip().matches("\\d{1,9}")) {
      pause = Duration.ofSeconds(Math.max(1, Long.parseLong(retryAfter.strip())));
    }
    Instant until = clock.instant().plus(pause.compareTo(MAX_PAUSE) > 0 ? MAX_PAUSE : pause);
    pausedUntil.accumulateAndGet(until, (a, b) -> a.isAfter(b) ? a : b);
  }

  private Interpretation callGemini(InterpretRequest request) {
    Map<String, Object> generationConfig = new LinkedHashMap<>();
    generationConfig.put("temperature", 0);
    generationConfig.put("responseMimeType", "application/json");
    generationConfig.put("responseSchema", GeminiPrompt.responseSchema(request));
    if (config.thinkingBudget() >= 0) {
      generationConfig.put("thinkingConfig", Map.of("thinkingBudget", config.thinkingBudget()));
    }
    Map<String, Object> body =
        Map.of(
            "systemInstruction",
            Map.of("parts", List.of(Map.of("text", GeminiPrompt.systemInstruction(request)))),
            "contents",
            List.of(Map.of("role", "user", "parts", List.of(Map.of("text", request.text())))),
            "generationConfig",
            generationConfig);
    JsonNode response;
    try {
      var entity =
          http.post()
              .uri("/v1beta/models/{model}:generateContent", config.model())
              .header("x-goog-api-key", config.apiKey())
              .contentType(MediaType.APPLICATION_JSON)
              .body(body)
              .retrieve()
              .toEntity(String.class);
      if (entity.getStatusCode().value() == 429) {
        pause(entity.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
      }
      if (!entity.getStatusCode().is2xxSuccessful() || entity.getBody() == null) {
        throw providerFailure("status " + entity.getStatusCode().value());
      }
      response = json.readTree(entity.getBody());
    } catch (RestClientException | JacksonException e) {
      throw providerFailure(e.getClass().getSimpleName());
    }
    JsonNode tokens = response.path("usageMetadata");
    return new Interpretation(
        parseCandidate(response),
        new Usage(
            config.model(),
            GeminiPrompt.VERSION,
            tokens.path("promptTokenCount").asInt(0),
            tokens.path("candidatesTokenCount").asInt(0)
                + tokens.path("thoughtsTokenCount").asInt(0)));
  }

  /** {@code candidates[0].content.parts[0].text} là chuỗi JSON theo schema. */
  private List<InterpretedTransaction> parseCandidate(JsonNode response) {
    JsonNode text = response.path("candidates").path(0).path("content").path("parts").path(0);
    if (!text.path("text").isString()) {
      throw providerFailure("empty candidate");
    }
    JsonNode payload;
    try {
      payload = json.readTree(text.path("text").asString());
    } catch (JacksonException e) {
      throw providerFailure("invalid json");
    }
    List<InterpretedTransaction> items = new ArrayList<>();
    for (JsonNode item : payload.path("transactions")) {
      items.add(
          new InterpretedTransaction(
              kindOf(textOrNull(item, "type")),
              textOrNull(item, "amount"),
              textOrNull(item, "currency"),
              textOrNull(item, "categoryId"),
              textOrNull(item, "accountId"),
              dateOrNull(textOrNull(item, "occurredOn")),
              textOrNull(item, "note"),
              textOrNull(item, "payee"),
              textOrNull(item, "fee"),
              textOrNull(item, "counterAccountId")));
    }
    return items;
  }

  private static TransactionKind kindOf(@Nullable String type) {
    return switch (type) {
      case "INCOME" -> TransactionKind.INCOME;
      case "TRANSFER" -> TransactionKind.TRANSFER;
      case null, default -> TransactionKind.EXPENSE;
    };
  }

  private static @Nullable String textOrNull(JsonNode item, String field) {
    JsonNode node = item.path(field);
    return node.isString() ? node.asString() : null;
  }

  private static @Nullable LocalDate dateOrNull(@Nullable String value) {
    if (value == null) {
      return null;
    }
    try {
      return LocalDate.parse(value);
    } catch (DateTimeParseException e) {
      return null;
    }
  }
}

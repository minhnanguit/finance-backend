package com.uit.finance.modules.assistant.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Budget;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Gemini;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Quota;
import com.uit.finance.modules.assistant.application.port.out.AssistantBudget;
import com.uit.finance.modules.assistant.application.port.out.AssistantQuota;
import com.uit.finance.shared.kernel.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/** Script Lua trên Redis thật, không cần Spring context. */
class RedisAssistantCountersIT {

  private static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
  private static LettuceConnectionFactory factory;
  private static StringRedisTemplate redis;

  private final UserId owner = new UserId(UUID.randomUUID());

  @BeforeAll
  static void start() {
    REDIS.start();
    factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
    factory.afterPropertiesSet();
    factory.start();
    redis = new StringRedisTemplate(factory);
  }

  @AfterAll
  static void stop() {
    factory.destroy();
    REDIS.stop();
  }

  @BeforeEach
  void clean() {
    redis.delete(redis.keys("assistant:*"));
  }

  private static AssistantProperties properties(int daily, int perMinute, int perDay) {
    return new AssistantProperties(
        true,
        8,
        new Quota(daily, ZoneId.of("Asia/Ho_Chi_Minh")),
        new Budget(perMinute, perDay, ZoneId.of("America/Los_Angeles")),
        new Gemini("http://localhost", "m", "k", Duration.ZERO, Duration.ZERO, Duration.ZERO, 0));
  }

  private static AssistantQuota quotaAt(String instant, int daily) {
    Clock clock = Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    return new RedisAssistantQuota(redis, properties(daily, 1, 1), clock);
  }

  private static AssistantBudget budgetAt(String instant, int perMinute, int perDay) {
    Clock clock = Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    return new RedisAssistantBudget(redis, properties(1, perMinute, perDay), clock);
  }

  @Test
  @DisplayName("hạn mức mở lại lúc 00:00 giờ Việt Nam và key có hạn sống")
  void resetsAtVietnamMidnight() {
    AssistantQuota before = quotaAt("2026-12-01T16:59:00Z", 1); // 23:59 ngày 01/12
    assertThat(before.take(owner)).isPresent();
    assertThat(before.take(owner)).isEmpty();
    assertThat(before.status(owner).resetAt().toInstant())
        .isEqualTo(Instant.parse("2026-12-01T17:00:00Z"));

    AssistantQuota after = quotaAt("2026-12-01T17:00:00Z", 1);
    assertThat(after.status(owner).remaining()).isEqualTo(1);
    assertThat(after.take(owner)).isPresent();
    assertThat(redis.keys("assistant:quota:*"))
        .hasSize(2)
        .allSatisfy(key -> assertThat(redis.getExpire(key)).isPositive());
  }

  @Test
  @DisplayName("hoàn lượt sau nửa đêm vẫn trả về đúng ngày đã trừ, không cho thêm lượt ngày mới")
  void refundAcrossMidnight() {
    AssistantQuota.Ticket ticket = quotaAt("2026-12-01T16:59:59Z", 1).take(owner).orElseThrow();
    AssistantQuota after = quotaAt("2026-12-01T17:00:01Z", 1);
    after.take(owner);

    after.refund(owner, ticket);

    assertThat(after.status(owner).used()).isEqualTo(1);
    assertThat(quotaAt("2026-12-01T16:59:59Z", 1).status(owner).used()).isZero();
    after.refund(owner, ticket);
    assertThat(quotaAt("2026-12-01T16:59:59Z", 1).status(owner).used()).isZero();
  }

  @Test
  @DisplayName("nhiều request song song không vượt hạn mức")
  void concurrentTakesNeverExceedTheLimit() throws Exception {
    AssistantQuota quota = quotaAt("2026-12-01T03:00:00Z", 3);
    Callable<Optional<AssistantQuota.Ticket>> take = () -> quota.take(owner);
    int granted = 0;
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Callable<Optional<AssistantQuota.Ticket>>> tasks =
          IntStream.range(0, 20).mapToObj(i -> take).toList();
      for (Future<Optional<AssistantQuota.Ticket>> result : pool.invokeAll(tasks)) {
        granted += result.get().isPresent() ? 1 : 0;
      }
    }

    assertThat(granted).isEqualTo(3);
    assertThat(quota.status(owner).used()).isEqualTo(3);
  }

  @Test
  @DisplayName("trần phút mở lại ở phút sau, trần ngày thì không; hoàn trả cả hai")
  void budgetWindows() {
    AssistantBudget first = budgetAt("2026-12-01T10:00:10Z", 1, 2);
    AssistantBudget.Ticket ticket = first.take().orElseThrow();
    assertThat(ticket.remainingToday()).isEqualTo(1);
    assertThat(first.take()).isEmpty();
    first.refund(ticket);
    assertThat(first.take()).isPresent();

    assertThat(budgetAt("2026-12-01T10:01:10Z", 1, 2).take()).isPresent();
    assertThat(budgetAt("2026-12-01T10:02:10Z", 1, 2).take()).isEmpty();
    assertThat(budgetAt("2026-12-02T08:00:00Z", 1, 2).take()).isPresent(); // 00:00 giờ Los Angeles
  }
}

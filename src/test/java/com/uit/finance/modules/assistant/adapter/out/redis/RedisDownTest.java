package com.uit.finance.modules.assistant.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Budget;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Gemini;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Quota;
import com.uit.finance.modules.assistant.application.port.out.AssistantQuota.Ticket;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.shared.kernel.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Không có Redis ở cổng 1: phải từ chối gọi AI, không được cho qua. */
class RedisDownTest {

  private static final AssistantProperties PROPERTIES =
      new AssistantProperties(
          true,
          8,
          new Quota(20, ZoneId.of("Asia/Ho_Chi_Minh")),
          new Budget(8, 200, ZoneId.of("America/Los_Angeles")),
          new Gemini("http://localhost", "m", "k", Duration.ZERO, Duration.ZERO, Duration.ZERO, 0));

  private final LettuceConnectionFactory factory = deadRedis();
  private final StringRedisTemplate redis = new StringRedisTemplate(factory);
  private final UserId owner = new UserId(UUID.randomUUID());

  private static LettuceConnectionFactory deadRedis() {
    LettuceConnectionFactory factory = new LettuceConnectionFactory("127.0.0.1", 1);
    factory.afterPropertiesSet();
    factory.start();
    return factory;
  }

  @AfterEach
  void close() {
    factory.destroy();
  }

  private static void assertCounterDown(ThrowingCallable call) {
    AssistantUnavailableException error =
        catchThrowableOfType(AssistantUnavailableException.class, call);
    assertThat(error).isNotNull();
    assertThat(error.reason()).isEqualTo(Reason.COUNTER_DOWN);
  }

  @Test
  @DisplayName("Redis lỗi thì hạn mức và trần đều từ chối, hoàn lượt thì không ném lỗi")
  void failsClosed() {
    RedisAssistantQuota quota = new RedisAssistantQuota(redis, PROPERTIES, Clock.systemUTC());
    RedisAssistantBudget budget = new RedisAssistantBudget(redis, PROPERTIES, Clock.systemUTC());

    assertCounterDown(() -> quota.take(owner));
    assertCounterDown(() -> quota.status(owner));
    assertCounterDown(budget::take);
    quota.refund(owner, new Ticket(LocalDate.EPOCH, new QuotaStatus(20, 1, OffsetDateTime.now())));
  }
}

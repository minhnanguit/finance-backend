package com.uit.finance.modules.assistant.adapter.out.redis;

import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Quota;
import com.uit.finance.modules.assistant.application.port.out.AssistantQuota;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.shared.kernel.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Đếm bằng script Lua nguyên tử nên nhiều instance vẫn đúng. Khác {@code RedisRateLimiter}: Redis
 * lỗi thì <b>từ chối</b>, vì không đếm được thì không được gọi AI.
 */
@Component
class RedisAssistantQuota implements AssistantQuota {

  private static final Logger log = LoggerFactory.getLogger(RedisAssistantQuota.class);
  private static final Duration KEY_TTL = Duration.ofDays(2);

  /** Trả số lượt đã dùng sau khi trừ, hoặc -1 khi đã hết. */
  private static final RedisScript<Long> TAKE =
      RedisScript.of(
          """
          local used = tonumber(redis.call('GET', KEYS[1]) or '0')
          if used >= tonumber(ARGV[1]) then
            return -1
          end
          used = redis.call('INCR', KEYS[1])
          if used == 1 then
            redis.call('EXPIRE', KEYS[1], ARGV[2])
          end
          return used
          """,
          Long.class);

  /** Không xuống dưới 0 và không tạo lại key đã hết hạn. */
  static final RedisScript<Long> GIVE_BACK =
      RedisScript.of(
          """
          for _, key in ipairs(KEYS) do
            if tonumber(redis.call('GET', key) or '0') > 0 then
              redis.call('DECR', key)
            end
          end
          return 1
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final Quota config;
  private final Clock clock;

  RedisAssistantQuota(StringRedisTemplate redis, AssistantProperties properties, Clock clock) {
    this.redis = redis;
    this.config = properties.quota();
    this.clock = clock;
  }

  @Override
  public Optional<Ticket> take(UserId owner) {
    LocalDate day = today();
    Long used;
    try {
      used =
          redis.execute(
              TAKE,
              List.of(key(owner, day)),
              Integer.toString(config.dailyLimit()),
              Long.toString(KEY_TTL.toSeconds()));
    } catch (DataAccessException e) {
      throw counterDown(e);
    }
    if (used == null) {
      throw new AssistantUnavailableException(Reason.COUNTER_DOWN, "quota counter");
    }
    return used < 0
        ? Optional.empty()
        : Optional.of(new Ticket(day, statusOf(day, used.intValue())));
  }

  @Override
  public void refund(UserId owner, Ticket ticket) {
    try {
      redis.execute(GIVE_BACK, List.of(key(owner, ticket.day())));
    } catch (DataAccessException e) {
      log.warn("assistant quota refund failed user={} ({})", owner, e.getClass().getSimpleName());
    }
  }

  @Override
  public QuotaStatus status(UserId owner) {
    LocalDate day = today();
    try {
      String used = redis.opsForValue().get(key(owner, day));
      return statusOf(day, used == null ? 0 : Integer.parseInt(used));
    } catch (DataAccessException e) {
      throw counterDown(e);
    }
  }

  private static AssistantUnavailableException counterDown(DataAccessException e) {
    return new AssistantUnavailableException(Reason.COUNTER_DOWN, e.getClass().getSimpleName());
  }

  private LocalDate today() {
    return LocalDate.ofInstant(clock.instant(), config.zone());
  }

  private QuotaStatus statusOf(LocalDate day, int used) {
    return new QuotaStatus(
        config.dailyLimit(), used, day.plusDays(1).atStartOfDay(config.zone()).toOffsetDateTime());
  }

  private static String key(UserId owner, LocalDate day) {
    return "assistant:quota:" + owner.value() + ':' + day;
  }
}

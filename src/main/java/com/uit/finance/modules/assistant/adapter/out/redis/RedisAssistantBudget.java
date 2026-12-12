package com.uit.finance.modules.assistant.adapter.out.redis;

import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Budget;
import com.uit.finance.modules.assistant.application.port.out.AssistantBudget;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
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

/** Cửa sổ cố định theo phút và theo ngày, kiểm và trừ cả hai trong một script Lua. */
@Component
class RedisAssistantBudget implements AssistantBudget {

  private static final Logger log = LoggerFactory.getLogger(RedisAssistantBudget.class);

  /** Trả số lượt đã dùng trong ngày sau khi trừ, hoặc -1 khi chạm một trong hai trần. */
  private static final RedisScript<Long> TAKE =
      RedisScript.of(
          """
          local minute = tonumber(redis.call('GET', KEYS[1]) or '0')
          local day = tonumber(redis.call('GET', KEYS[2]) or '0')
          if minute >= tonumber(ARGV[1]) or day >= tonumber(ARGV[2]) then
            return -1
          end
          if redis.call('INCR', KEYS[1]) == 1 then
            redis.call('EXPIRE', KEYS[1], ARGV[3])
          end
          day = redis.call('INCR', KEYS[2])
          if day == 1 then
            redis.call('EXPIRE', KEYS[2], ARGV[4])
          end
          return day
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final Budget config;
  private final Clock clock;

  RedisAssistantBudget(StringRedisTemplate redis, AssistantProperties properties, Clock clock) {
    this.redis = redis;
    this.config = properties.budget();
    this.clock = clock;
  }

  @Override
  public Optional<Ticket> take() {
    String minuteKey = "assistant:budget:minute:" + clock.millis() / 60_000;
    String dayKey = "assistant:budget:day:" + LocalDate.ofInstant(clock.instant(), config.zone());
    Long used;
    try {
      used =
          redis.execute(
              TAKE,
              List.of(minuteKey, dayKey),
              Integer.toString(config.perMinute()),
              Integer.toString(config.perDay()),
              Long.toString(Duration.ofMinutes(2).toSeconds()),
              Long.toString(Duration.ofDays(2).toSeconds()));
    } catch (DataAccessException e) {
      throw new AssistantUnavailableException(Reason.COUNTER_DOWN, e.getClass().getSimpleName());
    }
    if (used == null) {
      throw new AssistantUnavailableException(Reason.COUNTER_DOWN, "budget counter");
    }
    return used < 0
        ? Optional.empty()
        : Optional.of(new Ticket(minuteKey, dayKey, config.perDay() - used));
  }

  @Override
  public void refund(Ticket ticket) {
    try {
      redis.execute(RedisAssistantQuota.GIVE_BACK, List.of(ticket.minuteKey(), ticket.dayKey()));
    } catch (DataAccessException e) {
      log.warn("assistant budget refund failed ({})", e.getClass().getSimpleName());
    }
  }
}

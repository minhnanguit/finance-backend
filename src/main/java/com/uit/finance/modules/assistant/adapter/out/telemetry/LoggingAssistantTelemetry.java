package com.uit.finance.modules.assistant.adapter.out.telemetry;

import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Một dòng log và bộ đếm Micrometer cho mỗi request (ADR-010 §7). Production chỉ mở {@code
 * /actuator/health}, nên log là nguồn theo dõi chính.
 */
@Component
class LoggingAssistantTelemetry implements AssistantTelemetry {

  private static final Logger log = LoggerFactory.getLogger(LoggingAssistantTelemetry.class);

  private final MeterRegistry meters;
  private final AtomicLong budgetRemaining;

  LoggingAssistantTelemetry(MeterRegistry meters) {
    this.meters = meters;
    this.budgetRemaining = meters.gauge("assistant.budget.remaining", new AtomicLong(-1));
  }

  @Override
  public void record(ParseEvent event) {
    Usage usage = event.usage();
    log.info(
        "assistant parse user={} outcome={} ms={} drafts={} kinds={} model={} prompt={}"
            + " tokensIn={} tokensOut={} budgetLeft={}",
        event.owner(),
        event.outcome(),
        event.millis(),
        event.kinds().size(),
        event.kinds(),
        usage == null ? "-" : usage.model(),
        usage == null ? "-" : usage.promptVersion(),
        usage == null ? 0 : usage.inputTokens(),
        usage == null ? 0 : usage.outputTokens(),
        event.budgetRemaining() == null ? "-" : event.budgetRemaining());

    meters.counter("assistant.parse.requests", "outcome", event.outcome().name()).increment();
    meters.timer("assistant.parse.latency").record(Duration.ofMillis(event.millis()));
    if (usage != null) {
      meters.counter("assistant.gemini.tokens", "direction", "in").increment(usage.inputTokens());
      meters.counter("assistant.gemini.tokens", "direction", "out").increment(usage.outputTokens());
    }
    if (event.budgetRemaining() != null && budgetRemaining != null) {
      budgetRemaining.set(event.budgetRemaining());
    }
  }
}

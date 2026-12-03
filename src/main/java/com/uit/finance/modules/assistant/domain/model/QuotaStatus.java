package com.uit.finance.modules.assistant.domain.model;

import java.time.OffsetDateTime;

/** Hạn mức AI trong ngày của một user. Con số và giờ mở lại do server quyết định. */
public record QuotaStatus(int limit, int used, OffsetDateTime resetAt) {

  public int remaining() {
    return Math.max(0, limit - used);
  }
}

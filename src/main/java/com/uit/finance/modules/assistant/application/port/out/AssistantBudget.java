package com.uit.finance.modules.assistant.application.port.out;

import java.util.Optional;

/**
 * Trần chung của cả hệ thống theo phút và theo ngày, đặt thấp hơn giới hạn của nhà cung cấp AI
 * (ADR-010 §6).
 */
public interface AssistantBudget {

  /** Rỗng khi đã chạm một trong hai trần. */
  Optional<Ticket> take();

  /** Chỉ gọi khi chưa có lời gọi nào tới nhà cung cấp. Không ném lỗi. */
  void refund(Ticket ticket);

  record Ticket(String minuteKey, String dayKey, long remainingToday) {}
}

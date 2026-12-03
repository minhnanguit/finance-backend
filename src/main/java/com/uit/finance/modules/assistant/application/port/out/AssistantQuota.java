package com.uit.finance.modules.assistant.application.port.out;

import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.shared.kernel.UserId;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Hạn mức AI mỗi ngày của từng user (ADR-010 §6). Không đếm được thì {@link #take} và {@link
 * #status} ném {@code AssistantUnavailableException}.
 */
public interface AssistantQuota {

  /** Trừ một lượt; rỗng khi đã hết. Hai request song song ở lượt cuối thì chỉ một cái được. */
  Optional<Ticket> take(UserId owner);

  /** Trả lại lượt của đúng ngày đã trừ, kể cả khi đã qua nửa đêm. Không ném lỗi. */
  void refund(UserId owner, Ticket ticket);

  QuotaStatus status(UserId owner);

  record Ticket(LocalDate day, QuotaStatus status) {}
}

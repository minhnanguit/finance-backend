package com.uit.finance.modules.assistant.domain.model;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Một giao dịch tách được từ câu nói. Mọi trường trừ {@code type} có thể null: trợ lý không chắc
 * thì để trống thay vì đoán. {@code amountMinor} và {@code currency} cùng có hoặc cùng null; {@code
 * feeMinor} cùng tiền tệ đó. Phí và ví nhận chỉ có ở chuyển tiền.
 */
public record TransactionDraft(
    TransactionKind type,
    @Nullable Long amountMinor,
    @Nullable String currency,
    @Nullable String categoryId,
    @Nullable String accountId,
    @Nullable LocalDate occurredOn,
    @Nullable String note,
    @Nullable String payee,
    @Nullable Long feeMinor,
    @Nullable String counterAccountId) {

  /** Không in số tiền, ghi chú, người nhận (ADR-006 B8). */
  @Override
  public String toString() {
    return "TransactionDraft[type=" + type + "]";
  }
}

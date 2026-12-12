package com.uit.finance.modules.assistant.domain.model;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * Một khoản đúng như mô hình trả về, chưa kiểm. Số tiền là chuỗi thập phân theo đơn vị chính
 * ("45000", "12.5"); danh mục và ví là mã ngắn của request ({@link ChoiceCodes}), không phải id
 * thật.
 *
 * @param currency null = câu nói không nêu ngoại tệ, tức là VND; {@code OTHER} = ngoại tệ không ví
 *     nào dùng
 */
public record InterpretedTransaction(
    TransactionKind type,
    @Nullable String amount,
    @Nullable String currency,
    @Nullable String categoryCode,
    @Nullable String accountCode,
    @Nullable LocalDate occurredOn,
    @Nullable String note,
    @Nullable String payee,
    @Nullable String fee,
    @Nullable String counterAccountCode) {

  /** Không in số tiền, ghi chú, người nhận (ADR-006 B8). */
  @Override
  public String toString() {
    return "InterpretedTransaction[type=" + type + "]";
  }
}

package com.uit.finance.modules.assistant.domain.model;

public enum TransactionKind {
  INCOME,
  EXPENSE,
  /** Chuyển tiền giữa hai ví của chính user. Danh mục không bao giờ có loại này. */
  TRANSFER
}

package com.uit.finance.modules.assistant.domain.model;

import java.time.LocalDate;

/** Giới hạn và quy ước chung của trợ lý (ADR-010). */
public final class AssistantModels {

  private AssistantModels() {}

  public static final String SUPPORTED_LOCALE = "vi-VN";

  /** Giới hạn đầu vào, khớp contract 2.5.0. */
  public static final int MAX_TEXT_LENGTH = 500;

  public static final int MAX_CATEGORIES = 300;
  public static final int MAX_ACCOUNTS = 50;
  public static final int MAX_DRAFTS = 5;
  public static final int MAX_NOTE_LENGTH = 500;
  public static final int MAX_PAYEE_LENGTH = 100;

  /** Câu nói không nêu ngoại tệ thì số tiền là VND, kể cả khi ví dùng tiền khác (N6). */
  public static final String DEFAULT_CURRENCY = "VND";

  /** Mô hình báo câu nói nêu một ngoại tệ không ví nào dùng. */
  public static final String OTHER_CURRENCY = "OTHER";

  public static final LocalDate EARLIEST_DATE = LocalDate.of(2000, 1, 1);

  /** 10^15, cùng giới hạn số tiền của ledger. */
  public static final long MAX_AMOUNT_MINOR = 1_000_000_000_000_000L;
}

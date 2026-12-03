package com.uit.finance.modules.assistant.application.port.in;

import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.modules.assistant.domain.model.TransactionDraft;
import com.uit.finance.shared.kernel.UserId;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Tách một câu nói thành các giao dịch nháp. Không ghi gì vào sổ (ADR-010). */
public interface ParseTransactionUseCase {

  ParseResult parse(ParseTransactionCommand command);

  /** {@code quota} là hạn mức sau khi đã trừ lượt này. */
  record ParseResult(List<TransactionDraft> drafts, QuotaStatus quota) {}

  /**
   * @param owner chỉ để giới hạn tần suất và log, không gửi cho mô hình
   * @param today ngày hôm nay theo máy của user
   */
  record ParseTransactionCommand(
      UserId owner,
      String text,
      LocalDate today,
      @Nullable String timeZone,
      List<CategoryChoice> categories,
      List<AccountChoice> accounts,
      @Nullable String locale,
      @Nullable String defaultAccountId) {

    /** Không in câu nói (ADR-006 B8). */
    @Override
    public String toString() {
      return "ParseTransactionCommand[owner=" + owner + "]";
    }
  }
}

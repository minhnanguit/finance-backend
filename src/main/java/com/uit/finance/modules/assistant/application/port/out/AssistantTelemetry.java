package com.uit.finance.modules.assistant.application.port.out;

import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import com.uit.finance.shared.kernel.UserId;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Mỗi request tách câu để lại đúng một bản ghi. Kiểu dữ liệu cố ý không có chỗ chứa câu nói, ghi
 * chú, số tiền hay tên danh mục.
 */
public interface AssistantTelemetry {

  void record(ParseEvent event);

  enum Outcome {
    OK,
    /** Có khoản thiếu số tiền, danh mục, hoặc ví nhận (chuyển tiền). */
    PARTIAL,
    EMPTY,
    QUOTA,
    BUDGET,
    BUSY,
    CIRCUIT_OPEN,
    UNAVAILABLE,
    /** Lỗi không lường trước trong code của mình. */
    ERROR
  }

  /**
   * @param budgetRemaining lượt còn lại trong ngày của cả hệ thống; null khi chưa tới bước đó
   */
  record ParseEvent(
      UserId owner,
      Outcome outcome,
      long millis,
      List<TransactionKind> kinds,
      @Nullable Usage usage,
      @Nullable Long budgetRemaining) {}

  record Usage(String model, String promptVersion, int inputTokens, int outputTokens) {}
}

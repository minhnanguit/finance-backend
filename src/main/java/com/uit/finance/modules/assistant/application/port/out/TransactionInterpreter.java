package com.uit.finance.modules.assistant.application.port.out;

import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.Usage;
import com.uit.finance.modules.assistant.domain.model.ChoiceCodes;
import com.uit.finance.modules.assistant.domain.model.InterpretedTransaction;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Mô hình ngôn ngữ đọc câu nói. Bản thật gọi Gemini; lỗi, quá hạn, hết lượt hoặc thiếu khoá thì ném
 * {@code AssistantUnavailableException}. Kết quả chưa được kiểm, service sẽ kiểm lại.
 */
public interface TransactionInterpreter {

  /** Ném lỗi nếu đang tắt hoặc chưa có khoá. Gọi trước khi trừ lượt của user. */
  void requireAvailable();

  Interpretation interpret(InterpretRequest request);

  record Interpretation(List<InterpretedTransaction> transactions, Usage usage) {}

  record InterpretRequest(
      String text, LocalDate today, @Nullable String timeZone, ChoiceCodes choices) {

    @Override
    public String toString() {
      return "InterpretRequest[today=" + today + "]";
    }
  }
}

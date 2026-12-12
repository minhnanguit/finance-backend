package com.uit.finance.modules.assistant.domain.exception;

import com.uit.finance.shared.kernel.ErrorCategory;

/** User hết hạn mức AI trong ngày. App khoá AI tới giờ mở lại, không tự chuyển cách khác. */
public final class AssistantQuotaExceededException extends AssistantException {

  public static final String CODE = "assistant.quota_exceeded";

  public AssistantQuotaExceededException() {
    super(ErrorCategory.RATE_LIMITED, CODE, "daily assistant quota exceeded");
  }
}

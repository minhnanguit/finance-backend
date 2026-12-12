package com.uit.finance.modules.assistant.domain.exception;

import com.uit.finance.shared.kernel.DomainException;
import com.uit.finance.shared.kernel.ErrorCategory;

/** Gốc lỗi của module assistant, mã dạng {@code assistant.<reason>}. Message không chứa câu nói. */
public abstract class AssistantException extends DomainException {

  protected AssistantException(ErrorCategory category, String code, String message) {
    super(category, code, message);
  }
}

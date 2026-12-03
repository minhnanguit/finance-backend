package com.uit.finance.modules.assistant.domain.exception;

import com.uit.finance.shared.kernel.ErrorCategory;

/** Câu rỗng, quá dài, hoặc quá nhiều danh mục/ví. Message chỉ nói field nào sai. */
public final class InvalidAssistantRequestException extends AssistantException {

  public static final String CODE = "assistant.invalid_request";

  public InvalidAssistantRequestException(String field) {
    super(ErrorCategory.VALIDATION, CODE, "invalid field: " + field);
  }
}

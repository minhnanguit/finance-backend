package com.uit.finance.modules.assistant.domain.model;

import com.uit.finance.shared.kernel.Ensure;

/** Một ví app gửi lên để trợ lý chọn. */
public record AccountChoice(String id, String name, String currency) {
  public AccountChoice {
    Ensure.notBlank(id, "id");
    Ensure.notBlank(name, "name");
    Ensure.notBlank(currency, "currency");
  }
}

package com.uit.finance.modules.assistant.domain.model;

import com.uit.finance.shared.kernel.Ensure;

/** Một danh mục app gửi lên để trợ lý chọn. Server không đối chiếu với sổ: chỉ dùng để gợi ý. */
public record CategoryChoice(String id, String name, TransactionKind kind) {
  public CategoryChoice {
    Ensure.notBlank(id, "id");
    Ensure.notBlank(name, "name");
    Ensure.notNull(kind, "kind");
  }
}

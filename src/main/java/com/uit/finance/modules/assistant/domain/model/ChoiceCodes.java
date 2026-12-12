package com.uit.finance.modules.assistant.domain.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Đổi danh mục và ví của một request thành mã ngắn {@code c1…}, {@code a1…}. Id thật là UUID: hàng
 * trăm UUID làm schema gửi mô hình quá lớn, và mô hình không cần biết chúng.
 */
public record ChoiceCodes(
    Map<String, CategoryChoice> categories,
    Map<String, AccountChoice> accounts,
    @Nullable String defaultAccountCode) {

  public static ChoiceCodes of(
      List<CategoryChoice> categories,
      List<AccountChoice> accounts,
      @Nullable String defaultAccountId) {
    Map<String, CategoryChoice> categoryByCode = new LinkedHashMap<>();
    categories.forEach(c -> categoryByCode.put("c" + (categoryByCode.size() + 1), c));
    Map<String, AccountChoice> accountByCode = new LinkedHashMap<>();
    accounts.forEach(a -> accountByCode.put("a" + (accountByCode.size() + 1), a));
    return new ChoiceCodes(
        Collections.unmodifiableMap(categoryByCode),
        Collections.unmodifiableMap(accountByCode),
        accountByCode.entrySet().stream()
            .filter(entry -> entry.getValue().id().equals(defaultAccountId))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null));
  }
}

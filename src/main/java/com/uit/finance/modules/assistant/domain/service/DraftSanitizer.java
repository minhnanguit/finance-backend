package com.uit.finance.modules.assistant.domain.service;

import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.AssistantModels;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.ChoiceCodes;
import com.uit.finance.modules.assistant.domain.model.InterpretedTransaction;
import com.uit.finance.modules.assistant.domain.model.TransactionDraft;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import com.uit.finance.shared.kernel.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Kiểm lại kết quả của mô hình và đổi mã ngắn về id thật trước khi trả cho app (ADR-010 §3). Trường
 * sai bị bỏ (null), không làm hỏng cả câu: app vẫn điền được phần đúng và để người dùng sửa phần
 * còn lại.
 *
 * <ul>
 *   <li>số tiền đổi sang đơn vị nhỏ nhất của tiền tệ, phải trong 1…10^15; lẻ quá số chữ số của tiền
 *       tệ thì bỏ. Không nêu tiền tệ là VND, <b>không</b> suy từ ví;
 *   <li>mã danh mục, ví phải nằm trong danh sách vừa cấp; danh mục phải cùng loại thu/chi;
 *   <li>chuyển tiền không có danh mục; ví nhận khác ví đi và cùng tiền tệ; thu/chi không có phí, ví
 *       nhận;
 *   <li>ngày từ 01/01/2000 đến hôm nay của máy + 1 năm;
 *   <li>ghi chú, người nhận bị cắt độ dài; tối đa 5 giao dịch.
 * </ul>
 */
public final class DraftSanitizer {

  /** Chặn trước dạng mũ ("1E+999999999") làm BigDecimal phình bộ nhớ. */
  private static final Pattern DECIMAL = Pattern.compile("\\d{1,16}(\\.\\d{1,6})?");

  private DraftSanitizer() {}

  public static List<TransactionDraft> sanitize(
      List<InterpretedTransaction> interpreted, LocalDate today, ChoiceCodes codes) {
    return interpreted.stream()
        .limit(AssistantModels.MAX_DRAFTS)
        .map(item -> clean(item, today, codes))
        .toList();
  }

  private static TransactionDraft clean(
      InterpretedTransaction item, LocalDate today, ChoiceCodes codes) {
    TransactionKind type = item.type() == null ? TransactionKind.EXPENSE : item.type();
    CategoryChoice category =
        item.categoryCode() == null ? null : codes.categories().get(item.categoryCode());
    AccountChoice account =
        item.accountCode() == null ? null : codes.accounts().get(item.accountCode());
    Money money = toMoney(item.amount(), item.currency());
    AccountChoice counter = null;
    Money fee = null;
    if (type == TransactionKind.TRANSFER) {
      category = null;
      if (account == null && codes.defaultAccountCode() != null) {
        account = codes.accounts().get(codes.defaultAccountCode());
      }
      counter = counterOf(item.counterAccountCode(), account, codes);
      fee = money == null ? null : toMoney(item.fee(), item.currency());
    }
    return new TransactionDraft(
        type,
        money == null ? null : money.amountMinor(),
        money == null ? null : money.currencyCode(),
        category != null && category.kind() == type ? category.id() : null,
        account == null ? null : account.id(),
        validDate(item.occurredOn(), today),
        trimmed(item.note(), AssistantModels.MAX_NOTE_LENGTH),
        trimmed(item.payee(), AssistantModels.MAX_PAYEE_LENGTH),
        fee == null ? null : fee.amountMinor(),
        counter == null ? null : counter.id());
  }

  /** Ví nhận phải khác ví đi và cùng tiền tệ, đúng luật của sổ; sai thì để user tự chọn. */
  private static @Nullable AccountChoice counterOf(
      @Nullable String code, @Nullable AccountChoice source, ChoiceCodes codes) {
    AccountChoice counter = code == null ? null : codes.accounts().get(code);
    return counter != null
            && source != null
            && !counter.id().equals(source.id())
            && counter.currency().equals(source.currency())
        ? counter
        : null;
  }

  private static @Nullable Money toMoney(@Nullable String amount, @Nullable String currencyCode) {
    if (amount == null || !DECIMAL.matcher(amount).matches()) {
      return null;
    }
    try {
      Currency currency =
          Currency.getInstance(
              currencyCode == null ? AssistantModels.DEFAULT_CURRENCY : currencyCode);
      if (currency.getDefaultFractionDigits() < 0) {
        return null;
      }
      Money money = Money.fromDecimal(new BigDecimal(amount), currency);
      return money.amountMinor() >= 1 && money.amountMinor() <= AssistantModels.MAX_AMOUNT_MINOR
          ? money
          : null;
    } catch (IllegalArgumentException | ArithmeticException e) {
      return null; // tiền tệ lạ (kể cả OTHER), số lẻ không hợp tiền tệ, hoặc tràn số
    }
  }

  private static @Nullable LocalDate validDate(@Nullable LocalDate date, LocalDate today) {
    if (date == null
        || date.isBefore(AssistantModels.EARLIEST_DATE)
        || date.isAfter(today.plusYears(1))) {
      return null;
    }
    return date;
  }

  private static @Nullable String trimmed(@Nullable String value, int max) {
    if (value == null) {
      return null;
    }
    String text = value.strip();
    if (text.isEmpty()) {
      return null;
    }
    return text.length() > max ? text.substring(0, max) : text;
  }
}

package com.uit.finance.modules.assistant.domain.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.ChoiceCodes;
import com.uit.finance.modules.assistant.domain.model.InterpretedTransaction;
import com.uit.finance.modules.assistant.domain.model.TransactionDraft;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DraftSanitizerTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
  private static final List<CategoryChoice> CATEGORIES =
      List.of(
          new CategoryChoice("food", "Ăn uống", TransactionKind.EXPENSE),
          new CategoryChoice("salary", "Lương", TransactionKind.INCOME));
  private static final List<AccountChoice> ACCOUNTS =
      List.of(
          new AccountChoice("cash", "Tiền mặt", "VND"),
          new AccountChoice("usd", "Ví đô", "USD"),
          new AccountChoice("momo", "Momo", "VND"));
  private static final ChoiceCodes CODES = ChoiceCodes.of(CATEGORIES, ACCOUNTS, "cash");

  private static InterpretedTransaction item(
      TransactionKind type, String amount, String category, String account, LocalDate date) {
    return new InterpretedTransaction(
        type, amount, null, category, account, date, " Ăn phở ", null, "1000", "a3");
  }

  private static InterpretedTransaction money(String amount, String currency) {
    return new InterpretedTransaction(
        TransactionKind.EXPENSE, amount, currency, null, "a2", null, null, null, null, null);
  }

  private static TransactionDraft only(InterpretedTransaction item) {
    return DraftSanitizer.sanitize(List.of(item), TODAY, CODES).getFirst();
  }

  @Test
  @DisplayName("kết quả hợp lệ đi qua, mã ngắn đổi về id thật, ghi chú được cắt khoảng trắng")
  void validDraftPasses() {
    TransactionDraft result =
        only(item(TransactionKind.EXPENSE, "45000", "c1", "a1", TODAY.minusDays(1)));

    assertThat(result.amountMinor()).isEqualTo(45_000L);
    assertThat(result.categoryId()).isEqualTo("food");
    assertThat(result.accountId()).isEqualTo("cash");
    assertThat(result.occurredOn()).isEqualTo(TODAY.minusDays(1));
    assertThat(result.note()).isEqualTo("Ăn phở");
    assertThat(result.feeMinor()).as("thu/chi không có phí").isNull();
    assertThat(result.counterAccountId()).isNull();
  }

  @Test
  @DisplayName("mã không nằm trong danh sách vừa cấp thì bị bỏ")
  void unknownCodesAreDropped() {
    TransactionDraft result = only(item(TransactionKind.EXPENSE, "45000", "c99", "cash", TODAY));

    assertThat(result.categoryId()).isNull();
    assertThat(result.accountId()).isNull();
    assertThat(result.amountMinor()).isEqualTo(45_000L);
  }

  @Test
  @DisplayName("danh mục khác loại thu/chi thì bị bỏ")
  void categoryOfOtherKindIsDropped() {
    assertThat(only(item(TransactionKind.EXPENSE, "1", "c2", null, TODAY)).categoryId()).isNull();
  }

  @Test
  @DisplayName("không nêu tiền tệ là VND dù ví là USD")
  void missingCurrencyIsVndEvenForUsdWallet() {
    TransactionDraft result = only(money("45000", null));

    assertThat(result.accountId()).isEqualTo("usd");
    assertThat(result.currency()).isEqualTo("VND");
    assertThat(result.amountMinor()).isEqualTo(45_000L);
  }

  @Test
  @DisplayName("ngoại tệ đổi sang đơn vị nhỏ nhất")
  void foreignAmountUsesMinorUnits() {
    TransactionDraft result = only(money("12.5", "USD"));

    assertThat(result.currency()).isEqualTo("USD");
    assertThat(result.amountMinor()).isEqualTo(1_250L);
  }

  @ParameterizedTest
  @CsvSource({
    "20,OTHER",
    "12.5,VND",
    "12.345,USD",
    "0,VND",
    "-5,VND",
    "1000000000000001,VND",
    "1E+999999999,VND",
    "45.000.000,VND",
    "5,ZZZ"
  })
  @DisplayName("số tiền hoặc tiền tệ không hợp lệ thì bỏ cả hai, không ném lỗi")
  void invalidMoneyIsDropped(String amount, String currency) {
    TransactionDraft result = only(money(amount, currency));

    assertThat(result.amountMinor()).isNull();
    assertThat(result.currency()).isNull();
    assertThat(result.accountId()).isEqualTo("usd");
  }

  @Test
  @DisplayName("ngày ngoài khoảng form cho phép thì bị bỏ")
  void farDatesAreDropped() {
    assertThat(
            only(item(TransactionKind.EXPENSE, "1", null, null, LocalDate.of(1999, 12, 31)))
                .occurredOn())
        .isNull();
    assertThat(
            only(item(TransactionKind.EXPENSE, "1", null, null, TODAY.plusYears(2))).occurredOn())
        .isNull();
    assertThat(
            only(item(TransactionKind.EXPENSE, "1", null, null, TODAY.minusYears(2))).occurredOn())
        .isNotNull();
  }

  private static TransactionDraft transfer(String from, String to) {
    return only(
        new InterpretedTransaction(
            TransactionKind.TRANSFER, "2000000", null, "c1", from, null, null, null, "1000", to));
  }

  @Test
  @DisplayName("chuyển tiền có ví nhận và phí, không có danh mục")
  void transferKeepsCounterAndFee() {
    TransactionDraft result = transfer("a3", "a1");

    assertThat(result.accountId()).isEqualTo("momo");
    assertThat(result.counterAccountId()).isEqualTo("cash");
    assertThat(result.feeMinor()).isEqualTo(1_000L);
    assertThat(result.categoryId()).isNull();
  }

  @Test
  @DisplayName("chuyển tiền không nêu ví đi thì lấy ví đang chọn")
  void transferUsesDefaultAccount() {
    TransactionDraft result = transfer(null, "a3");

    assertThat(result.accountId()).isEqualTo("cash");
    assertThat(result.counterAccountId()).isEqualTo("momo");
  }

  @Test
  @DisplayName("ví nhận trùng ví đi hoặc khác tiền tệ thì để trống")
  void invalidCounterIsDropped() {
    assertThat(transfer("a1", "a1").counterAccountId()).isNull();
    assertThat(transfer("a1", "a2").counterAccountId()).isNull();
    assertThat(transfer("a1", "a9").counterAccountId()).isNull();
  }

  @Test
  @DisplayName("tối đa 5 giao dịch")
  void atMostFiveDrafts() {
    List<InterpretedTransaction> many =
        Collections.nCopies(8, item(TransactionKind.EXPENSE, "1", null, null, TODAY));

    assertThat(DraftSanitizer.sanitize(many, TODAY, CODES)).hasSize(5);
  }

  @Test
  @DisplayName("toString không in số tiền hay ghi chú")
  void toStringHidesContent() {
    InterpretedTransaction raw = item(TransactionKind.EXPENSE, "45000", "c1", "a1", TODAY);

    assertThat(raw.toString() + only(raw)).doesNotContain("45000").doesNotContain("phở");
  }
}

package com.uit.finance.modules.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.uit.finance.modules.assistant.application.port.in.ParseTransactionUseCase.ParseResult;
import com.uit.finance.modules.assistant.application.port.in.ParseTransactionUseCase.ParseTransactionCommand;
import com.uit.finance.modules.assistant.application.port.out.AssistantBudget;
import com.uit.finance.modules.assistant.application.port.out.AssistantQuota;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.Outcome;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.ParseEvent;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.Usage;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter;
import com.uit.finance.modules.assistant.domain.exception.AssistantQuotaExceededException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
import com.uit.finance.modules.assistant.domain.exception.InvalidAssistantRequestException;
import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.InterpretedTransaction;
import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import com.uit.finance.shared.kernel.UserId;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ParseTransactionServiceTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
  private static final UserId OWNER = new UserId(UUID.randomUUID());

  private static final QuotaStatus STATUS =
      new QuotaStatus(20, 1, OffsetDateTime.parse("2026-11-30T00:00:00+07:00"));

  /** Fake port: trả kết quả dựng sẵn và nhớ request đã nhận. */
  private static final class FakeInterpreter implements TransactionInterpreter {
    final List<InterpretRequest> received = new ArrayList<>();
    List<InterpretedTransaction> result = List.of();
    RuntimeException failure;
    boolean available = true;

    @Override
    public void requireAvailable() {
      if (!available) {
        throw new AssistantUnavailableException(Reason.DISABLED, "test");
      }
    }

    @Override
    public Interpretation interpret(InterpretRequest request) {
      received.add(request);
      if (failure != null) {
        throw failure;
      }
      return new Interpretation(result, new Usage("test-model", "1", 100, 20));
    }
  }

  private static final class FakeQuota implements AssistantQuota {
    int left = 20;

    @Override
    public Optional<Ticket> take(UserId owner) {
      if (left == 0) {
        return Optional.empty();
      }
      left--;
      return Optional.of(new Ticket(TODAY, STATUS));
    }

    @Override
    public void refund(UserId owner, Ticket ticket) {
      left++;
    }

    @Override
    public QuotaStatus status(UserId owner) {
      return STATUS;
    }
  }

  private static final class FakeBudget implements AssistantBudget {
    int left = 100;

    @Override
    public Optional<Ticket> take() {
      if (left == 0) {
        return Optional.empty();
      }
      left--;
      return Optional.of(new Ticket("m", "d", left));
    }

    @Override
    public void refund(Ticket ticket) {
      left++;
    }
  }

  private final FakeInterpreter interpreter = new FakeInterpreter();
  private final FakeQuota quota = new FakeQuota();
  private final FakeBudget budget = new FakeBudget();
  private final List<ParseEvent> events = new ArrayList<>();
  private final ParseTransactionService service =
      new ParseTransactionService(interpreter, quota, budget, events::add);

  private static ParseTransactionCommand command(String text) {
    return new ParseTransactionCommand(
        OWNER,
        text,
        TODAY,
        "Asia/Ho_Chi_Minh",
        List.of(new CategoryChoice("food", "Ăn uống", TransactionKind.EXPENSE)),
        List.of(new AccountChoice("cash", "Tiền mặt", "VND")),
        "vi-VN",
        "cash");
  }

  @Test
  @DisplayName("gửi câu đã cắt khoảng trắng, kiểm lại kết quả, trừ đúng một lượt")
  void parsesAndSanitizes() {
    interpreter.result =
        List.of(
            new InterpretedTransaction(
                TransactionKind.EXPENSE,
                "45000",
                null,
                "c1",
                "a9",
                TODAY,
                "Ăn phở",
                null,
                null,
                null));

    ParseResult result = service.parse(command("  ăn phở bốn lăm nghìn  "));

    assertThat(interpreter.received.getFirst().text()).isEqualTo("ăn phở bốn lăm nghìn");
    assertThat(interpreter.received.getFirst().choices().categories()).containsOnlyKeys("c1");
    assertThat(result.drafts()).hasSize(1);
    assertThat(result.drafts().getFirst().amountMinor()).isEqualTo(45_000L);
    assertThat(result.drafts().getFirst().currency()).isEqualTo("VND");
    assertThat(result.drafts().getFirst().categoryId()).isEqualTo("food");
    assertThat(result.drafts().getFirst().accountId()).isNull();
    assertThat(result.quota()).isEqualTo(STATUS);
    assertThat(quota.left).isEqualTo(19);
    assertThat(budget.left).isEqualTo(99);
    assertThat(events).extracting(ParseEvent::outcome).containsExactly(Outcome.OK);
    assertThat(events.getFirst().budgetRemaining()).isEqualTo(99L);
  }

  @Test
  @DisplayName("AI không hiểu gì vẫn là một lần gọi thành công nên vẫn tính lượt")
  void emptyAnswerCostsOne() {
    assertThat(service.parse(command("ừm")).drafts()).isEmpty();

    assertThat(quota.left).isEqualTo(19);
    assertThat(events).extracting(ParseEvent::outcome).containsExactly(Outcome.EMPTY);
  }

  @Test
  @DisplayName("câu rỗng hoặc quá 500 ký tự bị từ chối trước khi trừ lượt")
  void rejectsBadText() {
    assertThatThrownBy(() -> service.parse(command("   ")))
        .isInstanceOf(InvalidAssistantRequestException.class);
    assertThatThrownBy(() -> service.parse(command("a".repeat(501))))
        .isInstanceOf(InvalidAssistantRequestException.class);

    assertThat(interpreter.received).isEmpty();
    assertThat(quota.left).isEqualTo(20);
  }

  @Test
  @DisplayName("ngôn ngữ không hỗ trợ hoặc id trùng thì bị từ chối")
  void rejectsBadLocaleAndDuplicateIds() {
    AccountChoice cash = new AccountChoice("cash", "Tiền mặt", "VND");
    assertThatThrownBy(
            () ->
                service.parse(
                    new ParseTransactionCommand(
                        OWNER, "x", TODAY, null, List.of(), List.of(cash), "en-US", null)))
        .isInstanceOf(InvalidAssistantRequestException.class);
    assertThatThrownBy(
            () ->
                service.parse(
                    new ParseTransactionCommand(
                        OWNER, "x", TODAY, null, List.of(), List.of(cash, cash), null, null)))
        .isInstanceOf(InvalidAssistantRequestException.class);
  }

  @Test
  @DisplayName("hết hạn mức thì không gọi AI và không đụng trần hệ thống")
  void quotaExceeded() {
    quota.left = 0;

    assertThatThrownBy(() -> service.parse(command("cà phê 30k")))
        .isInstanceOf(AssistantQuotaExceededException.class);

    assertThat(interpreter.received).isEmpty();
    assertThat(budget.left).isEqualTo(100);
    assertThat(events).extracting(ParseEvent::outcome).containsExactly(Outcome.QUOTA);
  }

  @Test
  @DisplayName("chạm trần hệ thống thì hoàn lượt cho user")
  void budgetExhaustedRefundsUser() {
    budget.left = 0;

    assertThatThrownBy(() -> service.parse(command("cà phê 30k")))
        .isInstanceOf(AssistantUnavailableException.class);

    assertThat(quota.left).isEqualTo(20);
    assertThat(events).extracting(ParseEvent::outcome).containsExactly(Outcome.BUDGET);
  }

  @ParameterizedTest
  @CsvSource({
    "PROVIDER,99,UNAVAILABLE",
    "CIRCUIT_OPEN,100,CIRCUIT_OPEN",
    "BUSY,100,BUSY",
    "NOT_CONFIGURED,100,UNAVAILABLE"
  })
  @DisplayName(
      "AI không dùng được thì luôn hoàn lượt user, trần chỉ hoàn khi chưa gọi nhà cung cấp")
  void unavailableRefunds(Reason reason, int expectedBudget, Outcome outcome) {
    interpreter.failure = new AssistantUnavailableException(reason, "test");

    assertThatThrownBy(() -> service.parse(command("cà phê 30k"))).isSameAs(interpreter.failure);

    assertThat(quota.left).isEqualTo(20);
    assertThat(budget.left).isEqualTo(expectedBudget);
    assertThat(events).extracting(ParseEvent::outcome).containsExactly(outcome);
  }

  @Test
  @DisplayName("lỗi không lường trước cũng hoàn lượt user")
  void unexpectedErrorRefundsUser() {
    interpreter.failure = new IllegalStateException("bug");

    assertThatThrownBy(() -> service.parse(command("cà phê 30k"))).isSameAs(interpreter.failure);

    assertThat(quota.left).isEqualTo(20);
    assertThat(events).extracting(ParseEvent::outcome).containsExactly(Outcome.ERROR);
  }

  @Test
  @DisplayName("đang tắt thì từ chối trước khi trừ bất cứ thứ gì")
  void disabled() {
    interpreter.available = false;

    assertThatThrownBy(() -> service.parse(command("cà phê 30k")))
        .isInstanceOf(AssistantUnavailableException.class);

    assertThat(quota.left).isEqualTo(20);
    assertThat(budget.left).isEqualTo(100);
  }
}

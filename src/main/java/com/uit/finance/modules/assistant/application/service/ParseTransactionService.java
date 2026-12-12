package com.uit.finance.modules.assistant.application.service;

import com.uit.finance.modules.assistant.application.port.in.ParseTransactionUseCase;
import com.uit.finance.modules.assistant.application.port.out.AssistantBudget;
import com.uit.finance.modules.assistant.application.port.out.AssistantQuota;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.Outcome;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.ParseEvent;
import com.uit.finance.modules.assistant.application.port.out.AssistantTelemetry.Usage;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter.InterpretRequest;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter.Interpretation;
import com.uit.finance.modules.assistant.domain.exception.AssistantQuotaExceededException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException.Reason;
import com.uit.finance.modules.assistant.domain.exception.InvalidAssistantRequestException;
import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.AssistantModels;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.ChoiceCodes;
import com.uit.finance.modules.assistant.domain.model.TransactionDraft;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import com.uit.finance.modules.assistant.domain.service.DraftSanitizer;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Thứ tự (ADR-010 §6): AI có bật không → kiểm đầu vào → trừ lượt của user → trần hệ thống → gọi mô
 * hình → kiểm lại kết quả. Hỏng ở bất kỳ bước nào sau khi trừ thì hoàn lượt, nên user chỉ mất lượt
 * khi AI đã trả kết quả. Không có transaction vì không đụng DB.
 */
@Service
class ParseTransactionService implements ParseTransactionUseCase {

  private final TransactionInterpreter interpreter;
  private final AssistantQuota quota;
  private final AssistantBudget budget;
  private final AssistantTelemetry telemetry;

  ParseTransactionService(
      TransactionInterpreter interpreter,
      AssistantQuota quota,
      AssistantBudget budget,
      AssistantTelemetry telemetry) {
    this.interpreter = interpreter;
    this.quota = quota;
    this.budget = budget;
    this.telemetry = telemetry;
  }

  @Override
  public ParseResult parse(ParseTransactionCommand command) {
    Attempt attempt = new Attempt(command);
    try {
      return attempt.run();
    } catch (AssistantQuotaExceededException e) {
      attempt.report(Outcome.QUOTA, List.of());
      throw e;
    } catch (AssistantUnavailableException e) {
      attempt.report(outcomeOf(e.reason()), List.of());
      throw e;
    } catch (InvalidAssistantRequestException e) {
      throw e; // lỗi của client, chưa trừ gì
    } catch (RuntimeException e) {
      attempt.report(Outcome.ERROR, List.of());
      throw e;
    }
  }

  private static String validText(ParseTransactionCommand command) {
    String text = command.text() == null ? "" : command.text().strip();
    if (text.isEmpty() || text.length() > AssistantModels.MAX_TEXT_LENGTH) {
      throw new InvalidAssistantRequestException("text");
    }
    if (command.categories().size() > AssistantModels.MAX_CATEGORIES) {
      throw new InvalidAssistantRequestException("categories");
    }
    if (command.accounts().size() > AssistantModels.MAX_ACCOUNTS) {
      throw new InvalidAssistantRequestException("accounts");
    }
    if (command.locale() != null && !command.locale().equals(AssistantModels.SUPPORTED_LOCALE)) {
      throw new InvalidAssistantRequestException("locale");
    }
    if (command.categories().stream().map(CategoryChoice::id).distinct().count()
        != command.categories().size()) {
      throw new InvalidAssistantRequestException("categories.id");
    }
    if (command.accounts().stream().map(AccountChoice::id).distinct().count()
        != command.accounts().size()) {
      throw new InvalidAssistantRequestException("accounts.id");
    }
    return text;
  }

  private static Outcome outcomeOf(Reason reason) {
    return switch (reason) {
      case BUDGET -> Outcome.BUDGET;
      case BUSY -> Outcome.BUSY;
      case CIRCUIT_OPEN -> Outcome.CIRCUIT_OPEN;
      case DISABLED, NOT_CONFIGURED, COUNTER_DOWN, PROVIDER -> Outcome.UNAVAILABLE;
    };
  }

  private static Outcome outcomeOf(List<TransactionDraft> drafts) {
    if (drafts.isEmpty()) {
      return Outcome.EMPTY;
    }
    boolean complete =
        drafts.stream()
            .allMatch(
                d ->
                    d.amountMinor() != null
                        && (d.type() == TransactionKind.TRANSFER
                            ? d.counterAccountId() != null
                            : d.categoryId() != null));
    return complete ? Outcome.OK : Outcome.PARTIAL;
  }

  /** Một request: nhớ những gì đã trừ để hoàn và báo cáo. */
  private final class Attempt {

    private final ParseTransactionCommand command;
    private final long started = System.nanoTime();
    private AssistantBudget.@Nullable Ticket budgetTicket;
    private @Nullable Usage usage;

    Attempt(ParseTransactionCommand command) {
      this.command = command;
    }

    ParseResult run() {
      interpreter.requireAvailable();
      String text = validText(command);
      ChoiceCodes choices =
          ChoiceCodes.of(command.categories(), command.accounts(), command.defaultAccountId());
      AssistantQuota.Ticket ticket =
          quota.take(command.owner()).orElseThrow(AssistantQuotaExceededException::new);
      boolean answered = false;
      try {
        List<TransactionDraft> drafts = ask(text, choices);
        answered = true;
        report(outcomeOf(drafts), drafts);
        return new ParseResult(drafts, ticket.status());
      } finally {
        if (!answered) {
          quota.refund(command.owner(), ticket);
        }
      }
    }

    private List<TransactionDraft> ask(String text, ChoiceCodes choices) {
      AssistantBudget.Ticket taken =
          budget
              .take()
              .orElseThrow(() -> new AssistantUnavailableException(Reason.BUDGET, "budget"));
      budgetTicket = taken;
      try {
        Interpretation answer =
            interpreter.interpret(
                new InterpretRequest(text, command.today(), command.timeZone(), choices));
        usage = answer.usage();
        return DraftSanitizer.sanitize(answer.transactions(), command.today(), choices);
      } catch (AssistantUnavailableException e) {
        // Chưa gọi tới nhà cung cấp thì không được tính vào trần: lúc ngắt mạch mở, mỗi request
        // đến sẽ đốt một lượt của cả hệ thống.
        if (!e.reason().providerCalled()) {
          budget.refund(taken);
        }
        throw e;
      }
    }

    void report(Outcome outcome, List<TransactionDraft> drafts) {
      telemetry.record(
          new ParseEvent(
              command.owner(),
              outcome,
              (System.nanoTime() - started) / 1_000_000,
              drafts.stream().map(TransactionDraft::type).toList(),
              usage,
              budgetTicket == null ? null : budgetTicket.remainingToday()));
    }
  }
}

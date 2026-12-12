package com.uit.finance.modules.assistant.adapter.in.web;

import com.uit.finance.api.v1.model.AssistantAccount;
import com.uit.finance.api.v1.model.AssistantCategory;
import com.uit.finance.api.v1.model.AssistantQuotaStatus;
import com.uit.finance.api.v1.model.ParseTransactionRequest;
import com.uit.finance.api.v1.model.ParseTransactionResponse;
import com.uit.finance.api.v1.model.ParsedTransaction;
import com.uit.finance.modules.assistant.application.port.in.ParseTransactionUseCase.ParseResult;
import com.uit.finance.modules.assistant.application.port.in.ParseTransactionUseCase.ParseTransactionCommand;
import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.modules.assistant.domain.model.TransactionDraft;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import com.uit.finance.shared.kernel.UserId;
import java.util.List;

/** Mapper web viết tay (coding-standards). */
final class AssistantWebMapper {

  private AssistantWebMapper() {}

  static ParseTransactionCommand toCommand(UserId owner, ParseTransactionRequest request) {
    List<AssistantCategory> categories =
        request.getCategories() == null ? List.of() : request.getCategories();
    List<AssistantAccount> accounts =
        request.getAccounts() == null ? List.of() : request.getAccounts();
    return new ParseTransactionCommand(
        owner,
        request.getText(),
        request.getToday(),
        request.getTimeZone(),
        categories.stream()
            .map(
                c ->
                    new CategoryChoice(
                        c.getId(), c.getName(), TransactionKind.valueOf(c.getKind().getValue())))
            .toList(),
        accounts.stream()
            .map(a -> new AccountChoice(a.getId(), a.getName(), a.getCurrency()))
            .toList(),
        request.getLocale(),
        request.getDefaultAccountId());
  }

  static ParseTransactionResponse toResponse(ParseResult result) {
    return new ParseTransactionResponse()
        .transactions(result.drafts().stream().map(AssistantWebMapper::toDto).toList())
        .quota(toDto(result.quota()));
  }

  static AssistantQuotaStatus toDto(QuotaStatus quota) {
    return new AssistantQuotaStatus()
        .limit(quota.limit())
        .used(quota.used())
        .remaining(quota.remaining())
        .resetAt(quota.resetAt());
  }

  private static ParsedTransaction toDto(TransactionDraft draft) {
    return new ParsedTransaction()
        .type(ParsedTransaction.TypeEnum.fromValue(draft.type().name()))
        .amountMinor(draft.amountMinor())
        .currency(draft.currency())
        .categoryId(draft.categoryId())
        .accountId(draft.accountId())
        .occurredOn(draft.occurredOn())
        .note(draft.note())
        .payee(draft.payee())
        .feeMinor(draft.feeMinor())
        .counterAccountId(draft.counterAccountId());
  }
}

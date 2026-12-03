package com.uit.finance.modules.assistant.adapter.in.web;

import com.uit.finance.api.v1.AssistantApi;
import com.uit.finance.api.v1.model.AssistantQuotaStatus;
import com.uit.finance.api.v1.model.ParseTransactionRequest;
import com.uit.finance.api.v1.model.ParseTransactionResponse;
import com.uit.finance.modules.assistant.application.port.in.GetAssistantQuotaUseCase;
import com.uit.finance.modules.assistant.application.port.in.ParseTransactionUseCase;
import com.uit.finance.shared.security.AuthenticatedUser;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Giới hạn tần suất và kích thước body do filter trong {@code shared.web} chặn trước. */
@RestController
class AssistantController implements AssistantApi {

  private final ParseTransactionUseCase parse;
  private final GetAssistantQuotaUseCase quota;

  AssistantController(ParseTransactionUseCase parse, GetAssistantQuotaUseCase quota) {
    this.parse = parse;
    this.quota = quota;
  }

  @Override
  public ResponseEntity<AssistantQuotaStatus> getAssistantQuota() {
    return ResponseEntity.ok(
        AssistantWebMapper.toDto(quota.get(AuthenticatedUser.requireCurrent())));
  }

  @Override
  public ResponseEntity<ParseTransactionResponse> parseTransaction(
      ParseTransactionRequest request) {
    return ResponseEntity.ok(
        AssistantWebMapper.toResponse(
            parse.parse(
                AssistantWebMapper.toCommand(AuthenticatedUser.requireCurrent(), request))));
  }
}

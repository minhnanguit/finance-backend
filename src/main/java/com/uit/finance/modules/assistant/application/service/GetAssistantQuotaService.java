package com.uit.finance.modules.assistant.application.service;

import com.uit.finance.modules.assistant.application.port.in.GetAssistantQuotaUseCase;
import com.uit.finance.modules.assistant.application.port.out.AssistantQuota;
import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.shared.kernel.UserId;
import org.springframework.stereotype.Service;

@Service
class GetAssistantQuotaService implements GetAssistantQuotaUseCase {

  private final AssistantQuota quota;

  GetAssistantQuotaService(AssistantQuota quota) {
    this.quota = quota;
  }

  @Override
  public QuotaStatus get(UserId owner) {
    return quota.status(owner);
  }
}

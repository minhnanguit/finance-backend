package com.uit.finance.modules.assistant.application.port.in;

import com.uit.finance.modules.assistant.domain.model.QuotaStatus;
import com.uit.finance.shared.kernel.UserId;

/** Hạn mức AI còn lại trong ngày. Không trừ lượt. */
public interface GetAssistantQuotaUseCase {

  QuotaStatus get(UserId owner);
}

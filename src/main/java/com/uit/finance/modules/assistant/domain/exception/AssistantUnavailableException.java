package com.uit.finance.modules.assistant.domain.exception;

import com.uit.finance.shared.kernel.ErrorCategory;

/**
 * Không dùng được AI vì lý do của hệ thống, không phải của user: app dùng bộ đọc trên máy và user
 * không mất lượt.
 */
public final class AssistantUnavailableException extends AssistantException {

  public static final String CODE = "assistant.unavailable";

  /** Vì sao; {@code providerCalled} cho biết lời gọi đã tính vào trần của nhà cung cấp hay chưa. */
  public enum Reason {
    DISABLED(false),
    NOT_CONFIGURED(false),
    /** Không đếm được lượt (Redis lỗi) thì không được gọi AI. */
    COUNTER_DOWN(false),
    /** Chạm trần chung của hệ thống. */
    BUDGET(false),
    /** Quá nhiều lời gọi đồng thời. */
    BUSY(false),
    CIRCUIT_OPEN(false),
    /** Đã gọi nhưng lỗi, quá hạn chót hoặc trả dữ liệu hỏng. */
    PROVIDER(true);

    private final boolean providerCalled;

    Reason(boolean providerCalled) {
      this.providerCalled = providerCalled;
    }

    public boolean providerCalled() {
      return providerCalled;
    }
  }

  private final Reason reason;

  public AssistantUnavailableException(Reason reason, String detail) {
    super(ErrorCategory.UNAVAILABLE, CODE, "assistant unavailable: " + detail);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }
}

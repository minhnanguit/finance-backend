package com.uit.finance.shared.kernel;

/**
 * Transport-agnostic classification of a domain failure. The web layer maps each category to an
 * HTTP status; the domain never knows about HTTP.
 */
public enum ErrorCategory {
  VALIDATION,
  NOT_FOUND,
  CONFLICT,
  AUTHENTICATION,
  FORBIDDEN,
  BUSINESS_RULE,
  /** The state the request relied on no longer exists on the server (e.g. a purged sync cursor). */
  GONE,
  /** The caller used up an allowance; the request may succeed after it resets. */
  RATE_LIMITED,
  /**
   * A dependency the request needs (e.g. an external AI service) is down or not configured. The
   * request itself was fine; retrying later may succeed.
   */
  UNAVAILABLE
}

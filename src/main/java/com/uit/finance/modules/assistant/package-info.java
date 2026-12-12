/**
 * Assistant: trợ giúp nhập liệu bằng AI (ADR-010).
 *
 * <p>Tách câu người dùng nói thành các trường của một giao dịch nháp bằng mô hình Gemini. Không có
 * bảng, không phát event, không ghi gì vào sổ: app luôn để người dùng xác nhận rồi mới ghi qua
 * sync. Câu nói không bao giờ được log (ADR-006 B8).
 */
@org.springframework.modulith.ApplicationModule(
    displayName = "Assistant",
    allowedDependencies = {})
package com.uit.finance.modules.assistant;

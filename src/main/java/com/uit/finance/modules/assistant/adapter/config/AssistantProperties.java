package com.uit.finance.modules.assistant.adapter.config;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param enabled công tắc tắt khẩn cấp
 * @param maxConcurrent số lời gọi Gemini cùng lúc trên một instance
 * @param gemini cấu hình gọi Gemini (ADR-010 §2)
 */
@ConfigurationProperties(prefix = "app.assistant")
public record AssistantProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("8") int maxConcurrent,
    @DefaultValue Quota quota,
    @DefaultValue Budget budget,
    @DefaultValue Gemini gemini) {

  /**
   * @param dailyLimit số lượt AI mỗi user mỗi ngày
   * @param zone múi giờ của "một ngày"; không dùng múi giờ app gửi lên, để đổi giờ máy không có
   *     thêm lượt
   */
  public record Quota(
      @DefaultValue("20") int dailyLimit, @DefaultValue("Asia/Ho_Chi_Minh") ZoneId zone) {}

  /**
   * Trần chung của hệ thống: đặt bằng 80% giới hạn của khoá Gemini đang dùng.
   *
   * @param zone múi giờ nhà cung cấp dùng để tính ngày
   */
  public record Budget(
      @DefaultValue("8") int perMinute,
      @DefaultValue("200") int perDay,
      @DefaultValue("America/Los_Angeles") ZoneId zone) {}

  /**
   * @param baseUrl gốc của Generative Language API
   * @param model tên model dòng Flash; đổi được mà không sửa code khi Google ra bản mới
   * @param apiKey chỉ lấy từ biến môi trường {@code GEMINI_API_KEY}, không có giá trị mặc định.
   *     Trống thì endpoint trả {@code 503 assistant.unavailable} và app dùng bộ đọc trên máy
   * @param connectTimeout thời gian chờ mở kết nối
   * @param readTimeout thời gian chờ <b>giữa hai lần</b> nhận dữ liệu, nên không thay được deadline
   * @param deadline hạn chót của cả lời gọi. Phải ngắn hơn 6 giây app chịu chờ, để app nhận được
   *     503 thay vì tự bỏ cuộc
   * @param thinkingBudget số token suy luận; 0 = tắt để trả lời nhanh, số âm = không gửi tham số
   *     này (dùng khi đổi sang model không nhận nó)
   */
  public record Gemini(
      @DefaultValue("https://generativelanguage.googleapis.com") String baseUrl,
      @DefaultValue("gemini-2.5-flash") String model,
      @DefaultValue("") String apiKey,
      @DefaultValue("1s") Duration connectTimeout,
      @DefaultValue("4s") Duration readTimeout,
      @DefaultValue("4500ms") Duration deadline,
      @DefaultValue("0") int thinkingBudget) {

    public boolean configured() {
      return apiKey != null && !apiKey.isBlank();
    }
  }
}

package com.uit.finance.modules.assistant.adapter.out.client;

import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter.InterpretRequest;
import com.uit.finance.modules.assistant.domain.model.AssistantModels;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dựng prompt hệ thống và {@code responseSchema} cho Gemini (ADR-010 §2). Danh mục và ví là enum
 * của đúng các mã ngắn vừa cấp cho request này, nên mô hình không thể trả mã lạ.
 */
final class GeminiPrompt {

  /** Tăng mỗi khi đổi prompt hoặc schema, rồi chạy lại {@code make assistant-eval}. */
  static final String VERSION = "3";

  private GeminiPrompt() {}

  static String systemInstruction(InterpretRequest request) {
    StringBuilder out = new StringBuilder();
    out.append(
        """
        Bạn tách câu tiếng Việt người dùng nói về khoản thu, chi hoặc chuyển tiền thành dữ liệu giao dịch.
        Quy tắc:
        - amount là chuỗi số thập phân theo đơn vị chính, dấu chấm là dấu lẻ, không có dấu phân cách nghìn
          ("45000", "12.5").
        - Số tiền là tiền Việt, kể cả khi ví được nhắc tới dùng tiền khác. Chỉ khi câu nói nêu rõ ngoại tệ
          ("đô", "USD", "euro") mới ghi currency là mã đó; không ví nào dùng ngoại tệ đó thì ghi OTHER.
          Không nêu ngoại tệ thì currency là VND. Không tự quy đổi.
        - Với tiền Việt: "k", "nghìn", "ngàn" = x1.000; "triệu", "tr", "củ" = x1.000.000;
          "tỷ" = x1.000.000.000; "rưỡi" = thêm nửa đơn vị đứng trước ("hai trăm rưỡi" = 250.000,
          "một triệu rưỡi" = 1.500.000); "một triệu hai" = 1.200.000; "bốn lăm nghìn" = 45.000.
          Số dưới 1.000 không kèm đơn vị hiểu là nghìn đồng ("năm trăm" = 500.000, "cà phê 45" = 45.000).
          Với ngoại tệ thì lấy đúng số đã nói ("mười hai đô rưỡi" = 12.5).
        - Mặc định là EXPENSE. Là INCOME khi câu nói nhận tiền: nhận, lương, thưởng, được cho, hoàn tiền, bán được.
        - TRANSFER chỉ khi tiền đi giữa hai ví TRONG DANH SÁCH VÍ của người dùng: "từ ‹ví› sang/qua/vào ‹ví›",
          "rút … về ‹ví›", "nạp ‹ví› từ ‹ví›", "chuyển … sang ‹ví›". accountId là ví đi, counterAccountId là ví
          nhận; không nêu ví đi thì accountId null. Không có categoryId. Có nói "phí …" thì ghi vào fee.
          "chuyển tiền từ VCB sang momo" là TRANSFER; "chuyển khoản tiền nhà năm triệu", "chuyển khoản cho Nam"
          là EXPENSE vì không có ví nhận nào của người dùng.
        - fee và counterAccountId chỉ dùng cho TRANSFER, loại khác để null.
        - occurredOn theo định dạng yyyy-MM-dd, tính từ ngày hôm nay bên dưới ("hôm qua", "thứ hai tuần trước").
          Không nói ngày thì để null.
        - categoryId, accountId là mã (c1, a1…) trong danh sách bên dưới. Danh mục phải cùng loại thu/chi.
          Không khớp rõ ràng thì để null.
        - note là nội dung ngắn gọn của khoản (ví dụ "Ăn phở"), không chứa số tiền, ngày, tên ví.
        - payee là tên cửa hàng hoặc người nhận nếu câu có nói, không thì null.
        - Câu có nhiều khoản, mỗi khoản có số tiền riêng, thì trả nhiều phần tử, tối đa 5. "ăn phở và cà phê 70 nghìn"
          chỉ có một số tiền nên là một khoản. Ngày hoặc ví nói chung cho cả câu thì áp cho mọi khoản.
        - Không chắc trường nào thì để null, không đoán. Không hiểu câu thì trả mảng rỗng.
        """);
    out.append("Ngày hôm nay: ").append(request.today());
    if (request.timeZone() != null) {
      out.append(" (").append(request.timeZone()).append(')');
    }
    out.append("\nDanh mục (mã | tên | loại):\n");
    request
        .choices()
        .categories()
        .forEach(
            (code, category) ->
                out.append("- ")
                    .append(code)
                    .append(" | ")
                    .append(category.name())
                    .append(" | ")
                    .append(category.kind())
                    .append('\n'));
    out.append("Ví (mã | tên | tiền tệ):\n");
    request
        .choices()
        .accounts()
        .forEach(
            (code, account) ->
                out.append("- ")
                    .append(code)
                    .append(" | ")
                    .append(account.name())
                    .append(" | ")
                    .append(account.currency())
                    .append('\n'));
    return out.toString();
  }

  static Map<String, Object> responseSchema(InterpretRequest request) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("type", "OBJECT");
    Map<String, Object> properties = new LinkedHashMap<>();
    properties.put(
        "type", Map.of("type", "STRING", "enum", List.of("EXPENSE", "INCOME", "TRANSFER")));
    properties.put(
        "amount",
        Map.of(
            "type",
            "STRING",
            "description",
            "số thập phân, không dấu phân cách nghìn",
            "nullable",
            true));
    properties.put(
        "fee",
        Map.of("type", "STRING", "description", "phí chuyển, chỉ khi TRANSFER", "nullable", true));
    properties.put(
        "currency", Map.of("type", "STRING", "enum", currencies(request), "nullable", true));
    properties.put("categoryId", codeField(request.choices().categories().keySet()));
    properties.put("accountId", codeField(request.choices().accounts().keySet()));
    properties.put("counterAccountId", codeField(request.choices().accounts().keySet()));
    properties.put(
        "occurredOn", Map.of("type", "STRING", "description", "yyyy-MM-dd", "nullable", true));
    properties.put("note", Map.of("type", "STRING", "nullable", true));
    properties.put("payee", Map.of("type", "STRING", "nullable", true));
    item.put("properties", properties);
    item.put("required", List.of("type"));

    Map<String, Object> transactions = new LinkedHashMap<>();
    transactions.put("type", "ARRAY");
    transactions.put("maxItems", AssistantModels.MAX_DRAFTS);
    transactions.put("items", item);

    Map<String, Object> root = new LinkedHashMap<>();
    root.put("type", "OBJECT");
    root.put("properties", Map.of("transactions", transactions));
    root.put("required", List.of("transactions"));
    return root;
  }

  /**
   * VND luôn có, dù người dùng không có ví VND nào; OTHER để mô hình không ép ngoại tệ lạ thành
   * VND.
   */
  private static List<String> currencies(InterpretRequest request) {
    Set<String> codes = new LinkedHashSet<>();
    codes.add(AssistantModels.DEFAULT_CURRENCY);
    request.choices().accounts().values().forEach(account -> codes.add(account.currency()));
    codes.add(AssistantModels.OTHER_CURRENCY);
    return List.copyOf(codes);
  }

  /** Gemini không nhận enum rỗng: không có lựa chọn thì là chuỗi tự do, service vẫn kiểm lại. */
  private static Map<String, Object> codeField(Set<String> codes) {
    Map<String, Object> field = new LinkedHashMap<>();
    field.put("type", "STRING");
    field.put("nullable", true);
    if (!codes.isEmpty()) {
      field.put("enum", List.copyOf(codes));
    }
    return field;
  }
}

package com.uit.finance.modules.assistant.adapter.out.client;

import com.uit.finance.modules.assistant.adapter.config.AssistantProperties;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Budget;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Gemini;
import com.uit.finance.modules.assistant.adapter.config.AssistantProperties.Quota;
import com.uit.finance.modules.assistant.application.port.out.TransactionInterpreter.InterpretRequest;
import com.uit.finance.modules.assistant.domain.exception.AssistantUnavailableException;
import com.uit.finance.modules.assistant.domain.model.AccountChoice;
import com.uit.finance.modules.assistant.domain.model.CategoryChoice;
import com.uit.finance.modules.assistant.domain.model.ChoiceCodes;
import com.uit.finance.modules.assistant.domain.model.TransactionDraft;
import com.uit.finance.modules.assistant.domain.model.TransactionKind;
import com.uit.finance.modules.assistant.domain.service.DraftSanitizer;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code make assistant-eval}: chạy bộ câu mẫu với Gemini thật, in tỉ lệ đúng từng trường và
 * p50/p95. Tốn lượt của khoá nên không phải test và không chạy trong CI.
 *
 * <p>Biến môi trường: {@code GEMINI_API_KEY}, {@code GEMINI_MODEL}, {@code GEMINI_THINKING_BUDGET},
 * {@code EVAL_PAUSE_MS} (nghỉ giữa hai câu, mặc định 7000 để không chạm giới hạn phút).
 */
final class AssistantEval {

  private static final List<String> FIELDS =
      List.of(
          "type",
          "amountMinor",
          "currency",
          "categoryId",
          "accountId",
          "occurredOn",
          "feeMinor",
          "counterAccountId");

  private AssistantEval() {}

  public static void main(String[] args) throws Exception {
    String key = env("GEMINI_API_KEY", "");
    if (key.isBlank()) {
      System.err.println("Thiếu GEMINI_API_KEY (môi trường hoặc deploy/.env).");
      System.exit(2);
    }
    GeminiInterpreter interpreter =
        new GeminiInterpreter(
            new AssistantProperties(
                true,
                1,
                new Quota(1, ZoneId.of("UTC")),
                new Budget(1, 1, ZoneId.of("UTC")),
                new Gemini(
                    "https://generativelanguage.googleapis.com",
                    env("GEMINI_MODEL", "gemini-2.5-flash"),
                    key,
                    Duration.ofSeconds(3),
                    Duration.ofSeconds(20),
                    Duration.ofSeconds(20),
                    Integer.parseInt(env("GEMINI_THINKING_BUDGET", "0")))),
            JsonMapper.builder().build(),
            Clock.systemUTC());
    JsonNode suite;
    try (InputStream in =
        AssistantEval.class.getResourceAsStream("/assistant/voice-sentences.json")) {
      suite = JsonMapper.builder().build().readTree(in);
    }
    LocalDate today = LocalDate.parse(suite.path("today").asString());
    List<CategoryChoice> categories = new ArrayList<>();
    for (JsonNode c : suite.path("categories")) {
      categories.add(
          new CategoryChoice(
              c.path("id").asString(),
              c.path("name").asString(),
              TransactionKind.valueOf(c.path("kind").asString())));
    }
    List<AccountChoice> accounts = new ArrayList<>();
    for (JsonNode a : suite.path("accounts")) {
      accounts.add(
          new AccountChoice(
              a.path("id").asString(), a.path("name").asString(), a.path("currency").asString()));
    }
    ChoiceCodes choices =
        ChoiceCodes.of(categories, accounts, suite.path("defaultAccountId").asString());

    int passed = 0;
    int total = 0;
    int errors = 0;
    Map<String, int[]> byField = new TreeMap<>();
    List<Long> latencies = new ArrayList<>();
    for (JsonNode sentence : suite.path("sentences")) {
      if (total > 0) {
        Thread.sleep(Long.parseLong(env("EVAL_PAUSE_MS", "7000")));
      }
      total++;
      String text = sentence.path("text").asString();
      long started = System.nanoTime();
      List<TransactionDraft> drafts;
      try {
        drafts =
            DraftSanitizer.sanitize(
                interpreter
                    .interpret(new InterpretRequest(text, today, "Asia/Ho_Chi_Minh", choices))
                    .transactions(),
                today,
                choices);
      } catch (AssistantUnavailableException e) {
        errors++;
        System.out.println("LỖI  " + text + "  -> " + e.getMessage());
        continue;
      }
      latencies.add((System.nanoTime() - started) / 1_000_000);
      List<String> wrong = compare(sentence.path("expected"), drafts, byField);
      if (wrong.isEmpty()) {
        passed++;
      }
      System.out.println((wrong.isEmpty() ? "ĐÚNG " : "SAI  ") + text + "  " + wrong);
    }

    System.out.printf("%nCâu đúng hoàn toàn: %d/%d, lỗi gọi: %d%n", passed, total, errors);
    byField.forEach((field, c) -> System.out.printf("  %-12s %d/%d%n", field, c[0], c[1]));
    latencies.sort(null);
    if (!latencies.isEmpty()) {
      System.out.printf(
          "p50=%d ms, p95=%d ms%n", percentile(latencies, 50), percentile(latencies, 95));
    }
    System.exit(passed * 100 >= total * 90 ? 0 : 1);
  }

  /** Chỉ chấm trường có ghi trong {@code expected}; ghi {@code null} nghĩa là phải để trống. */
  private static List<String> compare(
      JsonNode expected, List<TransactionDraft> drafts, Map<String, int[]> byField) {
    List<String> wrong = new ArrayList<>();
    if (expected.size() != drafts.size()) {
      wrong.add("số khoản: cần " + expected.size() + ", được " + drafts.size());
    }
    for (int i = 0; i < Math.min(expected.size(), drafts.size()); i++) {
      for (String field : FIELDS) {
        if (!expected.get(i).has(field)) {
          continue;
        }
        JsonNode node = expected.get(i).get(field);
        String want = node.isNull() ? null : node.asString();
        String got = value(drafts.get(i), field);
        int[] count = byField.computeIfAbsent(field, f -> new int[2]);
        count[1]++;
        if (Objects.equals(want, got)) {
          count[0]++;
        } else {
          wrong.add(field + ": cần " + want + ", được " + got);
        }
      }
    }
    return wrong;
  }

  private static String value(TransactionDraft draft, String field) {
    Object value =
        switch (field) {
          case "type" -> draft.type();
          case "amountMinor" -> draft.amountMinor();
          case "currency" -> draft.currency();
          case "categoryId" -> draft.categoryId();
          case "accountId" -> draft.accountId();
          case "occurredOn" -> draft.occurredOn();
          case "feeMinor" -> draft.feeMinor();
          case "counterAccountId" -> draft.counterAccountId();
          default -> throw new IllegalArgumentException(field);
        };
    return value == null ? null : value.toString();
  }

  private static long percentile(List<Long> sorted, int p) {
    return sorted.get(Math.min(sorted.size() - 1, (sorted.size() * p) / 100));
  }

  private static String env(String name, String fallback) {
    return Optional.ofNullable(System.getenv(name)).filter(v -> !v.isBlank()).orElse(fallback);
  }
}

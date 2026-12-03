# ADR-010 – Nhập giao dịch bằng giọng nói (trợ lý AI)

**Status:** accepted · 2026-11-29 · sửa 2026-12-02 theo `VOICE-INPUT-PLAN-v3.md` (root repo)

## Context

Người dùng muốn bấm mic ở màn thêm giao dịch, nói "ăn phở bốn lăm nghìn hôm qua ví tiền mặt" và có form điền sẵn. App chuyển giọng nói thành chữ bằng công cụ của hệ điều hành; phần khó là hiểu câu tiếng Việt tự nhiên (số viết bằng chữ, "hôm qua", tên ví, danh mục) thành các trường của giao dịch.

Một mô hình ngôn ngữ (Gemini) làm tốt việc này, nhưng gọi thẳng từ app thì khoá API nằm trong APK và ai cũng lấy ra dùng được.

## Decision

### 1. Server làm trung gian, không lưu gì

`POST /api/v1/assistant/parse-transaction` (contract 2.5.0) nhận câu chữ, ngày hôm nay của máy, danh sách danh mục `{id, name, kind}` và ví `{id, name, currency}`; trả mảng giao dịch nháp. Module `assistant` không có bảng, không phát event, không ghi vào sổ. App luôn mở form để người dùng xác nhận rồi ghi qua sync như mọi giao dịch khác.

### 2. Gemini ở chế độ JSON theo schema

- `generateContent` với `responseMimeType: application/json` + `responseSchema`, `temperature: 0`.
- Server đổi id danh mục, ví thành mã ngắn `c1…`, `a1…` cho từng request. Schema là **enum đúng các mã đó**, nên mô hình không trả được mã lạ và schema không phình vì UUID. Mã được đổi lại id thật ở bước kiểm.
- Số tiền là chuỗi thập phân theo đơn vị chính kèm `currency`. Câu nói không nêu ngoại tệ thì là **VND, không suy từ ví**: suy từ ví sẽ biến "bốn lăm nghìn" thành 45.000 đô. `OTHER` = ngoại tệ không ví nào dùng, số tiền bị bỏ.
- Prompt hệ thống tiếng Việt nêu cách đọc tiền (k, nghìn, triệu, củ, rưỡi), mặc định là chi, ngày tương đối tính từ `today`, không chắc thì để null.
- Model dòng Flash, tên ở cấu hình `app.assistant.gemini.model`. Khoá chỉ từ biến môi trường `GEMINI_API_KEY`, gửi bằng header `x-goog-api-key` (không nằm trong URL, không lọt vào log).

### 3. Kiểm lại kết quả trên server (`DraftSanitizer`)

Trường sai bị bỏ thành null, không làm hỏng cả câu: số tiền ngoài 1…10^15, lẻ quá số chữ số của tiền tệ, mã không có trong danh sách, danh mục khác loại thu/chi, ngày trước 01/01/2000 hoặc quá một năm tới. Ghi chú, người nhận bị cắt độ dài; tối đa 5 giao dịch.

### 4. Lỗi và giới hạn

- Gemini lỗi, quá **hạn chót tổng 4,5 s** (timeout đọc chỉ tính giữa hai lần nhận dữ liệu nên không đủ; app chờ 6 s), hết lượt, JSON hỏng hoặc chưa cấu hình khoá → `503 assistant.unavailable`. Đây là tín hiệu để app dùng bộ đọc trên máy, không phải lỗi hiện cho người dùng.
- Thêm `ErrorCategory.UNAVAILABLE` → HTTP 503 và `RATE_LIMITED` → HTTP 429 trong `shared` (trước đây chưa có category nào cho dịch vụ phụ trợ lỗi).
- 5 lần/phút/user và body 96 KB (300 danh mục tên tiếng Việt), cấu hình ở `app.request-limits`.
- Chuyển tiền (`TRANSFER`) chỉ khi câu nói đưa tiền giữa hai ví của chính user. Ví nhận phải khác ví đi và cùng tiền tệ, sai thì bỏ. Không nêu ví đi thì dùng `defaultAccountId` (ví đang chọn trên form); đó là tác dụng duy nhất của trường này.

### 5. Riêng tư

- App chỉ gửi câu vừa nói và tên danh mục, tên ví. Không gửi số dư, lịch sử, tên người dùng.
- Endpoint nằm trong `app.idempotency.excluded-paths`: bộ lọc idempotency lưu nguyên response vào Redis 24 giờ, trong đó có ghi chú lấy từ câu nói. Endpoint không ghi gì nên không cần chống gửi lặp.
- Server không lưu và không log câu nói; log chỉ có kết quả (`OK`, `UNAVAILABLE`), số giao dịch và thời gian.
- Câu nói đi qua Google: app xin đồng ý ở lần dùng đầu và có công tắc tắt (khi đó chỉ dùng bộ đọc trên máy).

### 6. Hạn mức, trần hệ thống, chịu tải

Khoá Gemini miễn phí có giới hạn theo phút và theo ngày cho **cả hệ thống**, nên phải chia và chặn trước.

| Cơ chế | Khi chạm | User mất lượt |
|---|---|---|
| Công tắc `app.assistant.enabled`, thiếu khoá | `503` | Không |
| 5 lần/phút/user (`request-limits`) | `429 request.rate_limited` | Không |
| Hạn mức ngày mỗi user, mặc định 20, mở lại 00:00 giờ Việt Nam (`AssistantQuota`) | `429 assistant.quota_exceeded` | — |
| Trần hệ thống theo phút và ngày = 80% giới hạn của khoá (`AssistantBudget`) | `503` | Không |
| Tối đa 8 lời gọi đồng thời mỗi instance | `503` | Không |
| Ngắt mạch: ≥ 50% lỗi trong 20 lần gần nhất (từ 10 lần), thử lại sau 30 s | `503` | Không |
| Gemini trả 429: ngừng gọi theo `Retry-After`, không có thì 60 s, tối đa 1 giờ | `503` | Không |

- Thứ tự: giới hạn phút (filter) → công tắc → kiểm đầu vào → trừ lượt user → trần hệ thống → đồng thời, ngắt mạch → gọi. Hỏng sau khi trừ thì **hoàn lượt** của user.
- **Trần hệ thống chỉ hoàn khi chưa gọi tới Google** (`Reason.providerCalled`). Không hoàn thì lúc ngắt mạch mở, mỗi request đến đốt một lượt của cả ngày; hoàn cả khi đã gọi thì đếm thiếu so với Google.
- Đếm bằng script Lua trong Redis nên đúng với nhiều instance. Vé giữ ngày đã trừ, nên hoàn lượt qua nửa đêm vẫn đúng ngày. **Redis lỗi thì từ chối** (`503`), ngược với bộ giới hạn theo phút: không đếm được thì không được gọi AI.
- Ngày của hạn mức tính theo giờ Việt Nam ở server, không theo múi giờ app gửi. Ngày của trần hệ thống tính theo `America/Los_Angeles`, giờ Google dùng để đặt lại giới hạn.
- Lỗi `429 assistant.quota_exceeded` giữ thân RFC 7807 chuẩn, không kèm số liệu: app gọi `GET /api/v1/assistant/quota`.
- `resilience4j` bản lõi, cấu hình bằng code; không dùng starter Spring.
- Trường hợp vẫn mất lượt: server đã trả `200` mà app không nhận được, hoặc instance chết giữa lúc trừ và hoàn.

### 7. Đo đếm

Mỗi request tới được use case để lại một dòng log (`AssistantTelemetry`): kết quả, thời gian, số khoản và loại, model, phiên bản prompt, token, trần còn lại. Kiểu `ParseEvent` không có chỗ chứa câu nói; ArchUnit chỉ cho `adapter.out.telemetry` và `adapter.out.redis` dùng logger, và cấm hai nơi đó đụng tới các kiểu mang nội dung.

`make assistant-eval` chấm Gemini thật trên `src/test/resources/assistant/voice-sentences.json`. Chạy lại khi đổi prompt hoặc model.

## Consequences

- Một phụ thuộc ngoài mới; khi nó lỗi tính năng vẫn chạy nhờ bộ đọc trên máy, chỉ kém thông minh hơn.
- Chi phí theo lượt gọi, giới hạn bởi rate limit. Đổi nhà cung cấp chỉ cần thay `GeminiInterpreter` (port `TransactionInterpreter`).
- Test tích hợp thay Gemini bằng một HTTP server trong JVM, không gọi mạng thật.

# Gami Check-in Service

Backend cho tính năng điểm danh hàng ngày nhận Lotus+ (use case Gami-1).

Stack: Java 21, Spring Boot 3.5, Spring Security, PostgreSQL 16, Redis 7 (Redisson), Liquibase, Caffeine.

## Chạy dự án

```bash
docker compose up -d postgres redis          # PostgreSQL :5434, Redis :6381
ADMIN_USERNAME=admin ADMIN_PASSWORD='Admin@12345' mvn spring-boot:run
```

Hoặc chạy cả ứng dụng trong Docker:

```bash
export JWT_SECRET=$(openssl rand -base64 48)
ADMIN_PASSWORD='Admin@12345' docker compose --profile app up -d --build
```

- Swagger UI: http://localhost:8080/swagger-ui.html
- Postman: import `postman/Gami-Checkin.postman_collection.json`. Chạy Register rồi Login, token được lưu tự động.
- Test: `mvn test` (cần Docker, Testcontainers tự dựng PostgreSQL và Redis).

| Biến môi trường | Mặc định | Ghi chú |
|---|---|---|
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | localhost:5434/gami | |
| `REDIS_ADDRESS`, `REDIS_PASSWORD` | redis://localhost:6381 | |
| `JWT_SECRET` | khóa dev | Base64, tối thiểu 32 byte. Bắt buộc đặt ở môi trường thật. |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | trống | Có giá trị thì tạo tài khoản ADMIN lúc khởi động. |
| `CORS_ALLOWED_ORIGINS` | http://localhost:3000 | |

## API

| # | Method | Path | Mô tả |
|---|---|---|---|
| 1 | POST | `/api/v1/auth/register` | Tạo người dùng |
| | POST | `/api/v1/auth/login` | Đăng nhập, nhận access token + refresh token |
| | POST | `/api/v1/auth/refresh` | Đổi refresh token (rotation) |
| | POST | `/api/v1/auth/logout` | Thu hồi token |
| 2 | GET | `/api/v1/users/me` | Profile và số dư Lotus+ |
| 3 | GET | `/api/v1/checkins/status` | Trạng thái 7 mốc thưởng, lịch tháng, trạng thái nút hôm nay |
| 4 | POST | `/api/v1/checkins` | Điểm danh |
| 5 | GET | `/api/v1/points/history?page=0&size=20&type=CHECKIN` | Lịch sử điểm, phân trang đầy đủ |
| 6 | POST | `/api/v1/points/deduct` | Trừ điểm, header `Idempotency-Key` bắt buộc |
| | GET | `/api/v1/checkins/leaderboard` | Xếp hạng tháng (cập nhật qua outbox) |
| | GET/PUT | `/api/v1/admin/checkin-rewards` | CMS cấu hình điểm theo ngày (ADMIN) |
| | GET | `/api/v1/admin/outbox/stats` | Số event outbox theo trạng thái, độ dài dead-letter stream (ADMIN) |
| | POST | `/api/v1/admin/outbox/retry-failed` | Đưa event FAILED về hàng đợi (ADMIN) |

`todayStatus` trong API trạng thái ứng với ba trạng thái của nút trên màn hình:
`AVAILABLE` hiện nút Điểm danh, `CHECKED_IN` hiện nút Đã điểm danh (disable),
`OUT_OF_WINDOW` hiện nhãn "Khung giờ điểm danh: 9h-11h và 19h-21h". Thêm `MONTHLY_LIMIT_REACHED` khi đã đủ 7 ngày.

Lỗi trả về thống nhất một dạng:

```json
{"timestamp":"...","status":409,"code":"ALREADY_CHECKED_IN","message":"Hôm nay bạn đã điểm danh","path":"/api/v1/checkins"}
```

## Quy tắc nghiệp vụ

- Khung giờ 09:00-11:00 và 19:00-21:00 theo giờ `Asia/Ho_Chi_Minh`, dạng nửa mở (11:00 đã ngoài khung). Cấu hình ở `app.checkin.windows`.
- Mỗi ngày tối đa một lần, mỗi tháng tối đa 7 lần, không cần liên tiếp. Lần thứ k trong tháng nhận điểm của mốc k (1, 2, 3, 5, 8, 13, 21). Sang tháng mới đếm lại từ mốc 1.
- Bảng điểm nằm ở bảng `checkin_reward_config`, sửa được qua API admin mà không cần deploy.

## Thiết kế

### Bảo mật

- Mật khẩu băm BCrypt. Đăng nhập với username không tồn tại vẫn chạy một lần so khớp BCrypt giả, để thời gian phản hồi không lộ username nào có thật.
- Access token là JWT HS256, sống 15 phút, mang `sub`, `role`, `jti`. Filter dựng principal từ claim nên mỗi request không phải query database.
- Refresh token là chuỗi ngẫu nhiên 256 bit. Database chỉ lưu SHA-256 của nó. Mỗi lần refresh, token cũ bị thu hồi bằng câu `UPDATE ... WHERE revoked_at IS NULL`, nên hai request refresh đồng thời chỉ một cái thành công. Token đã rotate mà bị dùng lại thì cả chuỗi token cùng `family_id` bị thu hồi, vì đó là dấu hiệu token bị đánh cắp.
- Logout đưa `jti` của access token vào Redis với TTL bằng thời gian còn lại của token. Khi không kiểm tra được blacklist (Redis lỗi), mặc định filter từ chối token. `app.security.revocation-check-fail-open: true` đổi lựa chọn này sang ưu tiên tính sẵn sàng.
- Chống brute-force: rate limit 10 lần đăng nhập mỗi phút mỗi IP, và khóa username 15 phút sau 5 lần sai. Bộ đếm nằm trên Redis nên có hiệu lực trên mọi instance.
- Stateless, tắt CSRF (không dùng cookie), CORS theo whitelist, header CSP và Referrer-Policy. Phân quyền `ROLE_ADMIN` cho `/api/v1/admin/**`.

### Điểm danh: bốn lớp chặn trùng

1. Kiểm tra khung giờ trong bộ nhớ.
2. Đọc Redis bitmap `checkin:{yyyy-MM}:{userId}`. Bit N là ngày N trong tháng. Bấm lặp bị chặn ở đây mà không chạm database hay lock. BITCOUNT cho số lần đã điểm danh, nên mốc thưởng tiếp theo cũng lấy luôn từ bitmap.
3. Redisson lock `lock:checkin:{userId}` (chờ 2s, lease 10s), đọc lại bitmap bên trong lock. Lock bao ngoài transaction và chỉ nhả sau commit, nên người giữ lock kế tiếp luôn thấy dữ liệu đã commit.
4. Unique index `(user_id, checkin_date)` và `(user_id, checkin_month, day_index)` trong PostgreSQL. Lớp này vẫn đứng vững khi Redis mất dữ liệu hoặc lease hết hạn giữa chừng.

Trong một transaction gồm: ghi `checkin_record`, cộng điểm bằng `UPDATE users SET lotus_point = lotus_point + ? ... RETURNING`, ghi `point_transaction` và ghi `outbox_event`. Sau commit mới đánh dấu bit trên Redis và xóa cache profile.

Bitmap dùng bit 0 làm dấu "đã dựng". Khi key mất (Redis restart, eviction), lần đọc kế tiếp dựng lại từ database. Bit 0 được ghi sau cùng, để người đọc đồng thời không bao giờ thấy một bitmap "đã dựng" mà còn thiếu ngày. Khi Redis không truy cập được, việc đọc chuyển sang database và lock được bỏ qua; lúc đó unique index là lớp bảo vệ.

### Trừ điểm

- `UPDATE users SET lotus_point = lotus_point - :x WHERE id = :id AND lotus_point >= :x RETURNING lotus_point`. Điều kiện đủ số dư nằm trong câu SQL, row lock của UPDATE tuần tự hóa các giao dịch của cùng một user, không cần lock phân tán. Thêm `CHECK (lotus_point >= 0)` ở mức schema.
- Idempotency: unique index một phần `(user_id, idempotency_key) WHERE idempotency_key IS NOT NULL`. Request trùng key đến đồng thời sẽ vi phạm unique, transaction của nó rollback cả phần trừ điểm, sau đó service trả lại giao dịch gốc với `replayed=true`. Cùng key nhưng khác số điểm trả 409.

### Cache nhiều tầng và chống cache stampede

`MultiLevelCache` dùng cho profile và bảng cấu hình thưởng:

| Tầng | Công nghệ | TTL (profile / thưởng) |
|---|---|---|
| L1 | Caffeine AsyncCache, trong từng instance | 10s / 1 phút |
| L2 | Redis (Redisson bucket, JSON) | 10 phút / 1 giờ, cộng jitter 0-10% |

Chống stampede theo thứ tự từ rẻ tới đắt:

- Single-flight trong process: mọi request đồng thời cho cùng một key nhận chung một `CompletableFuture`. Loader chạy trên virtual thread và không nằm trong `ConcurrentHashMap.compute`, nên không ghim carrier thread.
- Single-flight phân tán: L2 miss thì chỉ instance giữ lock `lock:cache:...` được gọi database. Các instance khác chờ rồi đọc lại L2 (double-checked). Chờ quá 3 giây thì tự nạp, chấp nhận thêm một lần đọc database thay vì treo request.
- Probabilistic early expiration (XFetch): mỗi entry lưu thời gian tính `delta` và `expireAt`. Key nóng được làm mới ở nền với xác suất tăng dần khi gần hết hạn, người đọc vẫn nhận giá trị cũ ngay lập tức.
- TTL jitter để các key ghi cùng lúc không hết hạn cùng lúc.
- Cache giá trị null với TTL 30 giây, chặn cache penetration bằng id không tồn tại.

Invalidation: xóa L2, xóa L1 cục bộ, rồi phát lên Redis topic `cache:invalidation` để các instance khác xóa L1. Việc xóa chạy sau khi transaction commit, và được lặp lại sau 500ms (delayed double delete) để gỡ trường hợp một request đọc dữ liệu cũ trước commit rồi ghi ngược vào cache. Redis lỗi thì cache chuyển sang gọi thẳng loader.

`MultiLevelCacheIT` cho 200 request đồng thời vào một key nguội, loader chậm 200ms: loader chỉ chạy 1 lần.

### Transactional outbox

Event (`USER_REGISTERED`, `CHECKIN_COMPLETED`, `POINTS_DEDUCTED`) được ghi vào `outbox_event` trong cùng transaction với thay đổi nghiệp vụ (`Propagation.MANDATORY` bắt buộc điều đó). Như vậy không có trường hợp đã cộng điểm mà mất event, hoặc phát event cho một giao dịch đã rollback.

- `OutboxRelay` chạy mỗi giây: `SELECT ... FOR UPDATE SKIP LOCKED LIMIT 200`, đẩy vào Redis Stream `stream:point-events`, đánh dấu `PUBLISHED`. Nhiều instance chạy song song, mỗi instance nhận một lô khác nhau. Lỗi thì retry theo exponential backoff, quá 10 lần chuyển `FAILED`. Partial index `WHERE status = 'PENDING'` giữ truy vấn quét nhỏ dù bảng lớn dần. Event đã publish được dọn sau 7 ngày.
- Giao nhận at-least-once. `PointEventConsumer` đọc theo consumer group, chống xử lý trùng bằng marker `SETNX` theo event id, rồi cập nhật leaderboard (Redis sorted set). Khi khởi động lại, consumer xử lý nốt các message đã đọc mà chưa ack. `OutboxFlowIT` mô phỏng relay chết sau XADD, event được phát hai lần, leaderboard vẫn chỉ cộng một lần.

### Rate limit

Token bucket chạy trong một Lua script trên Redis. Đọc, nạp lại và trừ token diễn ra nguyên tử, nên giới hạn đúng trên toàn cụm. Thời gian lấy từ `TIME` của Redis, các instance lệch đồng hồ vẫn đếm như nhau. Script được nạp một lần (`SCRIPT LOAD`, gọi bằng `EVALSHA`), gặp `NOSCRIPT` sau khi Redis restart thì nạp lại.

`RateLimitInterceptor` chạy sau Spring Security, nên khóa theo user id đã xác thực chứ không theo dữ liệu client gửi. Mọi request vào `/api/**` trừ vào bucket mặc định, endpoint có `@RateLimit` trừ thêm bucket riêng:

| Policy | Khóa | Giới hạn |
|---|---|---|
| `user-default` | user | 120 / phút |
| `ip-default` (chưa đăng nhập) | IP | 60 / phút |
| `register` | IP | 5 / 10 phút |
| `login` | IP | 10 / phút |
| `refresh` | IP | 20 / phút |
| `checkin` | user | 5 / 10 giây |
| `deduct` | user | 20 / phút |

Response có `X-RateLimit-Limit`, `X-RateLimit-Remaining`. Vượt giới hạn trả 429 kèm `Retry-After` tính từ thời điểm bucket có lại token. Khi circuit breaker của Redis mở, giới hạn chuyển sang bucket cục bộ trong từng instance (Caffeine). Lúc đó giới hạn lỏng hơn vì tính riêng từng instance, nhưng không mở toang. Sau load balancer cần đặt `FORWARD_HEADERS_STRATEGY` để lấy đúng IP client.

### Retry và chịu lỗi

| Thành phần | Cơ chế |
|---|---|
| Transaction PostgreSQL | `DbRetry` (Resilience4j): tối đa 3 lần, exponential backoff 50ms x2 có jitter. Chỉ retry lỗi tạm thời: deadlock, lock timeout, serialization failure, mất kết nối. Không retry lỗi nghiệp vụ hay vi phạm ràng buộc. Mỗi lần thử là một transaction mới trọn vẹn. Hết lượt thì trả 503 kèm `Retry-After`. |
| Lệnh Redis | Redisson tự gửi lại 2 lần, cách 200ms, timeout 1s. |
| Redis sập | Circuit breaker `redis`: lỗi từ 50% trong 20 lệnh gần nhất thì mở 10s, sau đó half-open thử 5 lệnh. Khi mở: cache đọc thẳng database, bitmap điểm danh đọc từ `checkin_record`, lock điểm danh nhường cho unique index, rate limit dùng bucket cục bộ. Health `/actuator/health` báo trạng thái breaker. |
| Ghi Redis bị lỡ | `RedisRepairQueue`: lệnh xóa cache hoặc xóa bitmap không tới được Redis được xếp hàng và thử lại với exponential backoff có jitter (0,5s tới 30s, bỏ sau 2 giờ). Nhờ vậy khi Redis sống lại, L2 không phục vụ dữ liệu cũ. |
| Outbox relay | Gửi cả lô qua Redis pipeline. Mỗi event retry tối đa 10 lần, backoff mũ 2s tới 30 phút với jitter, sau đó `FAILED`. Admin xem bằng `/admin/outbox/stats` và gửi lại bằng `/admin/outbox/retry-failed`. |
| Consumer Redis Stream | Message lỗi không ack, nằm trong pending list. Mỗi 30s, `XAUTOCLAIM` nhận lại message treo quá 30s của bất kỳ consumer nào (kể cả instance đã chết). Quá 5 lần giao thì chuyển sang `stream:point-events:dlq` và ack, để một message hỏng không chặn cả nhóm. Nếu Redis mất consumer group (flush, restart không có persistence), consumer tạo lại group và đọc từ đầu stream mới, không phải chờ restart ứng dụng. |
| Client | Trừ điểm có `Idempotency-Key`, điểm danh tự idempotent theo ngày, nên client gửi lại sau 429, 503 hoặc timeout đều an toàn. |

Đã thử trên ứng dụng thật: tắt Redis giữa chừng, breaker chuyển OPEN, `/users/me`, `/checkins/status`, `/points/history` vẫn trả 200, mỗi request khoảng 3-4ms. Bật lại Redis, breaker qua HALF_OPEN rồi CLOSED, rate limit quay về bucket chung trên Redis.

### Database

- Liquibase (`src/main/resources/db/changelog`), Hibernate chỉ `validate` schema.
- ID lấy từ sequence với `INCREMENT BY 50` (pooled optimizer), nên Hibernate batch insert được, không phải gọi sequence mỗi dòng như IDENTITY.
- Index theo đúng truy vấn: `(user_id, created_at DESC, id DESC)` và `(user_id, type, created_at DESC, id DESC)` cho lịch sử điểm. Hai unique index của `checkin_record` vừa chặn trùng vừa phục vụ việc dựng lại bitmap.
- `open-in-view: false`, Hikari tối đa 20 kết nối, `reWriteBatchedInserts`, `hibernate.jdbc.batch_size: 50`.

### Hiệu năng khác

- Virtual threads (Java 21) cho Tomcat, scheduler và loader của cache.
- API trạng thái điểm danh chỉ đọc Redis (bitmap và cache thưởng), không chạm PostgreSQL trong trường hợp thường.
- Gzip response JSON trên 1KB. Graceful shutdown.

## Kiểm thử

`mvn test`: 35 test, gồm:

| Test | Nội dung |
|---|---|
| `CheckinWindowPolicyTest` | Biên khung giờ 08:59:59, 09:00, 10:59:59, 11:00, 21:00 |
| `CheckinServiceIT` | Ngoài khung giờ; trùng trong ngày; 7 ngày không liên tiếp nhận 1+2+3+5+8+13+21 = 53 điểm, ngày thứ 8 bị chặn, sang tháng nhận lại 1 điểm; 32 request đồng thời chỉ cộng 1 lần; mất bitmap Redis vẫn dựng lại đúng |
| `PointServiceIT` | Idempotency; 20 lệnh trừ 10 điểm đồng thời trên số dư 53 thì đúng 5 lệnh thành công, còn 3 điểm; phân trang và lọc theo loại |
| `MultiLevelCacheIT` | Stampede trên key nguội; cache null; evict |
| `AuthApiIT` | 401 khi thiếu hoặc sai token, 403 với API admin, khóa tài khoản sau 5 lần sai |
| `OutboxFlowIT` | Outbox, Redis Stream, consumer idempotent; admin requeue event FAILED; consumer tự hồi phục khi Redis mất stream và group |
| `DeadLetterIT` | Message hỏng được retry rồi chuyển sang dead-letter stream |
| `RateLimitIT`, `LocalTokenBucketTest` | 429 kèm `Retry-After` ở lần điểm danh thứ 6 trong 10 giây; bucket tách theo subject; nạp lại token theo thời gian |
| `DbRetryIT` | Retry lỗi tạm thời tới khi thành công, dừng sau 3 lần, không retry lỗi nghiệp vụ hay ràng buộc |
| `RedisGuardTest` | Breaker mở sau chuỗi lỗi và ngừng gọi Redis; lỗi nghiệp vụ không làm breaker mở |
| `RedisRepairQueueTest` | Lệnh Redis bị lỗi được thử lại tới khi thành công |

## Throughput

Đo bằng k6, kịch bản ở thư mục `loadtest/`. Ứng dụng chạy trong Docker, giới hạn 4 CPU, heap 2 GB. PostgreSQL 16, Redis 7 và k6 cùng nằm trên một máy (Apple Silicon 10 nhân, Docker VM 10 CPU, 8 GB). k6 chạy trong cùng Docker network với ứng dụng. Bảng dưới đo trên 30.000 user và 50.000 dòng lịch sử điểm, nạp thẳng vào database ở phiên bản trước của bộ load test; mỗi user có số dư lớn nên mọi lệnh trừ điểm đều thành công. Rate limit vẫn bật, hạn mức nâng cao để không chặn request. Mỗi kịch bản 64 VU, chạy 30 giây sau warm-up.

| API | Throughput | p50 | p95 | p99 | Lỗi |
|---|---|---|---|---|---|
| `GET /users/me` | 9.811 req/s | 4,7 ms | 15,3 ms | 32,3 ms | 0 |
| `GET /checkins/status` | 9.181 req/s | 5,2 ms | 14,4 ms | 32,1 ms | 0 |
| `GET /points/history` (trang 20 dòng + COUNT) | 5.295 req/s | 9,7 ms | 24,3 ms | 49,5 ms | 0 |
| `POST /points/deduct` | 2.780 req/s | 18,0 ms | 51,8 ms | 93,0 ms | 0 |
| `POST /checkins` (20.000 user khác nhau) | 1.469 req/s | 35,0 ms | 85,8 ms | 199,5 ms | 0 |
| Trộn: 45% status, 35% profile, 15% lịch sử, 5% trừ điểm | 5.085 req/s | 8,1 ms | 30,1 ms | 66,9 ms | 0 |

Sau bài điểm danh, database có đúng 20.000 `checkin_record` của 20.000 user và 20.000 giao dịch cộng điểm.

Ứng dụng dùng hết 4 CPU ở mọi kịch bản, nên con số trên là trần CPU của ứng dụng, không phải trần của công cụ đo. Ở các API đọc, PostgreSQL gần như không tải (dưới 3% CPU): profile và trạng thái điểm danh được phục vụ hoàn toàn từ cache và bitmap.

Bài đo phát hiện outbox relay chậm hơn tốc độ ghi. Relay gửi từng XADD một, nên lúc ghi dồn dập, số event PENDING tăng lên vài nghìn. Relay được sửa để gửi cả lô qua Redis pipeline và cập nhật trạng thái bằng một câu UPDATE:

| | Trước | Sau |
|---|---|---|
| Relay, 50.000 event PENDING nạp sẵn | 5.649 event/s | 22.880 event/s |
| `POST /points/deduct` | 2.095 req/s | 2.780 req/s |

Sau khi sửa, backlog lúc tải cao nhất chỉ vài nghìn event và xả hết ngay khi tải dừng.

Chạy lại:

```bash
java -jar target/gami-checkin-service-1.0.0.jar --spring.config.additional-location=loadtest/application-loadtest.yml
USERS=2000 loadtest/run.sh mixed 64 30s        # me | status | history | deduct | checkin | mixed
```

Bộ load test hiện không nạp dữ liệu vào database. Bước `setup()` của k6 tự đăng ký `USERS` user qua `/auth/register`, đăng nhập lấy token, và với các kịch bản cần số dư thì điểm danh một lần cho mỗi user. Hệ quả:
- Mỗi user chỉ có 1 điểm, nên kịch bản `deduct` hiện chủ yếu đo nhánh từ chối 422 INSUFFICIENT_POINTS. Kết quả của kịch bản này không so được với bảng trên.
- Số liệu của phần đo nằm ở dòng `{ scenario:<tên> }`. Throughput bằng số request ở dòng đó chia cho `DURATION`, vì k6 chia cho toàn bộ thời gian chạy, tính cả bước setup (BCrypt).
- User tạo ra có tiền tố `lt` và ở lại trong database sau khi chạy. Cần xóa thủ công nếu không muốn giữ.

Lưu ý khi đọc số liệu:
- Mọi thành phần chung một máy, nên ứng dụng tranh CPU với PostgreSQL, Redis và k6. Triển khai tách máy sẽ cho số cao hơn.
- Chạy k6 trong Docker, gọi ra ứng dụng trên host qua `host.docker.internal`, chỉ được khoảng 2.400 req/s. Lớp NAT của Docker Desktop khi đó mới là nút nghẽn.

## Giới hạn đã biết

- Access token của tài khoản bị khóa vẫn dùng được tới khi hết hạn (tối đa 15 phút). Nếu cần thu hồi tức thì, thêm `token_version` cho user.
- `totalElements` của lịch sử điểm cần một câu `COUNT`. Với user có rất nhiều giao dịch nên chuyển sang phân trang keyset.
- `RedisRepairQueue` nằm trong bộ nhớ. Instance chết thì các lệnh đang chờ mất theo, độ cũ của dữ liệu khi đó bị chặn bởi TTL của key.
- Nếu commit thành công nhưng kết nối đứt trước khi nhận phản hồi, lần retry gặp unique index và trả 409 ALREADY_CHECKED_IN, dù điểm đã được cộng. API trạng thái vẫn hiển thị đúng.
# Gami-Check-in

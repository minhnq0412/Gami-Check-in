package com.wiinvent.gami.common;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Dữ liệu không hợp lệ"),
    MISSING_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "Thiếu header Idempotency-Key"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "Chưa xác thực hoặc token không hợp lệ"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Tên đăng nhập hoặc mật khẩu không đúng"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Refresh token không hợp lệ hoặc đã hết hạn"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "Không có quyền truy cập"),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN, "Tài khoản đã bị khóa"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng"),
    USERNAME_TAKEN(HttpStatus.CONFLICT, "Tên đăng nhập đã tồn tại"),
    ALREADY_CHECKED_IN(HttpStatus.CONFLICT, "Hôm nay bạn đã điểm danh"),
    CHECKIN_IN_PROGRESS(HttpStatus.CONFLICT, "Yêu cầu điểm danh đang được xử lý"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "Idempotency-Key đã được dùng cho một yêu cầu khác"),
    OUT_OF_CHECKIN_WINDOW(HttpStatus.UNPROCESSABLE_ENTITY, "Ngoài khung giờ điểm danh"),
    MONTHLY_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY, "Bạn đã điểm danh đủ số ngày tối đa trong tháng"),
    INSUFFICIENT_POINTS(HttpStatus.UNPROCESSABLE_ENTITY, "Số dư Lotus+ không đủ"),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "Quá nhiều yêu cầu, vui lòng thử lại sau"),
    ACCOUNT_TEMPORARILY_LOCKED(HttpStatus.TOO_MANY_REQUESTS, "Đăng nhập sai quá nhiều lần, vui lòng thử lại sau"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Lỗi hệ thống"),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Hệ thống đang bận, vui lòng thử lại sau");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }
}

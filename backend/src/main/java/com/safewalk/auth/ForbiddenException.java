package com.safewalk.auth;

/**
 * 로그인은 했지만 이 기능을 쓸 권한이 없는 경우 (예: 관리자 전용 기능).
 * GlobalExceptionHandler가 403으로 변환한다.
 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}

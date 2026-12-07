package com.safewalk.report;

/** 위험구역이 없음. GlobalExceptionHandler가 404로 변환한다. */
public class RiskAreaNotFoundException extends RuntimeException {

    public RiskAreaNotFoundException(String message) {
        super(message);
    }
}

package com.safewalk.report;

/** 이미 처리된(승인·반려) 제보를 다시 처리하려는 경우. GlobalExceptionHandler가 409로 변환한다. */
public class RiskReportStateException extends RuntimeException {

    public RiskReportStateException(String message) {
        super(message);
    }
}

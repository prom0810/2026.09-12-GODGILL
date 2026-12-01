package com.safewalk.global;

import com.safewalk.auth.DuplicateEmailException;
import com.safewalk.auth.DuplicatePhoneException;
import com.safewalk.auth.InvalidCredentialsException;
import com.safewalk.auth.ForbiddenException;
import com.safewalk.auth.UnauthorizedException;
import com.safewalk.emergency.EmergencyAlreadyOpenException;
import com.safewalk.emergency.EmergencyNotFoundException;
import com.safewalk.emergency.EmergencyStateException;
import com.safewalk.guardian.DuplicateGuardianException;
import com.safewalk.guardian.GuardianNotFoundException;
import com.safewalk.guardian.GuardianStateException;
import com.safewalk.guardian.GuardianVerificationException;
import com.safewalk.guardian.VerificationTooSoonException;
import com.safewalk.location.LocationNotFoundException;
import com.safewalk.notification.NotificationNotFoundException;
import com.safewalk.report.RiskAreaNotFoundException;
import com.safewalk.report.RiskReportNotFoundException;
import com.safewalk.report.RiskReportStateException;
import com.safewalk.route.RouteNotFoundException;
import com.safewalk.route.RouteStateException;
import com.safewalk.sensor.SensorStreamException;
import com.safewalk.wearable.WearableConnectionException;
import com.safewalk.wearable.WearableNotFoundException;
import com.safewalk.storage.ImageStorageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.LinkedHashMap;
import org.springframework.dao.DataAccessException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 전역 예외 처리기.
 * 보안 필터, DB 설정 등 다른 전역 인프라 코드도 이 패키지(global)에 함께 위치시킨다.
 * 인터셉터({@link AuthInterceptor})에서 던진 예외도 이곳에서 처리된다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgument(IllegalArgumentException e) {
        return fail(HttpStatus.BAD_REQUEST, e, "잘못된 요청입니다.");
    }

    /** JSON 형식 오류, 타입 불일치(예: guardians에 배열이 아닌 값) 등 요청 바디를 읽지 못한 경우 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotReadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("요청 본문(JSON) 형식이 올바르지 않습니다."));
    }

    /** 경로 변수 타입 불일치. 예: DELETE /api/guardians/abc */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("요청 값의 형식이 올바르지 않습니다: " + e.getName()));
    }

    @ExceptionHandler(GuardianNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleGuardianNotFound(GuardianNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "보호자를 찾을 수 없습니다.");
    }

    @ExceptionHandler(LocationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleLocationNotFound(LocationNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "위치 공유 세션을 찾을 수 없습니다.");
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleRedisUnavailable(DataAccessException e) {
        log.error("데이터 저장소 접근 실패", e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("위치 저장소에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요."));
    }

    @ExceptionHandler(NotificationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotificationNotFound(NotificationNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "알림을 찾을 수 없습니다.");
    }

    @ExceptionHandler(RiskAreaNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleRiskAreaNotFound(RiskAreaNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "위험구역을 찾을 수 없습니다.");
    }

    /** 이미 승인·반려된 제보를 다시 처리 → 409 */
    @ExceptionHandler(RiskReportStateException.class)
    public ResponseEntity<ApiResponse<Void>> handleRiskReportState(RiskReportStateException e) {
        return fail(HttpStatus.CONFLICT, e, "이미 처리된 제보입니다.");
    }

    @ExceptionHandler(RiskReportNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleRiskReportNotFound(RiskReportNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "제보를 찾을 수 없습니다.");
    }

    /** 필수 폼/쿼리 값 누락. 예: 제보 작성 시 lat 없음 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParameter(MissingServletRequestParameterException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("필수 값이 없습니다: " + e.getParameterName()));
    }

    /** 필수 파일 누락. 예: 사진 추가 시 images 없음 */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingPart(MissingServletRequestPartException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("필수 파일이 없습니다: " + e.getRequestPartName()));
    }

    /** 업로드 크기 초과 (application.yml의 spring.servlet.multipart 제한) */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("파일이 너무 큽니다. 사진 1장은 10MB 이하로 올려 주세요."));
    }

    /** multipart 요청 형식 오류 */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMultipart(MultipartException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("파일 업로드 요청(multipart/form-data) 형식이 올바르지 않습니다."));
    }

    /** Content-Type 불일치. 예: 사진 업로드 API에 JSON으로 요청 */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaType(HttpMediaTypeNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("지원하지 않는 요청 형식입니다: " + e.getContentType()));
    }

    /** 이미지 저장소(Supabase Storage) 통신 실패. 원인은 서버 로그에만 남긴다. */
    @ExceptionHandler(ImageStorageException.class)
    public ResponseEntity<ApiResponse<Void>> handleImageStorage(ImageStorageException e) {
        log.error("이미지 저장소 오류", e);
        return fail(HttpStatus.BAD_GATEWAY, e, "이미지 저장소 처리 중 오류가 발생했습니다.");
    }

    /** 존재하지 않는 경로 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body(ApiResponse.fail("존재하지 않는 API입니다."));
    }

    /** 경로는 있지만 지원하지 않는 HTTP 메서드. 예: DELETE /api/guardians (ID 없음) */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("지원하지 않는 요청 방식입니다: " + e.getMethod()));
    }

    @ExceptionHandler(DuplicateEmailException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicateEmail(DuplicateEmailException e) {
        return fail(HttpStatus.CONFLICT, e, "이미 가입된 이메일입니다.");
    }

    @ExceptionHandler(DuplicatePhoneException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicatePhone(DuplicatePhoneException e) {
        return fail(HttpStatus.CONFLICT, e, "이미 가입된 전화번호입니다.");
    }

    @ExceptionHandler(DuplicateGuardianException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicateGuardian(DuplicateGuardianException e) {
        return fail(HttpStatus.CONFLICT, e, "이미 등록된 보호자입니다.");
    }

    /** 보호자 연결 상태가 맞지 않음. 예: 이미 연결된 보호자에게 다시 초대 */
    @ExceptionHandler(GuardianStateException.class)
    public ResponseEntity<ApiResponse<Void>> handleGuardianState(GuardianStateException e) {
        return fail(HttpStatus.CONFLICT, e, "현재 보호자 연결 상태에서는 처리할 수 없습니다.");
    }

    /** 보호자 인증번호 확인 실패 → 400 + data { reason, remainingAttempts } */
    @ExceptionHandler(GuardianVerificationException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleGuardianVerification(GuardianVerificationException e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", e.getReason().name());
        data.put("remainingAttempts", e.getRemainingAttempts());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiResponse<>(false, data, e.getMessage()));
    }

    /** 인증번호 재발송 1분 제한 → 429 + data { retryAfterSeconds } + Retry-After 헤더 */
    @ExceptionHandler(VerificationTooSoonException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleVerificationTooSoon(VerificationTooSoonException e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("retryAfterSeconds", e.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).contentType(MediaType.APPLICATION_JSON)
                .header("Retry-After", String.valueOf(e.getRetryAfterSeconds()))
                .body(new ApiResponse<>(false, data, e.getMessage()));
    }

    @ExceptionHandler(EmergencyNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleEmergencyNotFound(EmergencyNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "SOS를 찾을 수 없습니다.");
    }

    /** 이미 진행 중인 SOS가 있음 → data.emergencyId로 기존 사건을 알려 준다 (앱은 그 사건으로 이어서 진행) */
    @ExceptionHandler(EmergencyAlreadyOpenException.class)
    public ResponseEntity<ApiResponse<Map<String, Long>>> handleEmergencyAlreadyOpen(EmergencyAlreadyOpenException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiResponse<>(false, Map.of("emergencyId", e.getEmergencyId()), e.getMessage()));
    }

    /** 긴급 사건 상태가 맞지 않음. 예: 이미 종료된 SOS를 다시 종료 */
    @ExceptionHandler(EmergencyStateException.class)
    public ResponseEntity<ApiResponse<Void>> handleEmergencyState(EmergencyStateException e) {
        return fail(HttpStatus.CONFLICT, e, "현재 SOS 상태에서는 처리할 수 없습니다.");
    }

    @ExceptionHandler(WearableNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleWearableNotFound(WearableNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "웨어러블 기기를 찾을 수 없습니다.");
    }

    /**
     * 웨어러블 연결 규칙에 걸림 → 409 + data { reason, currentWearable }.
     * reason: SWITCH_REQUIRED / GUIDANCE_IN_PROGRESS / IN_USE_BY_OTHER_ACCOUNT
     */
    @ExceptionHandler(WearableConnectionException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleWearableConnection(WearableConnectionException e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", e.getReason().name());
        data.put("currentWearable", e.getCurrentWearable());
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiResponse<>(false, data, e.getMessage()));
    }

    /** 센서 배치를 받을 수 없음 → 409 + data { reason }. 앱은 워치 스트리밍을 멈춘다 */
    @ExceptionHandler(SensorStreamException.class)
    public ResponseEntity<ApiResponse<Map<String, Object>>> handleSensorStream(SensorStreamException e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", e.getReason().name());
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiResponse<>(false, data, e.getMessage()));
    }

    @ExceptionHandler(RouteNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleRouteNotFound(RouteNotFoundException e) {
        return fail(HttpStatus.NOT_FOUND, e, "경로를 찾을 수 없습니다.");
    }

    /** 경로 상태가 맞지 않음. 예: 이미 도착 처리된 경로를 다시 종료 */
    @ExceptionHandler(RouteStateException.class)
    public ResponseEntity<ApiResponse<Void>> handleRouteState(RouteStateException e) {
        return fail(HttpStatus.CONFLICT, e, "현재 경로 상태에서는 처리할 수 없습니다.");
    }

    /** 코드 검사를 통과했지만 DB 제약(UNIQUE 등)에 걸린 경우. 예: 같은 전화번호로 동시에 가입 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleDataIntegrity(DataIntegrityViolationException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_JSON)
                .body(ApiResponse.fail("이미 등록된 정보와 중복됩니다."));
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ApiResponse<Void>> handleInvalidCredentials(InvalidCredentialsException e) {
        return fail(HttpStatus.UNAUTHORIZED, e, "인증에 실패했습니다.");
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ApiResponse<Void>> handleForbidden(ForbiddenException e) {
        return fail(HttpStatus.FORBIDDEN, e, "권한이 없습니다.");
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ApiResponse<Void>> handleUnauthorized(UnauthorizedException e) {
        return fail(HttpStatus.UNAUTHORIZED, e, "로그인이 필요합니다.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e) {
        return fail(HttpStatus.INTERNAL_SERVER_ERROR, e, "서버 내부 오류가 발생했습니다.");
    }

    private ResponseEntity<ApiResponse<Void>> fail(HttpStatus status, Exception e, String defaultMessage) {
        String message = e.getMessage() != null ? e.getMessage() : defaultMessage;
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(ApiResponse.fail(message));
    }
}

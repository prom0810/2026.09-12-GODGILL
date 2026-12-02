package com.safewalk.auth;

/**
 * 회원가입/로그인 공통 응답. Android는 accessToken을 저장해 이후 요청에 사용한다.
 */
/** admin: 관리자 여부 (DB users.is_admin). 앱은 true일 때만 위험구역 관리·제보 승인 버튼을 보여 준다 */
public record AuthResponse(Long userId, String email, String userType, String accessToken, boolean admin) {
}

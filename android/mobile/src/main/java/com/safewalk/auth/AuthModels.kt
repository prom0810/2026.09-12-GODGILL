package com.safewalk.auth

/** 백엔드 SignupRequest와 필드를 맞춘 네트워크 요청 모델 (com.safewalk.auth.SignupRequest, 백엔드). */
data class SignupApiRequest(
    val email: String,
    val password: String,
    val name: String,
    val phone: String,
    val userType: String,
    val guardians: List<GuardianSignupApiRequest> = emptyList(),
    val birthDate: String? = null,
)

data class GuardianSignupApiRequest(
    val name: String,
    val phone: String,
    val relationship: String = "PARENT",
    val isPrimary: Boolean = true,
    val canViewLocation: Boolean = true,
)

/** 백엔드 LoginRequest와 필드를 맞춘 네트워크 요청 모델. */
data class LoginApiRequest(
    val email: String,
    val password: String,
)

/** 백엔드 AuthResponse와 필드를 맞춘 응답 모델. */
data class AuthApiResult(
    val userId: Long,
    val email: String,
    val userType: String,
    val accessToken: String,
    /** 관리자 여부 (서버 users.is_admin). true면 위험구역 관리·제보 승인 버튼을 보여 준다 */
    val admin: Boolean = false,
)

package com.safewalk.auth

import android.content.Context

/**
 * 로그인/회원가입으로 발급받은 JWT와 최소 사용자 정보를 기기에 저장한다.
 * 지금은 일반 SharedPreferences를 쓴다 — 운영 단계로 가면
 * androidx.security의 EncryptedSharedPreferences로 교체하는 것을 권장한다.
 */
class TokenStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("safewalk_auth", Context.MODE_PRIVATE)

    fun save(result: AuthApiResult) {
        prefs.edit()
            .putString(KEY_ACCESS_TOKEN, result.accessToken)
            .putLong(KEY_USER_ID, result.userId)
            .putString(KEY_EMAIL, result.email)
            .putString(KEY_USER_TYPE, result.userType)
            .putBoolean(KEY_ADMIN, result.admin)
            .apply()
    }

    fun accessToken(): String? = prefs.getString(KEY_ACCESS_TOKEN, null)

    fun isLoggedIn(): Boolean = !accessToken().isNullOrBlank()

    fun email(): String? = prefs.getString(KEY_EMAIL, null)

    /** 로그인한 사용자 ID (없으면 null). 계정별로 저장하는 값(워치 연결 등)의 키로 쓴다 */
    fun userId(): Long? = prefs.getLong(KEY_USER_ID, 0L).takeIf { it > 0L }

    fun userType(): String? = prefs.getString(KEY_USER_TYPE, null)

    /** 관리자 여부. 로그인할 때 받은 값이라, DB에서 바꾸면 다시 로그인해야 반영된다 */
    fun isAdmin(): Boolean = prefs.getBoolean(KEY_ADMIN, false)

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_EMAIL = "email"
        private const val KEY_USER_TYPE = "user_type"
        private const val KEY_ADMIN = "is_admin"
    }
}

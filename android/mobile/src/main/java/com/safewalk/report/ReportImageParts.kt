package com.safewalk.report

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.safewalk.common.network.ApiClient

/**
 * 갤러리에서 고른 사진을 제보 API용 multipart 파일로 읽는다 (제보 작성·사진 추가 공용).
 * 서버와 같은 규칙을 미리 검사한다: JPEG/PNG/WebP, 1장당 10MB 이하, 제보당 최대 3장.
 */
object ReportImageParts {
    const val MAX_IMAGES = 3
    const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    private val ALLOWED_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")

    fun read(context: Context, uri: Uri): ApiClient.MultipartPart {
        val resolver = context.contentResolver
        val contentType = resolver.getType(uri).orEmpty()
        require(contentType in ALLOWED_IMAGE_TYPES) { "JPEG, PNG, WebP 사진만 첨부할 수 있습니다." }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("선택한 사진을 읽을 수 없습니다.")
        require(bytes.size <= MAX_IMAGE_BYTES) { "사진은 한 장당 10MB 이하여야 합니다." }
        return ApiClient.MultipartPart(
            fieldName = "images",
            fileName = displayName(context, uri),
            contentType = contentType,
            bytes = bytes,
        )
    }

    private fun displayName(context: Context, uri: Uri): String {
        val name = context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        return name?.takeIf { it.isNotBlank() } ?: "report-image.jpg"
    }
}

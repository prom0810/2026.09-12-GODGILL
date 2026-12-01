package com.safewalk.map.model

/** 성공한 조회만 재사용한다. 만료 뒤 조회 실패 시 오래된 안전시설 데이터로 대체하지 않는다. */
internal class TimedDataCache<T : Any>(
    private val lifetimeMillis: Long,
    private val clock: MonotonicClock = SystemMonotonicClock,
) {
    private var value: T? = null
    private var loadedAt = 0L

    @Synchronized
    fun get(load: () -> T): T {
        val age = clock.nowMillis() - loadedAt
        value?.let { if (age in 0 until lifetimeMillis) return it }
        return load().also {
            value = it
            loadedAt = clock.nowMillis()
        }
    }
}

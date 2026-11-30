package com.safewalk.map.model

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class TimedDataCacheTest {
    @Test
    fun `successful complete data is reused until expiry and then refreshed`() {
        var time = 0L
        var requests = 0
        val cache = TimedDataCache<Int>(300_000, MonotonicClock { time })
        assertEquals(1, cache.get { ++requests })
        time = 299_999
        assertEquals(1, cache.get { ++requests })
        time = 300_000
        assertEquals(2, cache.get { ++requests })
        assertEquals(2, requests)
    }

    @Test
    fun `failed refresh does not silently return stale data and the next request retries`() {
        var time = 0L
        val cache = TimedDataCache<String>(100, MonotonicClock { time })
        cache.get { "old" }
        time = 100
        try {
            cache.get { throw IOException("incomplete facility response") }
            fail("Expired data must not mask a failed refresh")
        } catch (_: IOException) { }
        assertEquals("new", cache.get { "new" })
    }
}

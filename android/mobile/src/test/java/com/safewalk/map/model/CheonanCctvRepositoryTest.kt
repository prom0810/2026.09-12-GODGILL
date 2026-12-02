package com.safewalk.map.model

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class CheonanCctvRepositoryTest {
    @Test
    fun `bundled public data loads without network and preserves security purposes`() {
        val csv = requireNotNull(javaClass.classLoader?.getResourceAsStream("cheonan_cctv.csv"))
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        var reads = 0
        val repository = CheonanCctvRepository { reads++; csv }

        val sites = repository.loadNearCheonanStation()

        assertEquals(542, sites.size)
        assertEquals(1495, sites.sumOf { it.cameraCount })
        assertTrue(sites.any { it.purpose.contains("방범") })
        assertSame(sites, repository.loadNearCheonanStation())
        assertEquals(1, reads)
    }

    @Test
    fun `BOM quoted addresses and mixed purposes at the same coordinates are handled`() {
        val repository = CheonanCctvRepository {
            "\uFEFF소재지도로명주소,소재지지번주소,설치목적구분,카메라대수,위도,경도\n" +
                "\"도로, 1\",,교통단속,1,36.8100,127.1467\n" +
                "도로 1,,생활방범,2,36.8100,127.1467\n" +
                "외부,,생활방범,1,37.0,127.0\n" +
                "잘못된 행,,생활방범,1,NaN,127.1467\n"
        }

        val site = repository.loadNearCheonanStation().single()
        assertEquals("도로, 1", site.address)
        assertEquals("생활방범", site.purpose)
        assertEquals(3, site.cameraCount)
    }

    @Test(expected = IOException::class)
    fun `maintenance HTML fails explicitly instead of producing an empty successful load`() {
        CheonanCctvRepository { "<!DOCTYPE html><title>페이지 준비중</title>" }.loadNearCheonanStation()
    }
}

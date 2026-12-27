package com.zhousl.aether.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderQuotaTest {
    private fun config(baseUrl: String, keys: List<String>) = LlmProviderConfig(
        id = "quota-test-" + baseUrl.hashCode(),
        providerId = "quota",
        name = "Quota",
        piProviderId = "openai-compatible",
        apiKey = keys.firstOrNull().orEmpty(),
        apiKeys = keys,
        baseUrl = baseUrl,
        modelId = "model",
    )

    @Test
    fun parsesMalibuUsage() {
        val quota = parseMalibuQuota(
            JSONObject(
                """{"quota":{"daily_tokens_remaining":1000000,""" +
                    """"daily_tokens_limit":1000000,"daily_tokens_used":0,""" +
                    """"resets_at":"2026-12-28T00:00:00Z"}}""",
            ),
            nowMillis = 1_000L,
        )!!
        assertEquals(1_000_000L, quota.remaining)
        assertEquals(ProviderQuotaSource.Api, quota.source)
        assertTrue(quota.resetAtMillis > 0L)
    }

    @Test
    fun parsesQuotumUsage() {
        val quota = parseQuotumQuota(
            JSONObject(
                """{"balance":{"free":{"tokens_left":4000000,""" +
                    """"limit":4000000,"reset":"2026-12-28T00:00:00Z"}}}""",
            ),
            nowMillis = 1_000L,
        )!!
        assertEquals(4_000_000L, quota.remaining)
        assertEquals(ProviderQuotaSource.Api, quota.source)
    }

    @Test
    fun pooledRemainingSumsAcrossKeys() {
        ProviderQuotaCache.clear()
        val malibu = config(
            "https://api.malibu.tech/v1",
            listOf("k1", "k2", "k3", "k4"),
        )
        malibu.effectiveApiKeys().forEach { key ->
            ProviderQuotaCache.seed(
                malibu,
                key,
                ProviderKeyQuota(
                    remaining = 1_000_000L,
                    limit = 1_000_000L,
                    source = ProviderQuotaSource.Api,
                    fetchedAtMillis = System.currentTimeMillis(),
                ),
            )
        }
        val pooled = ProviderQuotaCache.pooledQuota(malibu, emptyMap())
        assertEquals(4_000_000L, pooled.remaining)
        assertEquals(ProviderQuotaSource.Api, pooled.source)
        assertEquals(1.0, ProviderQuotaCache.selectionScore(malibu), 0.001)
        ProviderQuotaCache.clear()
    }

    @Test
    fun inferwayEstimateIsAllowanceMinusLocalToday() {
        val now = System.currentTimeMillis()
        val inferway = config("https://api.inferway.ai/v1", listOf("k1"))
        val usage = ProviderKeyUsageTotals(
            dayStartMillis = utcDayStartMillis(now),
            tokensToday = 600_000L,
        )
        val quota = estimatedKeyQuota(inferway, usage, now)!!
        assertEquals(2_000_000L, quota.remaining)
        assertEquals(ProviderQuotaSource.Estimated, quota.source)
    }

    @Test
    fun kitaniEstimateCountsRequests() {
        val now = System.currentTimeMillis()
        val kitani = config("https://api.kitani.ai/v1", listOf("k1"))
        val usage = ProviderKeyUsageTotals(
            dayStartMillis = utcDayStartMillis(now),
            requestsToday = 50L,
        )
        val quota = estimatedKeyQuota(kitani, usage, now)!!
        assertEquals(150L, quota.remaining)
        assertEquals(ProviderQuotaUnit.Requests, quota.unit)
    }

    @Test
    fun unknownProviderHasNoEstimate() {
        val other = config("https://api.example.com/v1", listOf("k1"))
        assertNull(estimatedKeyQuota(other, null, System.currentTimeMillis()))
        assertNull(quotaApiKind(other.baseUrl))
        assertEquals("malibu", quotaApiKind("https://api.malibu.tech/v1"))
        assertEquals("quotum", quotaApiKind("https://api.quotum.org/v1"))
    }

    @Test
    fun exhaustedPoolScoresZero() {
        ProviderQuotaCache.clear()
        val quotum = config("https://api.quotum.org/v1", listOf("k1"))
        ProviderQuotaCache.seed(
            quotum,
            "k1",
            ProviderKeyQuota(
                remaining = 0L,
                limit = 4_000_000L,
                source = ProviderQuotaSource.Api,
                fetchedAtMillis = System.currentTimeMillis(),
            ),
        )
        assertEquals(0.0, ProviderQuotaCache.selectionScore(quotum), 0.001)
        ProviderQuotaCache.clear()
    }
}

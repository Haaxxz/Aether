package com.zhousl.aether.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderKeyRotationTest {
    @Test
    fun authErrorsParkKeyForOneHour() {
        val failure = classifyProviderKeyFailure("HTTP 401 invalid_api_key")
        assertTrue(failure!!.isAuthError)
        assertEquals(60L * 60L * 1_000L, failure.cooldownMillis)
    }

    @Test
    fun rateLimitUsesRetryAfterWhenPresent() {
        val failure = classifyProviderKeyFailure("429 Too Many Requests, Retry-After: 120")
        assertTrue(failure!!.isRateLimitError)
        assertEquals(120_000L, failure.cooldownMillis)
    }

    @Test
    fun rateLimitDefaultsToSixtySeconds() {
        val failure = classifyProviderKeyFailure("quota exceeded for this account")
        assertTrue(failure!!.isRateLimitError)
        assertEquals(60_000L, failure.cooldownMillis)
    }

    @Test
    fun serverErrorsDoNotRotateKeys() {
        assertNull(classifyProviderKeyFailure("HTTP 503 upstream unavailable"))
        assertNull(classifyProviderKeyFailure("request timed out"))
    }

    @Test
    fun cooldownSkipsParkedKeyUntilItExpires() {
        val config = LlmProviderConfig(
            id = "rotation-test-provider",
            providerId = "rotation",
            name = "Rotation",
            piProviderId = "openai-compatible",
            apiKey = "key-one",
            apiKeys = listOf("key-one", "key-two"),
            baseUrl = "https://api.example.com/v1",
            modelId = "model",
        )
        val now = 1_000_000L
        ProviderKeyCooldowns.markCooldown(config.id, "key-one", 60_000L, nowMillis = now)

        assertTrue(ProviderKeyCooldowns.isCoolingDown(config.id, "key-one", nowMillis = now))
        assertFalse(ProviderKeyCooldowns.allKeysCoolingDown(config, nowMillis = now))
        assertEquals("key-two", ProviderKeyCooldowns.firstAvailableKey(config, nowMillis = now))
        assertEquals(
            "key-one",
            ProviderKeyCooldowns.firstAvailableKey(config, nowMillis = now + 61_000L),
        )
    }
}

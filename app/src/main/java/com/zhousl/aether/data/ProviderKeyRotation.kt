package com.zhousl.aether.data

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory API-key cooldowns for multi-key providers. A key that hits an
 * auth error (401/403) or a rate limit (429/quota) is parked — 1h for auth,
 * 60s (or the provider's Retry-After) for limits — and the same model is
 * retried with the next key of the same provider before model fallback
 * moves on. Keyed by provider config id + SHA-256 of the key; key values
 * themselves are never stored in logs or diagnostics.
 */
object ProviderKeyCooldowns {
    private val cooldownUntilMillis = ConcurrentHashMap<String, Long>()

    private fun cooldownKey(providerConfigId: String, apiKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(apiKey.trim().toByteArray(Charsets.UTF_8))
        return providerConfigId + "#" + digest.joinToString("") { "%02x".format(it) }
    }

    fun markCooldown(
        providerConfigId: String,
        apiKey: String,
        durationMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (providerConfigId.isBlank() || apiKey.isBlank() || durationMillis <= 0L) return
        cooldownUntilMillis[cooldownKey(providerConfigId, apiKey)] = nowMillis + durationMillis
    }

    fun isCoolingDown(
        providerConfigId: String,
        apiKey: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val until = cooldownUntilMillis[cooldownKey(providerConfigId, apiKey)] ?: return false
        if (until <= nowMillis) {
            cooldownUntilMillis.remove(cooldownKey(providerConfigId, apiKey), until)
            return false
        }
        return true
    }

    /** First key of [config] not in cooldown, or null when the pool is exhausted. */
    fun firstAvailableKey(
        config: LlmProviderConfig,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? = config.effectiveApiKeys().firstOrNull { key ->
        !isCoolingDown(config.id, key, nowMillis)
    }

    /** True when every key of an API-key provider is parked (pool exhausted). */
    fun allKeysCoolingDown(
        config: LlmProviderConfig,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (config.authMethod != ProviderAuthMethod.ApiKey) return false
        val keys = config.effectiveApiKeys()
        return keys.isNotEmpty() && keys.all { key -> isCoolingDown(config.id, key, nowMillis) }
    }
}

data class ProviderKeyFailure(
    val isAuthError: Boolean,
    val isRateLimitError: Boolean,
    val cooldownMillis: Long,
)

private const val AuthKeyCooldownMillis = 60L * 60L * 1_000L
private const val RateLimitKeyCooldownMillis = 60L * 1_000L
private const val MaxRetryAfterCooldownMillis = 60L * 60L * 1_000L

/**
 * Classifies a turn failure as a per-key failure (rotate to the next key of
 * the same provider) or not (model/provider fallback as before). Returns
 * null for errors a different key would not fix, e.g. 5xx or timeouts.
 */
fun classifyProviderKeyFailure(errorText: String): ProviderKeyFailure? {
    val errorCode = Regex("""\b(401|403|429)\b""").find(errorText)?.value
    val isAuthError = errorCode == "401" || errorCode == "403" ||
        errorText.contains("invalid_api_key", ignoreCase = true) ||
        errorText.contains("Invalid API key", ignoreCase = true) ||
        errorText.contains("authentication", ignoreCase = true)
    if (isAuthError) {
        return ProviderKeyFailure(
            isAuthError = true,
            isRateLimitError = false,
            cooldownMillis = AuthKeyCooldownMillis,
        )
    }
    val isRateLimitError = errorCode == "429" ||
        errorText.contains("rate limit", ignoreCase = true) ||
        errorText.contains("rate_limit", ignoreCase = true) ||
        errorText.contains("too many requests", ignoreCase = true) ||
        errorText.contains("quota", ignoreCase = true) ||
        errorText.contains("resource_exhausted", ignoreCase = true) ||
        errorText.contains("resource exhausted", ignoreCase = true)
    if (!isRateLimitError) return null
    return ProviderKeyFailure(
        isAuthError = false,
        isRateLimitError = true,
        cooldownMillis = parseRetryAfterMillis(errorText) ?: RateLimitKeyCooldownMillis,
    )
}

/** Best-effort Retry-After extraction from provider error text, in millis. */
private fun parseRetryAfterMillis(errorText: String): Long? {
    val match = Regex(
        """retry[-_ ]?after["']?\s*[:=]?\s*(\d+(?:\.\d+)?)\s*(ms|s|sec|seconds?|m|min|minutes?)?""",
        RegexOption.IGNORE_CASE,
    ).find(errorText) ?: return null
    val value = match.groupValues[1].toDoubleOrNull() ?: return null
    val unit = match.groupValues[2].lowercase()
    val millis = when {
        unit == "ms" -> value
        unit.startsWith("m") -> value * 60_000.0
        else -> value * 1_000.0
    }
    return millis.toLong().coerceIn(1_000L, MaxRetryAfterCooldownMillis)
}

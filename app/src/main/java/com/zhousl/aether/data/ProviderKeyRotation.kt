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
/** Aggregate health of one pooled provider token, for list/settings UI. */
data class ProviderKeyPoolHealth(
    val totalKeys: Int,
    val availableKeys: Int,
    val limitedKeys: Int,
    val deadKeys: Int,
)

/**
 * Locally tracked consumption for one pooled key. Real remaining quota
 * comes from ProviderQuota where the provider exposes it; this ledger
 * counts tokens actually consumed through Aether (API-reported usage
 * when the response carries it, otherwise the local estimate, tracked
 * separately) and feeds labelled allowance estimates elsewhere. A pooled
 * provider's combined figure is the SUM across its
 * keys — e.g. Google with 5 account keys is one provider token whose
 * consumed total is all 5 accounts summed.
 */
data class ProviderKeyUsageTotals(
    val tokensConsumed: Long = 0L,
    val apiReportedTokens: Long = 0L,
    val estimatedTokens: Long = 0L,
    val requests: Long = 0L,
    /** UTC day bucket for allowance estimates (see ProviderQuota). */
    val dayStartMillis: Long = 0L,
    val tokensToday: Long = 0L,
    val requestsToday: Long = 0L,
) {
    operator fun plus(other: ProviderKeyUsageTotals): ProviderKeyUsageTotals =
        ProviderKeyUsageTotals(
            tokensConsumed = tokensConsumed + other.tokensConsumed,
            apiReportedTokens = apiReportedTokens + other.apiReportedTokens,
            estimatedTokens = estimatedTokens + other.estimatedTokens,
            requests = requests + other.requests,
            dayStartMillis = maxOf(dayStartMillis, other.dayStartMillis),
            tokensToday = (if (dayStartMillis >= other.dayStartMillis) tokensToday else 0L) +
                (if (other.dayStartMillis >= dayStartMillis) other.tokensToday else 0L),
            requestsToday = (if (dayStartMillis >= other.dayStartMillis) requestsToday else 0L) +
                (if (other.dayStartMillis >= dayStartMillis) other.requestsToday else 0L),
        )
}

/** Stable non-secret identity for a pooled key (SHA-256 hex). */
fun providerKeyUsageId(apiKey: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(apiKey.trim().toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/** Combined (summed) local consumption across every key in the pool. */
fun LlmProviderConfig.pooledUsageTotals(
    usageByKeyId: Map<String, ProviderKeyUsageTotals>,
): ProviderKeyUsageTotals = effectiveApiKeys()
    .fold(ProviderKeyUsageTotals()) { total, key ->
        total + (usageByKeyId[providerKeyUsageId(key)] ?: ProviderKeyUsageTotals())
    }

object ProviderKeyCooldowns {
    private data class CooldownEntry(
        val untilMillis: Long,
        val isAuthError: Boolean,
    )

    private val cooldownUntilMillis = ConcurrentHashMap<String, CooldownEntry>()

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
        isAuthError: Boolean = false,
    ) {
        if (providerConfigId.isBlank() || apiKey.isBlank() || durationMillis <= 0L) return
        cooldownUntilMillis[cooldownKey(providerConfigId, apiKey)] = CooldownEntry(
            untilMillis = nowMillis + durationMillis,
            isAuthError = isAuthError,
        )
    }

    fun isCoolingDown(
        providerConfigId: String,
        apiKey: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val entry = cooldownUntilMillis[cooldownKey(providerConfigId, apiKey)] ?: return false
        if (entry.untilMillis <= nowMillis) {
            cooldownUntilMillis.remove(cooldownKey(providerConfigId, apiKey), entry)
            return false
        }
        return true
    }

    /**
     * One aggregate health line for the pooled provider token — counts
     * only, never per-key rows: available / rate-limited / dead (auth).
     */
    fun poolHealth(
        config: LlmProviderConfig,
        nowMillis: Long = System.currentTimeMillis(),
    ): ProviderKeyPoolHealth {
        val keys = config.effectiveApiKeys()
        var limited = 0
        var dead = 0
        for (key in keys) {
            val entry = cooldownUntilMillis[cooldownKey(config.id, key)] ?: continue
            if (entry.untilMillis <= nowMillis) {
                cooldownUntilMillis.remove(cooldownKey(config.id, key), entry)
                continue
            }
            if (entry.isAuthError) dead += 1 else limited += 1
        }
        return ProviderKeyPoolHealth(
            totalKeys = keys.size,
            availableKeys = (keys.size - limited - dead).coerceAtLeast(0),
            limitedKeys = limited,
            deadKeys = dead,
        )
    }

    /** First key of [config] not in cooldown, or null when the pool is exhausted. */
    fun firstAvailableKey(
        config: LlmProviderConfig,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? = firstAvailableKey(config.id, config.effectiveApiKeys(), nowMillis)

    /** First pooled key not in cooldown, or null when the pool is exhausted. */
    fun firstAvailableKey(
        providerConfigId: String,
        keys: List<String>,
        nowMillis: Long = System.currentTimeMillis(),
    ): String? = keys.firstOrNull { key ->
        !isCoolingDown(providerConfigId, key, nowMillis)
    }

    /** Per-key state for the expanded pool detail: available/limited/dead. */
    fun keyState(
        config: LlmProviderConfig,
        apiKey: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val entry = cooldownUntilMillis[cooldownKey(config.id, apiKey)]
            ?: return "available"
        if (entry.untilMillis <= nowMillis) {
            cooldownUntilMillis.remove(cooldownKey(config.id, apiKey), entry)
            return "available"
        }
        return if (entry.isAuthError) "dead" else "limited"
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

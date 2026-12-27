package com.zhousl.aether.data

import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Remaining-quota display for pooled providers.
 *
 * Real numbers where the provider exposes them to an API key (verified
 * live 27 Dec 2026): Malibu `GET /v1/usage` and Quotum `GET /v1/usage`.
 * Inferway's billing/usage endpoints are console-session only (401 with
 * an API key) and Kitani has no quota endpoint. Per Shihas: providers
 * that share the numbers show quota, others don't — no estimated
 * remaining figure is ever displayed. Allowance estimates below are
 * internal-only, feeding selection ordering alongside health/cooldowns.
 */
enum class ProviderQuotaSource { Api, Estimated, LocalOnly }

enum class ProviderQuotaUnit { Tokens, Requests }

data class ProviderKeyQuota(
    val remaining: Long? = null,
    val limit: Long? = null,
    val used: Long? = null,
    val unit: ProviderQuotaUnit = ProviderQuotaUnit.Tokens,
    val resetAtMillis: Long = 0L,
    val source: ProviderQuotaSource = ProviderQuotaSource.LocalOnly,
    val fetchedAtMillis: Long = 0L,
) {
    /** 0..1 fraction remaining, or null when unknown. */
    val remainingFraction: Double?
        get() {
            val r = remaining ?: return null
            val l = limit?.takeIf { it > 0L } ?: return if (r > 0L) 1.0 else 0.0
            return (r.toDouble() / l.toDouble()).coerceIn(0.0, 1.0)
        }

    val isExhausted: Boolean get() = remaining != null && remaining <= 0L
}

/** Pooled (summed) quota across every key of one provider token. */
data class PooledProviderQuota(
    val remaining: Long? = null,
    val limit: Long? = null,
    val unit: ProviderQuotaUnit = ProviderQuotaUnit.Tokens,
    val resetAtMillis: Long = 0L,
    /** Weakest source in the pool: Api only when every key reported. */
    val source: ProviderQuotaSource = ProviderQuotaSource.LocalOnly,
    val perKey: List<ProviderKeyQuota> = emptyList(),
) {
    val remainingFraction: Double?
        get() {
            val r = remaining ?: return null
            val l = limit?.takeIf { it > 0L } ?: return if (r > 0L) 1.0 else 0.0
            return (r.toDouble() / l.toDouble()).coerceIn(0.0, 1.0)
        }
}

private fun hostOf(baseUrl: String): String =
    runCatching { URL(baseUrl.trim()).host.lowercase() }.getOrDefault("")

/** Providers whose usage endpoint answers an API key with real quota. */
fun quotaApiKind(baseUrl: String): String? = when {
    hostOf(baseUrl).endsWith("malibu.tech") -> "malibu"
    hostOf(baseUrl).endsWith("quotum.org") -> "quotum"
    else -> null
}

/** Malibu: quota.daily_tokens_remaining / _limit / _used / resets_at. */
fun parseMalibuQuota(json: JSONObject, nowMillis: Long): ProviderKeyQuota? {
    val quota = json.optJSONObject("quota") ?: return null
    if (!quota.has("daily_tokens_remaining")) return null
    return ProviderKeyQuota(
        remaining = quota.optLong("daily_tokens_remaining"),
        limit = quota.optLong("daily_tokens_limit").takeIf { it > 0L },
        used = quota.optLong("daily_tokens_used"),
        resetAtMillis = parseQuotaResetMillis(quota.optString("resets_at")),
        source = ProviderQuotaSource.Api,
        fetchedAtMillis = nowMillis,
    )
}

/** Quotum: balance.free.tokens_left / limit / reset. */
fun parseQuotumQuota(json: JSONObject, nowMillis: Long): ProviderKeyQuota? {
    val free = json.optJSONObject("balance")?.optJSONObject("free") ?: return null
    if (!free.has("tokens_left")) return null
    return ProviderKeyQuota(
        remaining = free.optLong("tokens_left"),
        limit = free.optLong("limit").takeIf { it > 0L },
        resetAtMillis = parseQuotaResetMillis(free.optString("reset")),
        source = ProviderQuotaSource.Api,
        fetchedAtMillis = nowMillis,
    )
}

fun parseQuotaResetMillis(raw: String): Long {
    val text = raw.trim()
    if (text.isBlank()) return 0L
    text.toLongOrNull()?.let { value ->
        // Epoch seconds vs millis.
        return if (value < 10_000_000_000L) value * 1_000L else value
    }
    return runCatching { Instant.parse(text).toEpochMilli() }.getOrDefault(0L)
}

/** Start of the current UTC day; daily allowances reset at 00:00 UTC. */
fun utcDayStartMillis(nowMillis: Long): Long =
    Instant.ofEpochMilli(nowMillis)
        .atZone(ZoneOffset.UTC)
        .toLocalDate()
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()

/**
 * Labelled estimate for providers with a known daily allowance but no
 * quota API: allowance minus locally tracked consumption today (UTC).
 * Inferway free lanes: qwen4-35b-a3b-uncensored 2M/day +
 * qwen3.8-27b-uncensored 600K/day per account. Kitani: 200 requests/day.
 */
fun estimatedKeyQuota(
    config: LlmProviderConfig,
    usage: ProviderKeyUsageTotals?,
    nowMillis: Long,
): ProviderKeyQuota? {
    val host = hostOf(config.baseUrl)
    val dayStart = utcDayStartMillis(nowMillis)
    val today = usage?.takeIf { it.dayStartMillis == dayStart }
    return when {
        host.endsWith("inferway.ai") -> {
            val allowance = 2_600_000L
            val used = today?.tokensToday ?: 0L
            ProviderKeyQuota(
                remaining = (allowance - used).coerceAtLeast(0L),
                limit = allowance,
                used = used,
                resetAtMillis = dayStart + 24L * 60L * 60L * 1_000L,
                source = ProviderQuotaSource.Estimated,
                fetchedAtMillis = nowMillis,
            )
        }
        host.endsWith("kitani.ai") -> {
            val allowance = 200L
            val used = today?.requestsToday ?: 0L
            ProviderKeyQuota(
                remaining = (allowance - used).coerceAtLeast(0L),
                limit = allowance,
                used = used,
                unit = ProviderQuotaUnit.Requests,
                resetAtMillis = dayStart + 24L * 60L * 60L * 1_000L,
                source = ProviderQuotaSource.Estimated,
                fetchedAtMillis = nowMillis,
            )
        }
        else -> null
    }
}

object ProviderQuotaCache {
    private const val TtlMillis = 5L * 60L * 1_000L

    // Keyed by provider config id + key hash; key values never stored.
    private val cache = ConcurrentHashMap<String, ProviderKeyQuota>()

    private fun cacheKey(configId: String, apiKey: String): String =
        configId + "#" + providerKeyUsageId(apiKey)

    fun cached(config: LlmProviderConfig, apiKey: String): ProviderKeyQuota? =
        cache[cacheKey(config.id, apiKey)]

    /**
     * Real (API-reported) remaining summed across an option's pooled
     * keys, from cache only. Null when the provider does not share
     * numbers or nothing has been fetched yet — never an estimate.
     */
    fun cachedApiRemaining(option: ProviderModelOption): Long? {
        if (quotaApiKind(option.baseUrl) == null) return null
        val entries = option.apiKeys.mapNotNull { key ->
            cache[cacheKey(option.providerConfigId, key)]
                ?.takeIf { it.source == ProviderQuotaSource.Api && it.remaining != null }
        }
        if (entries.isEmpty()) return null
        return entries.sumOf { it.remaining ?: 0L }
    }

    fun isFresh(
        config: LlmProviderConfig,
        apiKey: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val entry = cached(config, apiKey) ?: return false
        return entry.source == ProviderQuotaSource.Api &&
            nowMillis - entry.fetchedAtMillis < TtlMillis
    }

    /** Best known quota for one key: fresh API value, else estimate. */
    fun quotaFor(
        config: LlmProviderConfig,
        apiKey: String,
        usageByKeyId: Map<String, ProviderKeyUsageTotals>,
        nowMillis: Long = System.currentTimeMillis(),
    ): ProviderKeyQuota {
        cached(config, apiKey)?.let { entry ->
            // A stale API value still beats an estimate until reset passes.
            if (entry.resetAtMillis == 0L || entry.resetAtMillis > nowMillis) {
                return entry
            }
        }
        return estimatedKeyQuota(
            config,
            usageByKeyId[providerKeyUsageId(apiKey)],
            nowMillis,
        ) ?: ProviderKeyQuota(source = ProviderQuotaSource.LocalOnly)
    }

    /** Pooled remaining = sum across keys; source is the weakest link. */
    fun pooledQuota(
        config: LlmProviderConfig,
        usageByKeyId: Map<String, ProviderKeyUsageTotals>,
        nowMillis: Long = System.currentTimeMillis(),
    ): PooledProviderQuota {
        val perKey = config.effectiveApiKeys().map { key ->
            quotaFor(config, key, usageByKeyId, nowMillis)
        }
        if (perKey.isEmpty()) return PooledProviderQuota()
        val withRemaining = perKey.filter { it.remaining != null }
        val source = when {
            withRemaining.size == perKey.size &&
                perKey.all { it.source == ProviderQuotaSource.Api } ->
                ProviderQuotaSource.Api
            withRemaining.isNotEmpty() -> ProviderQuotaSource.Estimated
            else -> ProviderQuotaSource.LocalOnly
        }
        return PooledProviderQuota(
            remaining = withRemaining.takeIf { it.isNotEmpty() }
                ?.sumOf { it.remaining ?: 0L },
            limit = perKey.mapNotNull { it.limit }.takeIf { it.isNotEmpty() }?.sum(),
            unit = perKey.first().unit,
            resetAtMillis = perKey.map { it.resetAtMillis }
                .filter { it > 0L }.minOrNull() ?: 0L,
            source = source,
            perKey = perKey,
        )
    }

    /**
     * Selection score from cached quota only (no network, no usage map):
     * fraction remaining of the pooled token, neutral 0.5 when unknown,
     * 0 when every known key is exhausted. Higher = try earlier.
     */
    fun selectionScore(config: LlmProviderConfig): Double {
        val entries = config.effectiveApiKeys()
            .mapNotNull { cached(config, it) }
            .filter { it.remaining != null }
        if (entries.isEmpty()) {
            // Estimator hosts have a known allowance even before a fetch.
            val host = hostOf(config.baseUrl)
            return if (host.endsWith("inferway.ai") || host.endsWith("kitani.ai")) {
                0.6
            } else {
                0.5
            }
        }
        val remaining = entries.sumOf { it.remaining ?: 0L }
        if (remaining <= 0L) return 0.0
        val limit = entries.mapNotNull { it.limit }.sum()
        return if (limit > 0L) {
            (remaining.toDouble() / limit.toDouble()).coerceIn(0.05, 1.0)
        } else {
            1.0
        }
    }

    /**
     * Key with the most remaining quota among [keys] (cached values only;
     * unknown counts as neutral, exhausted last). Null when no key has a
     * known quota, so callers keep their existing order.
     */
    fun bestKey(config: LlmProviderConfig, keys: List<String>): String? {
        val scored = keys.mapNotNull { key ->
            val quota = cached(config, key)?.takeIf { it.remaining != null }
                ?: return@mapNotNull null
            key to (quota.remainingFraction ?: 0.5)
        }
        return scored.maxByOrNull { it.second }?.first
    }

    /**
     * Refresh real quota for every API-quota provider key (TTL-cached
     * unless [force]); estimator hosts get their estimate cached so
     * selection can use it. Failures keep the previous/estimated value.
     */
    suspend fun refresh(
        configs: List<LlmProviderConfig>,
        usageByKeyId: Map<String, ProviderKeyUsageTotals>,
        force: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        coroutineScope {
            configs
                .filter { it.authMethod == ProviderAuthMethod.ApiKey }
                .flatMap { config -> config.effectiveApiKeys().map { config to it } }
                .map { (config, key) ->
                    async(Dispatchers.IO) {
                        val kind = quotaApiKind(config.baseUrl)
                        when {
                            kind != null -> {
                                if (!force && isFresh(config, key, now)) {
                                    return@async
                                }
                                fetchQuota(config, key, kind)?.let { quota ->
                                    cache[cacheKey(config.id, key)] = quota
                                }
                            }
                            else -> estimatedKeyQuota(
                                config,
                                usageByKeyId[providerKeyUsageId(key)],
                                now,
                            )?.let { quota ->
                                cache[cacheKey(config.id, key)] = quota
                            }
                        }
                    }
                }
                .awaitAll()
        }
    }

    private suspend fun fetchQuota(
        config: LlmProviderConfig,
        apiKey: String,
        kind: String,
    ): ProviderKeyQuota? = withContext(Dispatchers.IO) {
        runCatching {
            val base = config.baseUrl.trim().trimEnd('/')
            val connection = URL("$base/usage").openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = 8_000
                connection.readTimeout = 8_000
                connection.setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode !in 200..299) return@runCatching null
                val json = JSONObject(
                    connection.inputStream.bufferedReader().readText(),
                )
                val now = System.currentTimeMillis()
                when (kind) {
                    "malibu" -> parseMalibuQuota(json, now)
                    "quotum" -> parseQuotumQuota(json, now)
                    else -> null
                }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    /** Test/reset hook. */
    fun clear() = cache.clear()

    /** Test hook: seed a cached quota without network. */
    fun seed(config: LlmProviderConfig, apiKey: String, quota: ProviderKeyQuota) {
        cache[cacheKey(config.id, apiKey)] = quota
    }
}

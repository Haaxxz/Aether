package com.zhousl.aether.data

import java.util.concurrent.ConcurrentHashMap

/**
 * Provider-key-allowance health for automatic model selection.
 *
 * Background items (title / naming / summarizing / compacting) each need a
 * different *type* of model, and the right candidate depends on live
 * allowance: pooled keys not in cooldown, provider not dead, model known
 * to be free or previously successful. This registry remembers, per
 * provider-config + model, the last failure class and successes, so a
 * known-402 (paid, no balance) candidate never heads the queue again
 * until its long cooldown expires or a call with it succeeds (balance
 * topped up / key changed). In-memory only, like [ProviderKeyCooldowns];
 * no key values are stored.
 */
enum class ModelAllowanceFailure {
    /** 402 / payment required: paid model, no balance. Long skip. */
    PaymentRequired,
    /** 401/403: key rejected. Provider lane likely dead. */
    Auth,
    /** 429 / quota: allowance exhausted for now. */
    RateLimit,
    /** Timeout / 5xx / empty stream: transient. */
    Transient,
}

object ModelAllowanceHealth {
    private data class Entry(
        val failure: ModelAllowanceFailure? = null,
        val skipUntilMillis: Long = 0L,
        val lastSuccessMillis: Long = 0L,
        val succeededPurposes: Set<AutomaticModelPurpose> = emptySet(),
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val stickyWinnerByPurpose =
        ConcurrentHashMap<AutomaticModelPurpose, String>()

    private fun entryKey(providerConfigId: String, modelId: String): String =
        providerConfigId + "\u0000" + modelId.trim().lowercase()

    fun recordSuccess(
        option: ProviderModelOption,
        purpose: AutomaticModelPurpose,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val key = entryKey(option.providerConfigId, option.modelId)
        entries.compute(key) { _, old ->
            Entry(
                failure = null,
                skipUntilMillis = 0L,
                lastSuccessMillis = nowMillis,
                succeededPurposes = (old?.succeededPurposes.orEmpty()) + purpose,
            )
        }
        if (purpose != AutomaticModelPurpose.Chat) {
            stickyWinnerByPurpose[purpose] = option.key
        }
    }

    fun recordFailure(
        option: ProviderModelOption,
        errorText: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): ModelAllowanceFailure {
        val failure = classifyModelAllowanceFailure(errorText)
        val skipMillis = when (failure) {
            // Paid-without-balance does not fix itself minute to minute:
            // skip for a day, or until a success proves balance/key change.
            ModelAllowanceFailure.PaymentRequired -> 24L * 60L * 60L * 1_000L
            ModelAllowanceFailure.Auth -> 60L * 60L * 1_000L
            ModelAllowanceFailure.RateLimit -> 5L * 60L * 1_000L
            ModelAllowanceFailure.Transient -> 2L * 60L * 1_000L
        }
        val key = entryKey(option.providerConfigId, option.modelId)
        entries.compute(key) { _, old ->
            Entry(
                failure = failure,
                skipUntilMillis = nowMillis + skipMillis,
                lastSuccessMillis = old?.lastSuccessMillis ?: 0L,
                succeededPurposes = old?.succeededPurposes.orEmpty(),
            )
        }
        // A failed sticky winner is re-selected next time.
        stickyWinnerByPurpose.entries.removeIf { it.value == option.key }
        return failure
    }

    /** True while this provider+model is in its failure skip window. */
    fun isSkipped(
        option: ProviderModelOption,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val entry = entries[entryKey(option.providerConfigId, option.modelId)]
            ?: return false
        return entry.skipUntilMillis > nowMillis
    }

    fun failureOf(option: ProviderModelOption): ModelAllowanceFailure? =
        entries[entryKey(option.providerConfigId, option.modelId)]?.failure

    fun hasSucceeded(
        option: ProviderModelOption,
        purpose: AutomaticModelPurpose? = null,
    ): Boolean {
        val entry = entries[entryKey(option.providerConfigId, option.modelId)]
            ?: return false
        return if (purpose == null) {
            entry.lastSuccessMillis > 0L
        } else {
            purpose in entry.succeededPurposes
        }
    }

    /** Last model that succeeded for [purpose]; tried first until it fails. */
    fun stickyWinnerKey(purpose: AutomaticModelPurpose): String =
        stickyWinnerByPurpose[purpose].orEmpty()

    /** Test/reset hook. */
    fun clear() {
        entries.clear()
        stickyWinnerByPurpose.clear()
    }
}

fun classifyModelAllowanceFailure(errorText: String): ModelAllowanceFailure {
    val code = Regex("""\b(401|402|403|429|5\d\d)\b""").find(errorText)?.value
    return when {
        code == "402" ||
            errorText.contains("payment_required", ignoreCase = true) ||
            errorText.contains("payment required", ignoreCase = true) ||
            errorText.contains("insufficient_quota", ignoreCase = true) ||
            errorText.contains("insufficient balance", ignoreCase = true) ||
            errorText.contains("add credit", ignoreCase = true) ->
            ModelAllowanceFailure.PaymentRequired
        code == "401" || code == "403" ||
            errorText.contains("invalid_api_key", ignoreCase = true) ||
            errorText.contains("invalid or expired session", ignoreCase = true) ->
            ModelAllowanceFailure.Auth
        code == "429" ||
            errorText.contains("rate limit", ignoreCase = true) ||
            errorText.contains("rate_limit", ignoreCase = true) ||
            errorText.contains("quota", ignoreCase = true) ->
            ModelAllowanceFailure.RateLimit
        else -> ModelAllowanceFailure.Transient
    }
}

/**
 * Models known to run on a free allowance on their provider (verified
 * lanes), as opposed to paid catalogue entries sharing the same provider.
 * A previous success outranks this heuristic; a recorded 402 overrides it.
 */
fun isKnownFreeAllowanceModel(option: ProviderModelOption): Boolean {
    val model = option.modelId.lowercase()
    val baseUrl = option.baseUrl.lowercase()
    return when {
        model.contains("free") -> true
        // Inferway: only the Qwen uncensored pair is free; Kimi/GLM/
        // DeepSeek uncensored there are paid (402 without balance).
        "inferway" in baseUrl ->
            model.contains("qwen") && model.contains("uncensored")
        // Free-lane aggregators: their listed models are the free tier.
        "malibu" in baseUrl || "kitani" in baseUrl ||
            "quotum" in baseUrl || "freeapikeyllm" in baseUrl -> true
        // Local/self-hosted endpoint: no allowance to exhaust.
        baseUrl.contains("100.67.") || baseUrl.contains("localhost") ||
            baseUrl.contains("127.0.0.1") -> true
        else -> false
    }
}

/**
 * Requirement profile per background item, as a rank (lower = better fit):
 * Title/Naming want small/fast/cheap; Summarizing mid-size with decent
 * context; Compacting large context + reliable instruction following.
 */
fun auxiliaryRequirementRank(
    modelId: String,
    purpose: AutomaticModelPurpose,
): Int {
    val model = modelId.lowercase()
    val small = listOf("mini", "haiku", "lite", "nano", "small", "flash-lite")
        .any { it in model }
    val fast = small || "flash" in model || "35b-a3b" in model ||
        "27b" in model || "20b" in model
    val largeContext = listOf(
        "qwen4-35b", "deepseek-v4", "deepseek-v4.1", "glm-5.3", "glm-5.4",
        "kimi-k3", "gemini-3.5-flash", "gpt-5.6-luna", "claude",
    ).any { it in model }
    val heavy = listOf("opus", "pro-uncensored", "fable").any { it in model }
    return when (purpose) {
        AutomaticModelPurpose.Title, AutomaticModelPurpose.Naming -> when {
            small -> 0
            fast -> 1
            heavy -> 4
            else -> 2
        }
        AutomaticModelPurpose.Summarizing -> when {
            fast && !small -> 0
            largeContext -> 1
            small -> 2
            else -> 3
        }
        AutomaticModelPurpose.Compacting -> when {
            largeContext && !small -> 0
            fast -> 1
            small -> 3
            else -> 2
        }
        AutomaticModelPurpose.Chat -> 0
    }
}

/**
 * Ordered candidates for a background item, by requirement type +
 * provider-key-allowance check:
 * 1. manual override (tried first, unless known-402 in its skip window);
 * 2. sticky winner — last model that succeeded for this item;
 * 3. healthy candidates ranked by requirement fit, then Model
 *    Providers list order (top to bottom, same as chat scan), then
 *    known-free / previously-succeeded, then pooled keys available;
 * 4. skipped candidates last (only reached if everything else failed).
 * Providers whose whole key pool is cooling down are excluded from the
 * healthy tier. An imported default pointing at a missing/filtered model
 * simply does not resolve and auto-repairs to the head of this list.
 */
fun auxiliaryModelCandidates(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
    purpose: AutomaticModelPurpose,
    manualModelKey: String,
    nowMillis: Long = System.currentTimeMillis(),
): List<ProviderModelOption> {
    val options = providerConfigs.availableModelOptions()
    if (options.isEmpty()) return emptyList()
    val configsById = providerConfigs.associateBy { it.id }

    fun poolExhausted(option: ProviderModelOption): Boolean {
        val config = configsById[option.providerConfigId] ?: return false
        return ProviderKeyCooldowns.allKeysCoolingDown(config, nowMillis)
    }

    fun availableKeys(option: ProviderModelOption): Int {
        val config = configsById[option.providerConfigId] ?: return 0
        if (config.authMethod != ProviderAuthMethod.ApiKey) return 1
        return ProviderKeyCooldowns.poolHealth(config, nowMillis).availableKeys
    }

    val manual = options.findModelOption(manualModelKey)
        ?.takeIf { manualModelKey != DisabledAuxiliaryModelKey }
    val sticky = options.findModelOption(ModelAllowanceHealth.stickyWinnerKey(purpose))

    val healthy = options.filter {
        !ModelAllowanceHealth.isSkipped(it, nowMillis) && !poolExhausted(it)
    }
    val providerOrder = providerConfigs.providerOrderIndex()
    val ranked = healthy.sortedWith(
        compareBy<ProviderModelOption> { auxiliaryRequirementRank(it.modelId, purpose) }
            // Provider list order is the user's priority: higher provider
            // wins among equally-fitting candidates.
            .thenBy { providerOrder[it.providerConfigId] ?: Int.MAX_VALUE }
            .thenBy { if (ModelAllowanceHealth.hasSucceeded(it, purpose)) 0 else 1 }
            .thenBy { if (isKnownFreeAllowanceModel(it)) 0 else 1 }
            .thenBy { if (ModelAllowanceHealth.hasSucceeded(it)) 0 else 1 }
            .thenByDescending { option ->
                configsById[option.providerConfigId]
                    ?.let { ProviderQuotaCache.selectionScore(it) } ?: 0.5
            }
            .thenByDescending { availableKeys(it) }
            .thenBy { automaticModelPriority(it.modelId, purpose) ?: Int.MAX_VALUE }
            .thenBy { it.providerId }
            .thenBy { it.modelId },
    )
    val skipped = options.filter { it !in healthy }

    val ordered = mutableListOf<ProviderModelOption>()
    // Manual override first — except a known-402, which must not head
    // every queue; it stays available at the tail.
    if (manual != null && !(
            ModelAllowanceHealth.failureOf(manual) ==
                ModelAllowanceFailure.PaymentRequired &&
                ModelAllowanceHealth.isSkipped(manual, nowMillis)
            )
    ) {
        ordered += manual
    }
    if (sticky != null && sticky in healthy) ordered += sticky
    ordered += ranked
    ordered += skipped
    return ordered.distinctBy { it.key }
}

/** Human reason for the auto pick, for the Default Models screen. */
fun auxiliaryAutoReason(
    option: ProviderModelOption,
    purpose: AutomaticModelPurpose,
    providerConfigs: List<LlmProviderConfig>,
): String {
    val config = providerConfigs.firstOrNull { it.id == option.providerConfigId }
    val keys = config?.let { ProviderKeyCooldowns.poolHealth(it) }
    val why = when {
        ModelAllowanceHealth.hasSucceeded(option, purpose) -> "succeeded before"
        isKnownFreeAllowanceModel(option) -> "free allowance"
        ModelAllowanceHealth.hasSucceeded(option) -> "healthy"
        else -> "best fit"
    }
    val keyNote = if (keys != null && keys.totalKeys > 1) {
        " · ${keys.availableKeys}/${keys.totalKeys} keys available"
    } else {
        ""
    }
    return "$why$keyNote"
}

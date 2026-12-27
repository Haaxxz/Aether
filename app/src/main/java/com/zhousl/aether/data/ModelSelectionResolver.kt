package com.zhousl.aether.data

fun normalizeSelectableModelKey(
    modelKey: String,
    options: List<ProviderModelOption>,
): String = if (options.any { it.key == modelKey }) modelKey else ""

fun resolveStoredOrAutomaticModelKey(
    modelKey: String,
    options: List<ProviderModelOption>,
    purpose: AutomaticModelPurpose,
    fallbackPurpose: AutomaticModelPurpose? = null,
    preferredAutomaticModelKey: String = "",
): String = normalizeSelectableModelKey(modelKey, options)
    .ifBlank {
        normalizeSelectableModelKey(preferredAutomaticModelKey, options).ifBlank {
            options.resolveAutomaticModelKey(purpose)
        }.ifBlank {
            fallbackPurpose?.let(options::resolveAutomaticModelKey).orEmpty()
        }
    }

fun resolveDefaultChatModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String {
    val options = providerConfigs.availableModelOptions()
    return resolveStoredOrAutomaticModelKey(
        modelKey = settings.defaultChatModelKey,
        options = options,
        purpose = AutomaticModelPurpose.Chat,
    )
}

fun resolveDefaultTitleModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String {
    if (settings.defaultTitleModelKey == DisabledAuxiliaryModelKey) return DisabledAuxiliaryModelKey
    return auxiliaryModelCandidates(
        settings, providerConfigs, AutomaticModelPurpose.Title,
        settings.defaultTitleModelKey,
    ).firstOrNull()?.key.orEmpty()
}

fun resolveDefaultNamingModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String {
    if (settings.defaultNamingModelKey == DisabledAuxiliaryModelKey) return DisabledAuxiliaryModelKey
    return auxiliaryModelCandidates(
        settings, providerConfigs, AutomaticModelPurpose.Naming,
        settings.defaultNamingModelKey,
    ).firstOrNull()?.key.orEmpty()
}

/** Resolves the model used to name a new conversation, honoring a configured naming model first. */
fun resolveDefaultSessionTitleModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String = if (settings.defaultNamingModelKey.isNotBlank()) {
    resolveDefaultNamingModelKey(settings, providerConfigs)
} else {
    resolveDefaultTitleModelKey(settings, providerConfigs)
}

fun resolveDefaultCompactingModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String {
    return auxiliaryModelCandidates(
        settings, providerConfigs, AutomaticModelPurpose.Compacting,
        settings.defaultCompactingModelKey,
    ).firstOrNull()?.key.orEmpty()
}

fun resolveDefaultSummarizingModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String {
    if (settings.defaultSummarizingModelKey == DisabledAuxiliaryModelKey) {
        return DisabledAuxiliaryModelKey
    }
    return auxiliaryModelCandidates(
        settings, providerConfigs, AutomaticModelPurpose.Summarizing,
        settings.defaultSummarizingModelKey,
    ).firstOrNull()?.key.orEmpty()
}

fun resolveDefaultCompactingModelSettings(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): AppSettings = resolveModelSettings(
    baseSettings = settings,
    providerConfigs = providerConfigs,
    preferredModelKey = resolveDefaultCompactingModelKey(settings, providerConfigs),
    fallbackModelKey = resolveDefaultChatModelKey(settings, providerConfigs),
)

fun AppSettings.withExplicitDefaultChatModel(
    providerConfig: LlmProviderConfig,
): AppSettings {
    val selectedModelId = providerConfig.modelId.trim()
    if (selectedModelId.isBlank()) return this
    val selectableConfig = providerConfig.copy(
        isEnabled = true,
        cachedModels = providerConfig.cachedModels + selectedModelId,
        enabledModelIds = providerConfig.enabledModelIds + selectedModelId,
    )
    val selectedOption = listOf(selectableConfig)
        .availableModelOptions()
        .firstOrNull { it.modelId == selectedModelId }
        ?: return this
    return withModelOption(selectedOption).copy(defaultChatModelKey = selectedOption.key)
}

fun resolveModelSettings(
    baseSettings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
    preferredModelKey: String,
    fallbackModelKey: String,
): AppSettings {
    val options = providerConfigs.availableModelOptions()
    val selectedOption = options.findModelOption(preferredModelKey)
        ?: options.firstOrNull { it.modelId == preferredModelKey }
        ?: options.firstOrNull { it.fullLabel == preferredModelKey }
        ?: options.findModelOption(fallbackModelKey)
        ?: options.firstOrNull()
    return selectedOption?.let(baseSettings::withModelOption) ?: baseSettings
}

/**
 * Auto-fallback candidates after a model error: ALL enabled providers'
 * enabled models, minus models already tried this turn and providers that
 * already errored this turn (a dead provider's models share its key/lane,
 * so they are skipped entirely). Order is not strict, but candidates are
 * interleaved round-robin across providers — one model per provider per
 * round, other providers before the current one — so a single dead lane
 * never burns consecutive attempts and a working lane is reached early.
 * The caller keeps consuming this list until a call succeeds or it is
 * exhausted; there is no small attempt cap. Providers whose entire API-key
 * pool is in cooldown are excluded the same way as failed providers.
 */
fun autoFallbackCandidates(
    providerConfigs: List<LlmProviderConfig>,
    currentSettings: AppSettings,
    triedModelKeys: Set<String>,
    failedProviderConfigIds: Set<String>,
): List<ProviderModelOption> {
    val configsById = providerConfigs.associateBy { it.id }
    val options = providerConfigs.availableModelOptions()
        .filter { it.key !in triedModelKeys }
        .filter { it.providerConfigId !in failedProviderConfigIds }
        // Multi-key providers whose whole key pool is in cooldown (auth /
        // rate-limit) are dead lanes for now; a provider with any key left
        // stays a candidate and rotation picks the available key.
        .filter { option ->
            val config = configsById[option.providerConfigId]
            config == null || !ProviderKeyCooldowns.allKeysCoolingDown(config)
        }
        // Known-402 (paid, no balance) never heads the scan queue again
        // during its skip window; it stays reachable at the tail only
        // when nothing else exists.
        .let { candidates ->
            val healthy = candidates.filterNot {
                ModelAllowanceHealth.isSkipped(it) &&
                    ModelAllowanceHealth.failureOf(it) ==
                    ModelAllowanceFailure.PaymentRequired
            }
            healthy.ifEmpty { candidates }
        }
    val byProvider = options.groupBy { it.providerConfigId }
    // Prefer providers with remaining quota (real API value where known,
    // labelled estimate elsewhere); exhausted pools go last but stay
    // reachable. Current provider still yields to others first.
    val providerOrder = byProvider.keys.sortedWith(
        compareBy<String> { if (it == currentSettings.providerConfigId) 1 else 0 }
            .thenByDescending { configId ->
                configsById[configId]?.let { ProviderQuotaCache.selectionScore(it) }
                    ?: 0.5
            },
    )
    val queues = providerOrder.map { ArrayDeque(byProvider.getValue(it)) }
    val interleaved = mutableListOf<ProviderModelOption>()
    while (queues.any { it.isNotEmpty() }) {
        for (queue in queues) {
            if (queue.isNotEmpty()) interleaved += queue.removeFirst()
        }
    }
    return interleaved
}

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

/**
 * Default Chat Model is Automatic (scan): there is no fixed default
 * heading the queue. A new chat scans fresh in Model Providers list
 * order (top to bottom); this resolves to that scan's head candidate
 * for callers that need a concrete model (header, fallbacks). Any
 * stored [AppSettings.defaultChatModelKey] from older versions/imports
 * is ignored. A manual pick inside a chat is separate: it is the
 * session's selectedModelKey, tried first and sticky.
 */
fun resolveDefaultChatModelKey(
    settings: AppSettings,
    providerConfigs: List<LlmProviderConfig>,
): String = autoFallbackCandidates(
    providerConfigs = providerConfigs,
    currentSettings = settings.copy(providerConfigId = ""),
    triedModelKeys = emptySet(),
    failedProviderConfigIds = emptySet(),
).firstOrNull()?.key.orEmpty()

/** Provider list position (Settings → Model Providers, top = 0). */
fun List<LlmProviderConfig>.providerOrderIndex(): Map<String, Int> =
    mapIndexed { index, config -> config.id to index }.toMap()

/**
 * Scan order: providers in Model Providers list order, top to bottom —
 * every candidate from a higher provider before any from a lower one.
 * Within a provider, the existing model ranking from
 * [availableModelOptions] is kept (stable sort).
 */
fun List<LlmProviderConfig>.scanOrderedModelOptions(): List<ProviderModelOption> {
    val order = providerOrderIndex()
    return availableModelOptions()
        .sortedBy { order[it.providerConfigId] ?: Int.MAX_VALUE }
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
    // Onboarding pick becomes the current model only; Default Chat
    // stays Automatic (scan), never a fixed default.
    return withModelOption(selectedOption).copy(defaultChatModelKey = "")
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
 * Auto-fallback / scan candidates: ALL enabled providers' enabled
 * models, minus models already tried this turn and providers that
 * already errored this turn (a dead provider's models share its key/lane,
 * so they are skipped entirely). Order is the Model Providers list
 * order, top to bottom: every candidate from a higher provider is
 * tried before any from a lower one; within a provider, the existing
 * model ranking applies. The user reorders that list with the move
 * controls on each provider row. Known-402 candidates keep their
 * provider position only in the tail, after healthy candidates.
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
    val options = providerConfigs.scanOrderedModelOptions()
        .filter { it.key !in triedModelKeys }
        .filter { it.providerConfigId !in failedProviderConfigIds }
        // Multi-key providers whose whole key pool is in cooldown (auth /
        // rate-limit) are dead lanes for now; a provider with any key left
        // stays a candidate and rotation picks the available key.
        .filter { option ->
            val config = configsById[option.providerConfigId]
            config == null || !ProviderKeyCooldowns.allKeysCoolingDown(config)
        }
    // Strict Model Providers list order (scanOrderedModelOptions already
    // sorted; filters preserve it). Known-402 (paid, no balance) never
    // heads the scan queue during its skip window: those candidates move
    // to the tail, still in provider order, reachable only after every
    // healthy candidate.
    val (known402, healthy) = options.partition {
        ModelAllowanceHealth.isSkipped(it) &&
            ModelAllowanceHealth.failureOf(it) ==
            ModelAllowanceFailure.PaymentRequired
    }
    return healthy + known402
}

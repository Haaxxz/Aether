package com.zhousl.aether.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelSelectionResolverTest {
    @Test
    fun automaticChatModelUsesConfiguredPriorityOrder() {
        val models = listOf(
            "muse-spark-1.1",
            "glm-5.2",
            "deepseek-v4-flash",
            "deepseek-v4-pro",
            "kimi-k3",
            "gemini-3.1-pro",
            "grok-4.5",
            "gemini-3.5-flash",
            "claude-sonnet-5",
            "claude-opus-4.8",
            "gpt-5.6-terra",
            "gpt-5.6-sol",
            "claude-fable-5",
        )
        val configs = models.mapIndexed { index, modelId ->
            providerConfig(
                id = "provider-$index",
                providerId = "provider-$index",
                baseUrl = "https://provider-$index.example/v1",
                modelId = modelId,
            )
        }
        val options = configs.availableModelOptions()

        assertEquals(
            "claude-fable-5",
            options.findModelOption(
                options.resolveAutomaticModelKey(AutomaticModelPurpose.Chat)
            )?.modelId,
        )
        assertEquals(models.reversed(), options.sortedForAutomaticModelPurpose(
            AutomaticModelPurpose.Chat
        ).map { it.modelId })
    }

    @Test
    fun automaticTitleAndNamingModelsUseEfficientPriorityAndWildcardFallback() {
        val models = listOf(
            "vendor-fast-mini",
            "claude-4.5-haiku",
            "gpt-5.4-mini",
            "gpt-5.6-luna",
            "gemini-3.1-flash-lite",
        )
        val options = models.mapIndexed { index, modelId ->
            providerConfig(
                id = "provider-$index",
                providerId = "provider-$index",
                baseUrl = "https://provider-$index.example/v1",
                modelId = modelId,
            )
        }.availableModelOptions()

        val expectedOrder = models.reversed()
        assertEquals(
            expectedOrder,
            options.sortedForAutomaticModelPurpose(AutomaticModelPurpose.Title).map { it.modelId },
        )
        assertEquals(
            expectedOrder,
            options.sortedForAutomaticModelPurpose(AutomaticModelPurpose.Naming).map { it.modelId },
        )
    }

    @Test
    fun sessionTitleUsesExplicitNamingModelWhenTitleModelIsAutomatic() {
        val namingConfig = providerConfig(
            id = "naming-provider",
            providerId = "naming",
            baseUrl = "https://naming.example/v1",
            modelId = "naming-model",
        )

        val resolved = resolveDefaultSessionTitleModelKey(
            settings = AppSettings(
                defaultNamingModelKey = buildModelOptionKey(namingConfig.id, namingConfig.modelId),
            ),
            providerConfigs = listOf(namingConfig),
        )

        assertEquals(buildModelOptionKey(namingConfig.id, namingConfig.modelId), resolved)
    }

    @Test
    fun explicitNamingModelOverridesTitleModelForSessionTitles() {
        val titleConfig = providerConfig(
            id = "title-provider",
            providerId = "title",
            baseUrl = "https://title.example/v1",
            modelId = "title-model",
        )
        val namingConfig = providerConfig(
            id = "naming-provider",
            providerId = "naming",
            baseUrl = "https://naming.example/v1",
            modelId = "naming-model",
        )

        val resolved = resolveDefaultSessionTitleModelKey(
            settings = AppSettings(
                defaultTitleModelKey = buildModelOptionKey(titleConfig.id, titleConfig.modelId),
                defaultNamingModelKey = buildModelOptionKey(namingConfig.id, namingConfig.modelId),
            ),
            providerConfigs = listOf(titleConfig, namingConfig),
        )

        assertEquals(buildModelOptionKey(namingConfig.id, namingConfig.modelId), resolved)
    }

    @Test
    fun disabledNamingModelDisablesAutomaticSessionTitles() {
        val titleConfig = providerConfig(
            id = "title-provider",
            providerId = "title",
            baseUrl = "https://title.example/v1",
            modelId = "title-model",
        )

        val resolved = resolveDefaultSessionTitleModelKey(
            settings = AppSettings(
                defaultTitleModelKey = buildModelOptionKey(titleConfig.id, titleConfig.modelId),
                defaultNamingModelKey = DisabledAuxiliaryModelKey,
            ),
            providerConfigs = listOf(titleConfig),
        )

        assertEquals(DisabledAuxiliaryModelKey, resolved)
    }

    @Test
    fun sessionTitlesFallBackToTheTitleModelWhenNamingIsAutomatic() {
        val titleConfig = providerConfig(
            id = "title-provider",
            providerId = "title",
            baseUrl = "https://title.example/v1",
            modelId = "title-model",
        )

        val resolved = resolveDefaultSessionTitleModelKey(
            settings = AppSettings(
                defaultTitleModelKey = buildModelOptionKey(titleConfig.id, titleConfig.modelId),
            ),
            providerConfigs = listOf(titleConfig),
        )

        assertEquals(buildModelOptionKey(titleConfig.id, titleConfig.modelId), resolved)
    }

    @Test
    fun disabledAuxiliaryModelsDoNotFallBackToAutomaticSelection() {
        val configs = listOf(
            providerConfig(
                id = "provider-1",
                providerId = "provider-1",
                baseUrl = "https://provider-1.example/v1",
                modelId = "gpt-5.6-sol",
            ),
        )
        val settings = AppSettings(
            defaultTitleModelKey = DisabledAuxiliaryModelKey,
            defaultNamingModelKey = DisabledAuxiliaryModelKey,
        )

        assertEquals(DisabledAuxiliaryModelKey, resolveDefaultTitleModelKey(settings, configs))
        assertEquals(DisabledAuxiliaryModelKey, resolveDefaultNamingModelKey(settings, configs))
    }

    @Test
    fun explicitOnboardingModelOverridesAutomaticChatPreference() {
        val config = providerConfig(
            id = "tour-provider",
            providerId = "tour",
            baseUrl = "https://tour.example/v1",
            modelId = "user-selected-model",
        ).copy(
            cachedModels = listOf("gpt-5.5", "user-selected-model"),
            enabledModelIds = listOf("gpt-5.5", "user-selected-model"),
        )

        val updated = AppSettings().withExplicitDefaultChatModel(config)

        assertEquals("user-selected-model", updated.modelId)
        // Default Chat stays Automatic (scan), never a fixed default.
        assertEquals("", updated.defaultChatModelKey)
    }

    @Test
    fun resolveModelSettingsUsesSessionPreferredModelBeforeDefault() {
        val defaultConfig = providerConfig(
            id = "default-provider",
            providerId = "default",
            baseUrl = "https://default.example/v1",
            modelId = "gpt-5.4",
        )
        val sessionConfig = providerConfig(
            id = "session-provider",
            providerId = "session",
            baseUrl = "https://session.example/v1",
            modelId = "claude-sonnet-4-5",
        )
        val providerConfigs = listOf(defaultConfig, sessionConfig)
        val settings = AppSettings(
            baseUrl = "https://legacy.example/v1",
            modelId = "legacy",
            defaultChatModelKey = buildModelOptionKey(defaultConfig.id, defaultConfig.modelId),
        )

        val resolved = resolveModelSettings(
            baseSettings = settings,
            providerConfigs = providerConfigs,
            preferredModelKey = buildModelOptionKey(sessionConfig.id, sessionConfig.modelId),
            fallbackModelKey = resolveDefaultChatModelKey(settings, providerConfigs),
        )

        assertEquals("https://session.example/v1", resolved.baseUrl)
        assertEquals("claude-sonnet-4-5", resolved.modelId)
    }

    @Test
    fun resolveModelSettingsFallsBackToDefaultWhenPreferredMissing() {
        val defaultConfig = providerConfig(
            id = "default-provider",
            providerId = "default",
            baseUrl = "https://default.example/v1",
            modelId = "gpt-5.4",
        )
        val settings = AppSettings(
            baseUrl = "https://legacy.example/v1",
            modelId = "legacy",
            defaultChatModelKey = buildModelOptionKey(defaultConfig.id, defaultConfig.modelId),
        )

        val resolved = resolveModelSettings(
            baseSettings = settings,
            providerConfigs = listOf(defaultConfig),
            preferredModelKey = "missing-provider::missing-model",
            fallbackModelKey = resolveDefaultChatModelKey(settings, listOf(defaultConfig)),
        )

        assertEquals("https://default.example/v1", resolved.baseUrl)
        assertEquals("gpt-5.4", resolved.modelId)
    }

    @Test
    fun resolveDefaultCompactingModelPrefersSummaryOptimizedAutomaticModel() {
        val chatConfig = providerConfig(
            id = "chat-provider",
            providerId = "chat",
            baseUrl = "https://chat.example/v1",
            modelId = "gpt-5.4",
        )
        val compactConfig = providerConfig(
            id = "compact-provider",
            providerId = "compact",
            baseUrl = "https://compact.example/v1",
            modelId = "gemini-3.5-flash",
        )

        val resolved = resolveDefaultCompactingModelKey(
            settings = AppSettings(),
            providerConfigs = listOf(chatConfig, compactConfig),
        )

        assertEquals(buildModelOptionKey(compactConfig.id, compactConfig.modelId), resolved)
    }

    @Test
    fun resolveDefaultCompactingModelUsesConfiguredPriorityAcrossProviders() {
        val compactingConfig = providerConfig(
            id = "compacting-provider",
            providerId = "compacting",
            baseUrl = "https://compacting.example/v1",
            modelId = "gemini-3.5-flash",
        )
        val openAiResponsesConfig = providerConfig(
            id = "openai-responses-provider",
            providerId = "openai",
            baseUrl = "https://api.openai.com/v1",
            modelId = "gpt-5.6-luna",
            piProviderId = "openai",
        )

        val resolved = resolveDefaultCompactingModelKey(
            settings = AppSettings(),
            providerConfigs = listOf(compactingConfig, openAiResponsesConfig),
        )

        assertEquals(buildModelOptionKey(compactingConfig.id, compactingConfig.modelId), resolved)
    }

    @Test
    fun compactingSettingsResolveToTheSelectedProviderAndModel() {
        val chatConfig = providerConfig(
            id = "chat-provider",
            providerId = "chat",
            baseUrl = "https://chat.example/v1",
            modelId = "chat-model",
        )
        val compactingConfig = providerConfig(
            id = "compacting-provider",
            providerId = "compacting",
            baseUrl = "https://compacting.example/v1",
            modelId = "compact-model",
        )

        val resolved = resolveDefaultCompactingModelSettings(
            settings = AppSettings(
                defaultChatModelKey = buildModelOptionKey(chatConfig.id, chatConfig.modelId),
                defaultCompactingModelKey = buildModelOptionKey(compactingConfig.id, compactingConfig.modelId),
            ),
            providerConfigs = listOf(chatConfig, compactingConfig),
        )

        assertEquals("https://compacting.example/v1", resolved.baseUrl)
        assertEquals("compact-model", resolved.modelId)
    }

    @Test
    fun auxiliaryAutoSelectSkipsKnown402AndPrefersFreeAllowance() {
        ModelAllowanceHealth.clear()
        val inferway = providerConfig(
            id = "inferway",
            providerId = "inferway_ai",
            baseUrl = "https://api.inferway.ai/v1",
            modelId = "moonshotai/kimi-k3.1-pro-uncensored",
        ).copy(
            cachedModels = listOf(
                "moonshotai/kimi-k3.1-pro-uncensored",
                "qwen/qwen4-35b-a3b-uncensored",
            ),
            enabledModelIds = listOf(
                "moonshotai/kimi-k3.1-pro-uncensored",
                "qwen/qwen4-35b-a3b-uncensored",
            ),
        )
        val options = listOf(inferway).availableModelOptions()
        val kimi = options.first { "kimi" in it.modelId }
        ModelAllowanceHealth.recordFailure(kimi, "402 payment_required")

        val candidates = auxiliaryModelCandidates(
            AppSettings(), listOf(inferway), AutomaticModelPurpose.Title,
            buildModelOptionKey(inferway.id, kimi.modelId),
        )
        // Manual 402 does not head the queue; free Qwen does.
        assertEquals("qwen/qwen4-35b-a3b-uncensored", candidates.first().modelId)
        ModelAllowanceHealth.clear()
    }

    @Test
    fun auxiliaryAutoSelectRepairsMissingDefaultAndSticksToWinner() {
        ModelAllowanceHealth.clear()
        val kitani = providerConfig(
            id = "kitani",
            providerId = "kitani_1",
            baseUrl = "https://api.kitani.ai/v1",
            modelId = "qwen/qwen4-35b-a3b-abliterated",
        )
        // Imported default points at a filtered-out model.
        val resolved = resolveDefaultCompactingModelKey(
            AppSettings(
                defaultCompactingModelKey =
                    buildModelOptionKey(kitani.id, "openai/gpt-oss-20b"),
            ),
            listOf(kitani),
        )
        assertEquals(
            buildModelOptionKey(kitani.id, kitani.modelId), resolved,
        )
        val option = listOf(kitani).availableModelOptions().first()
        ModelAllowanceHealth.recordSuccess(
            option, AutomaticModelPurpose.Compacting,
        )
        assertEquals(
            option.key,
            ModelAllowanceHealth.stickyWinnerKey(AutomaticModelPurpose.Compacting),
        )
        ModelAllowanceHealth.clear()
    }

    @Test
    fun scanOrderIsProviderListOrderTopToBottom() {
        ModelAllowanceHealth.clear()
        val lower = providerConfig(
            id = "lower", providerId = "lower",
            baseUrl = "https://lower.example/v1", modelId = "claude-fable-5",
        ).copy(
            cachedModels = listOf("claude-fable-5", "gpt-5.6-sol"),
            enabledModelIds = listOf("claude-fable-5", "gpt-5.6-sol"),
        )
        val upper = providerConfig(
            id = "upper", providerId = "upper",
            baseUrl = "https://upper.example/v1", modelId = "small-model",
        ).copy(
            cachedModels = listOf("small-model", "other-model"),
            enabledModelIds = listOf("small-model", "other-model"),
        )
        // Upper provider first: all its models before lower provider's,
        // even though lower holds higher-priority model names.
        val candidates = autoFallbackCandidates(
            providerConfigs = listOf(upper, lower),
            currentSettings = AppSettings(),
            triedModelKeys = emptySet(),
            failedProviderConfigIds = emptySet(),
        )
        assertEquals(
            listOf("upper", "upper", "lower", "lower"),
            candidates.map { it.providerConfigId },
        )
        // Reordering the list reorders the scan.
        val moved = listOf(upper, lower).movedProviderConfig("lower", -1)
        assertEquals(listOf("lower", "upper"), moved.map { it.id })
        assertEquals(
            "lower",
            autoFallbackCandidates(
                moved, AppSettings(), emptySet(), emptySet(),
            ).first().providerConfigId,
        )
        // Out-of-range move is a no-op.
        assertEquals(moved, moved.movedProviderConfig("lower", -1))
        ModelAllowanceHealth.clear()
    }

    @Test
    fun defaultChatIsAutomaticScanIgnoringStoredDefault() {
        ModelAllowanceHealth.clear()
        val top = providerConfig(
            id = "top", providerId = "top",
            baseUrl = "https://top.example/v1", modelId = "top-model",
        )
        val stored = providerConfig(
            id = "stored", providerId = "stored",
            baseUrl = "https://stored.example/v1", modelId = "kimi-k3",
        )
        val resolved = resolveDefaultChatModelKey(
            settings = AppSettings(
                defaultChatModelKey =
                    buildModelOptionKey(stored.id, stored.modelId),
            ),
            providerConfigs = listOf(top, stored),
        )
        assertEquals(buildModelOptionKey(top.id, top.modelId), resolved)
        ModelAllowanceHealth.clear()
    }

    private fun providerConfig(
        id: String,
        providerId: String,
        baseUrl: String,
        modelId: String,
        piProviderId: String = "openai-compatible",
    ): LlmProviderConfig = LlmProviderConfig(
        id = id,
        providerId = providerId,
        name = providerId,
        piProviderId = piProviderId,
        apiKey = "test-key",
        baseUrl = baseUrl,
        modelId = modelId,
    )
}

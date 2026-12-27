package com.zhousl.aether.ui

import com.zhousl.aether.data.AetherLlmUserAgent
import com.zhousl.aether.data.LlmProviderConfig
import com.zhousl.aether.data.PiProviderCatalog
import com.zhousl.aether.data.PiProviderEnvironmentVariable
import com.zhousl.aether.data.ProviderAuthMethod
import com.zhousl.aether.data.availableModels
import com.zhousl.aether.data.pi.PiProviderAuthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConfigFormTest {
    @Test
    fun modelSearchFiltersCaseInsensitivelyAndByEveryWord() {
        val models = listOf(
            "qwen/qwen4-35b-a3b-uncensored",
            "inferway/qwen3.8-27b-uncensored",
            "z-ai/glm-5.3-uncensored",
            "moonshotai/kimi-k3.1-pro-uncensored",
        )
        assertEquals(models, filterProviderModels(models, ""))
        assertEquals(models, filterProviderModels(models, "  "))
        assertEquals(listOf(models[0], models[1]), filterProviderModels(models, "QWEN"))
        assertEquals(listOf(models[0]), filterProviderModels(models, "qwen 35b"))
        assertEquals(listOf(models[2]), filterProviderModels(models, "glm-5.3"))
        assertEquals(emptyList<String>(), filterProviderModels(models, "deepseek"))
    }

    @Test
    fun setModelsEnabledOnlyTouchesVisibleSubset() {
        val state = ProviderFormState.fromConfig(null)
        state.applyFetchedModels(listOf("model-a", "model-b", "model-c"))
        // Fetched models start enabled; clearing the visible subset keeps the rest.
        state.setModelsEnabled(listOf("model-a", "model-b"), false)
        assertEquals(listOf("model-c"), state.enabledModelIds)
        state.setModelsEnabled(listOf("model-b"), true)
        assertEquals(setOf("model-b", "model-c"), state.enabledModelIds.toSet())
    }

    @Test
    fun catalogIncludesEveryPiBuiltInProviderAndCustomEndpoint() {
        assertEquals(35, PiProviderCatalog.builtInProviders.size)
        assertEquals(36, PiProviderCatalog.providers.size)

        val customProviders = PiProviderCatalog.providers.filterNot { it.isBuiltIn }
        assertEquals(1, customProviders.size)
        assertEquals("openai-compatible", customProviders.single().id)
        assertEquals(
            listOf("openai", "openai-compatible"),
            PiProviderCatalog.providers.take(2).map { it.id },
        )
    }

    @Test
    fun compatibilityModeIsScopedToOpenAiCompatibleProvider() {
        val state = ProviderFormState.fromConfig(null)
        state.applyProviderDefaults(PiProviderCatalog.resolve("openai-compatible"))
        state.compatibilityMode = true

        assertTrue(state.buildConfig().compatibilityMode)

        state.applyProviderDefaults(PiProviderCatalog.resolve("openai"))

        assertFalse(state.compatibilityMode)
        assertFalse(state.buildConfig().compatibilityMode)
    }

    @Test
    fun cloudProvidersUseAmbientAuthenticationByDefault() {
        listOf("amazon-bedrock", "google-vertex").forEach { providerId ->
            val state = ProviderFormState.fromConfig(null)
            val definition = PiProviderCatalog.resolve(providerId)

            assertTrue(definition.supportsApiKey)
            assertFalse(definition.supportsInteractiveApiKey)
            assertTrue(definition.supportsAmbientAuth)

            state.applyProviderDefaults(definition)
            assertEquals(ProviderAuthMethod.Ambient, state.authMethod)
            assertTrue(state.isAuthenticationConfigured())
        }
    }

    @Test
    fun cloudflareGatewayUsesPiCredentialFieldsWithoutRequiringBaseUrl() {
        val state = ProviderFormState.fromConfig(null)

        state.applyProviderDefaults(PiProviderCatalog.resolve("cloudflare-ai-gateway"))
        state.apiKey = "test-key"

        assertFalse(state.selectedDefinition.requiresBaseUrl)
        assertEquals("", state.baseUrl)
        assertTrue(state.isAuthenticationConfigured())
    }

    @Test
    fun ensureAvailableProviderIdUsesNextUnusedSuffix() {
        val state = ProviderFormState.fromConfig(null)

        state.applyProviderDefaults(PiProviderCatalog.resolve("openai"))
        state.ensureAvailableProviderId(setOf("openai", "openai_2", "openai_3"))

        assertEquals("openai_4", state.providerId)
    }

    @Test
    fun providerAuthResultAppliesApiKeyAndProviderEnvironment() {
        val state = ProviderFormState.fromConfig(null)
        val environment = listOf(
            PiProviderEnvironmentVariable("CLOUDFLARE_ACCOUNT_ID", "account"),
            PiProviderEnvironmentVariable("CLOUDFLARE_GATEWAY_ID", "gateway"),
        )

        state.applyProviderDefaults(PiProviderCatalog.resolve("cloudflare-ai-gateway"))
        applyProviderAuthResult(
            state = state,
            authState = PiProviderAuthState(
                providerId = "cloudflare-ai-gateway",
                authMethod = ProviderAuthMethod.ApiKey,
                apiKey = "test-key",
                providerEnvironmentVariables = environment,
            ),
        )

        assertEquals("test-key", state.apiKey)
        assertEquals(environment, state.providerEnvironmentVariables)
        assertTrue(state.isAuthenticationConfigured())
    }

    @Test
    fun parseManualModelIdsAcceptsMultipleSeparators() {
        assertEquals(
            listOf("manual-a", "manual-b", "manual-c", "manual-d"),
            parseManualModelIds("manual-a\nmanual-b, manual-c; manual-d"),
        )
    }

    @Test
    fun newProviderKeepsManualModelIdEmptyAndCanStillBeSaved() {
        val state = ProviderFormState.fromConfig(null)
        state.applyProviderDefaults(PiProviderCatalog.resolve("openai"))
        state.apiKey = "test-key"

        assertEquals("", state.modelId)
        assertEquals("", state.buildConfig().modelId)
        assertEquals(AetherLlmUserAgent, state.userAgent)
        assertTrue(state.isValid(emptySet()))
    }

    @Test
    fun buildConfigKeepsCustomUserAgentAndRestoresDefaultWhenBlank() {
        val state = ProviderFormState.fromConfig(null)

        state.userAgent = "  CustomAgent/4.0  "
        assertEquals("CustomAgent/4.0", state.buildConfig().userAgent)

        state.userAgent = ""
        assertEquals(AetherLlmUserAgent, state.buildConfig().userAgent)
    }

    @Test
    fun oauthAccountLabelUsesTheBestAvailableIdentity() {
        assertEquals(
            "person@example.com",
            oauthAccountLabel("""{"email":"person@example.com","accountId":"account-1"}"""),
        )
        assertEquals(
            "account-1",
            oauthAccountLabel("""{"accountId":"account-1"}"""),
        )
        assertEquals("", oauthAccountLabel("not-json"))
    }

    @Test
    fun buildConfigRemovesManualModelWhenDeletedFromInput() {
        val state = ProviderFormState.fromConfig(
            LlmProviderConfig(
                providerId = "custom",
                name = "Custom",
                piProviderId = "openai-compatible",
                apiKey = "test-key",
                baseUrl = "https://api.example.com/v1",
                modelId = "manual-a",
                manualModelIds = listOf("manual-a", "manual-b"),
                cachedModels = listOf("fetched-a"),
                enabledModelIds = listOf("manual-a", "manual-b", "fetched-a"),
            )
        )

        state.modelId = "manual-b"
        val config = state.buildConfig()

        assertEquals(listOf("manual-b"), config.manualModelIds)
        assertEquals(listOf("fetched-a"), config.cachedModels)
        assertEquals(listOf("fetched-a", "manual-b"), config.availableModels())
        assertEquals(listOf("manual-b", "fetched-a"), config.enabledModelIds)
    }

    @Test
    fun editFormMergesSiblingModelsOnceAcrossPooledKeys() {
        val primary = LlmProviderConfig(
            id = "primary",
            providerId = "inferway",
            name = "Inferway",
            piProviderId = "openai-compatible",
            apiKey = "key-1",
            apiKeys = listOf("key-1"),
            baseUrl = "https://api.example.com/v1",
            modelId = "model-a",
            manualModelIds = listOf("model-a", "model-b", "model-a"),
            cachedModels = listOf("model-b", "model-c"),
            enabledModelIds = listOf("model-a"),
        )
        val sibling = primary.copy(
            id = "sibling",
            providerId = "inferway_2",
            name = "Inferway 2",
            apiKey = "key-2",
            apiKeys = listOf("key-2"),
            manualModelIds = listOf("model-b", "model-d"),
            cachedModels = listOf("model-a", "model-c", "model-e"),
            // model-b enabled only here; model-c hidden in both.
            enabledModelIds = listOf("model-b"),
        )

        val state = ProviderFormState.fromConfig(primary, listOf(sibling))

        assertEquals(
            listOf("model-a", "model-b", "model-c", "model-d", "model-e"),
            state.allModels.sorted(),
        )
        assertEquals(state.allModels.size, state.allModels.distinct().size)
        assertEquals(setOf("model-a", "model-b"), state.enabledModelIds.toSet())

        val saved = state.buildConfig()
        assertEquals(listOf("key-1", "key-2"), saved.apiKeys)
        assertEquals(saved.manualModelIds.size, saved.manualModelIds.distinct().size)
        assertEquals(saved.cachedModels.size, saved.cachedModels.distinct().size)
        assertEquals(
            setOf("model-a", "model-b", "model-c", "model-d", "model-e"),
            saved.availableModels().toSet(),
        )
    }

    @Test
    fun buildConfigKeepsModelEnabledChanges() {
        val state = ProviderFormState.fromConfig(
            LlmProviderConfig(
                providerId = "custom",
                name = "Custom",
                piProviderId = "openai-compatible",
                apiKey = "test-key",
                baseUrl = "https://api.example.com/v1",
                modelId = "manual-a",
                manualModelIds = listOf("manual-a", "manual-b"),
                enabledModelIds = listOf("manual-a", "manual-b"),
            )
        )

        state.setModelEnabled("manual-b", false)

        assertEquals(listOf("manual-a"), state.buildConfig().enabledModelIds)
    }
}

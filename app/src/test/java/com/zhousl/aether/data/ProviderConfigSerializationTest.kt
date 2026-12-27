package com.zhousl.aether.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConfigSerializationTest {
    @Test
    fun developerRoleFallbackMarkRoundTrips() {
        val serialized = serializeProviderConfigs(
            listOf(
                LlmProviderConfig(
                    providerId = "custom",
                    name = "Custom",
                    piProviderId = "openai-compatible",
                    apiKey = "key",
                    baseUrl = "https://example.test/v1",
                    modelId = "model",
                    developerRoleUnsupported = true,
                )
            )
        )

        assertTrue(parseProviderConfigs(serialized).single().developerRoleUnsupported)
    }

    @Test
    fun fullProviderSerializationPreservesCredentials() {
        val config = LlmProviderConfig(
            providerId = "openai",
            name = "OpenAI",
            piProviderId = "openai",
            apiKey = "secret-key",
            oauthCredentialJson = "{\"refresh_token\":\"secret\"}",
            providerEnvironmentVariables = listOf(
                PiProviderEnvironmentVariable(name = "TOKEN", value = "secret-token")
            ),
            baseUrl = "https://api.openai.com/v1",
            modelId = "gpt-5.4",
        )

        val serialized = config.toJson()
        assertEquals("secret-key", serialized.getString("apiKey"))
        assertEquals(
            "{\"refresh_token\":\"secret\"}",
            serialized.getString("oauthCredentialJson"),
        )
        assertEquals(
            "secret-token",
            serialized
                .getJSONArray("providerEnvironmentVariables")
                .getJSONObject(0)
                .getString("value"),
        )
    }

    @Test
    fun importedProviderConfigBackfillsMissingNameAndBaseUrl() {
        val configs = parseProviderConfigs(
            JSONArray().put(
                JSONObject()
                    .put("providerType", "anthropic_messages")
                    .put("name", "")
                    .put("baseUrl", "")
                    .put("modelId", "claude-test")
            ).toString()
        )

        val config = configs.single()
        assertEquals("anthropic", config.piProviderId)
        assertEquals("Anthropic", config.name)
        assertEquals("https://api.anthropic.com", config.baseUrl)

        val option = configs.availableModelOptions().single()
        assertEquals("https://api.anthropic.com", option.baseUrl)
        assertEquals("claude-test", option.modelId)
    }

    @Test
    fun importedCloudProviderConfigsDefaultToAmbientAuthentication() {
        listOf("google-vertex", "amazon-bedrock").forEach { providerId ->
            val config = parseProviderConfigs(
                JSONArray().put(
                    JSONObject()
                        .put("piProviderId", providerId)
                        .put("modelId", "test-model")
                ).toString()
            ).single()

            assertEquals(ProviderAuthMethod.Ambient, config.authMethod)
        }
    }

    @Test
    fun piNativeSerializationDropsLegacyProviderFields() {
        val serialized = serializeProviderConfigs(
            listOf(
                LlmProviderConfig(
                    providerId = "anthropic",
                    name = "Anthropic",
                    piProviderId = "anthropic",
                    apiKey = "test-key",
                    baseUrl = "https://api.anthropic.com",
                    modelId = "claude-sonnet-4-5",
                )
            )
        )

        val json = JSONArray(serialized).getJSONObject(0)
        assertEquals("anthropic", json.getString("piProviderId"))
        assertTrue(!json.has("providerType"))
        assertTrue(!json.has("basicFunctionCallingCompatibilityMode"))
    }

    @Test
    fun availableModelOptionsSkipsConfigsWithBlankBaseUrl() {
        val options = listOf(
            LlmProviderConfig(
                id = "bad-provider",
                providerId = "bad",
                name = "Bad",
                piProviderId = "openai-compatible",
                apiKey = "",
                baseUrl = "",
                modelId = "model-a",
            )
        ).availableModelOptions()

        assertTrue(options.isEmpty())
    }

    @Test
    fun availableModelOptionsSkipsDisabledProvidersAndModels() {
        val options = listOf(
            LlmProviderConfig(
                id = "enabled-provider",
                providerId = "enabled",
                name = "Enabled",
                piProviderId = "openai-compatible",
                apiKey = "",
                baseUrl = "https://enabled.example/v1",
                modelId = "enabled-model",
                cachedModels = listOf("enabled-model", "disabled-model"),
                enabledModelIds = listOf("enabled-model"),
                isEnabled = true,
            ),
            LlmProviderConfig(
                id = "disabled-provider",
                providerId = "disabled",
                name = "Disabled",
                piProviderId = "openai-compatible",
                apiKey = "",
                baseUrl = "https://disabled.example/v1",
                modelId = "disabled-provider-model",
                cachedModels = listOf("disabled-provider-model"),
                enabledModelIds = listOf("disabled-provider-model"),
                isEnabled = false,
            ),
        ).availableModelOptions()

        assertEquals(listOf("enabled/enabled-model"), options.map { it.fullLabel })
    }

    @Test
    fun availableModelOptionsUsePreferredFamiliesThenAlphabeticalOrder() {
        val options = listOf(
            LlmProviderConfig(
                id = "first-site",
                providerId = "site_a",
                name = "Site A",
                piProviderId = "openai-compatible",
                apiKey = "",
                baseUrl = "https://site-a.example/v1",
                modelId = "google/gemini-pro",
                cachedModels = listOf("google/gemini-pro", "openai/gpt-5"),
                enabledModelIds = listOf("google/gemini-pro", "openai/gpt-5"),
            ),
            LlmProviderConfig(
                id = "second-site",
                providerId = "site_b",
                name = "Site B",
                piProviderId = "openai-compatible",
                apiKey = "",
                baseUrl = "https://site-b.example/v1",
                modelId = "openai/gpt-4o",
                cachedModels = listOf("anthropic/claude-sonnet", "openai/gpt-4o"),
                enabledModelIds = listOf("anthropic/claude-sonnet", "openai/gpt-4o"),
            ),
        ).availableModelOptions()

        assertEquals(
            listOf(
                "site_b/openai/gpt-4o",
                "site_a/openai/gpt-5",
                "site_b/anthropic/claude-sonnet",
                "site_a/google/gemini-pro",
            ),
            options.map { it.fullLabel },
        )
    }

    @Test
    fun providerConfigRoundTripsCustomHeaders() {
        val serialized = serializeProviderConfigs(
            listOf(
                LlmProviderConfig(
                    providerId = "openrouter",
                    name = "OpenRouter",
                    piProviderId = "openrouter",
                    apiKey = "test-key",
                    baseUrl = "https://openrouter.ai/api/v1",
                    modelId = "openai/gpt-test",
                    userAgent = "OpenRouterClient/2.0",
                    customHeaders = listOf(
                        LlmCustomHeader("HTTP-Referer", "https://example.com"),
                        LlmCustomHeader("X-Title", "Aether"),
                    ),
                )
            )
        )

        val config = parseProviderConfigs(serialized).single()

        assertEquals("HTTP-Referer", config.customHeaders[0].name)
        assertEquals("https://example.com", config.customHeaders[0].value)
        assertEquals("X-Title", config.customHeaders[1].name)
        assertEquals("Aether", config.customHeaders[1].value)
        assertEquals("OpenRouterClient/2.0", config.userAgent)
        assertEquals(
            "OpenRouterClient/2.0",
            listOf(config).availableModelOptions().single().userAgent,
        )
        assertEquals(config.customHeaders, listOf(config).availableModelOptions().single().customHeaders)
    }

    @Test
    fun legacyUserAgentCustomHeaderMigratesToDedicatedField() {
        val config = parseProviderConfigs(
            JSONArray().put(
                JSONObject()
                    .put("providerId", "custom")
                    .put("name", "Custom")
                    .put("piProviderId", "openai-compatible")
                    .put("baseUrl", "https://api.example.com/v1")
                    .put("modelId", "model")
                    .put(
                        "customHeaders",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("name", "User-Agent")
                                    .put("value", "LegacyClient/1.0")
                            )
                            .put(
                                JSONObject()
                                    .put("name", "X-Test")
                                    .put("value", "yes")
                            )
                    )
            ).toString()
        ).single()

        assertEquals("LegacyClient/1.0", config.userAgent)
        assertEquals(listOf(LlmCustomHeader("X-Test", "yes")), config.customHeaders)
    }

    @Test
    fun providerConfigRoundTripsManualModelIdsSeparatelyFromCachedModels() {
        val serialized = serializeProviderConfigs(
            listOf(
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
        )

        val config = parseProviderConfigs(serialized).single()

        assertEquals(listOf("manual-a", "manual-b"), config.manualModelIds)
        assertEquals(listOf("fetched-a"), config.cachedModels)
        assertEquals(listOf("fetched-a", "manual-a", "manual-b"), config.availableModels())
    }

    @Test
    fun providerConfigRoundTripsAnExplicitlyEmptyModelId() {
        val serialized = serializeProviderConfigs(
            listOf(
                LlmProviderConfig(
                    providerId = "openai",
                    name = "OpenAI",
                    piProviderId = "openai",
                    apiKey = "test-key",
                    baseUrl = "https://api.openai.com/v1",
                    modelId = "",
                    manualModelIds = emptyList(),
                    enabledModelIds = emptyList(),
                )
            )
        )

        val config = parseProviderConfigs(serialized).single()

        assertEquals("", config.modelId)
        assertEquals(emptyList<String>(), config.manualModelIds)
        assertEquals(emptyList<String>(), config.enabledModelIds)
    }

    @Test
    fun providerConfigRoundTripsMultipleApiKeys() {
        val serialized = serializeProviderConfigs(
            listOf(
                LlmProviderConfig(
                    providerId = "custom",
                    name = "Custom",
                    piProviderId = "openai-compatible",
                    apiKey = "key-one",
                    apiKeys = listOf("key-one", "key-two", "key-three"),
                    baseUrl = "https://api.example.com/v1",
                    modelId = "model",
                )
            )
        )

        val config = parseProviderConfigs(serialized).single()
        assertEquals(listOf("key-one", "key-two", "key-three"), config.effectiveApiKeys())
        assertEquals("key-one", config.apiKey)
        assertEquals(
            listOf("key-one", "key-two", "key-three"),
            listOf(config).availableModelOptions().single().apiKeys,
        )
    }

    @Test
    fun legacySingleApiKeyImportStillWorks() {
        val configs = parseProviderConfigs(
            JSONArray().put(
                JSONObject()
                    .put("providerId", "custom")
                    .put("name", "Custom")
                    .put("piProviderId", "openai-compatible")
                    .put("apiKey", "only-key")
                    .put("baseUrl", "https://api.example.com/v1")
                    .put("modelId", "model")
            ).toString()
        )

        assertEquals(listOf("only-key"), configs.single().effectiveApiKeys())
    }

    @Test
    fun sameBaseUrlConfigsMergeIntoOneMultiKeyProviderOnImport() {
        fun config(id: String, key: String, model: String) = LlmProviderConfig(
            id = id,
            providerId = id,
            name = id,
            piProviderId = "openai-compatible",
            apiKey = key,
            baseUrl = "https://api.example.com/v1",
            modelId = model,
            manualModelIds = listOf(model),
            enabledModelIds = listOf(model),
        )
        val merged = mergeSameBaseUrlProviderConfigs(
            listOf(
                config("first", "key-one", "model-a"),
                config("second", "key-two", "model-b"),
                config("other", "key-three", "model-c").copy(
                    baseUrl = "https://other.example.com/v1",
                ),
            )
        )

        assertEquals(2, merged.configs.size)
        val survivor = merged.configs.first()
        assertEquals(listOf("key-one", "key-two"), survivor.effectiveApiKeys())
        assertEquals(listOf("model-a", "model-b"), survivor.enabledModelIds.sorted())
        assertEquals(
            "first::model-b",
            remapModelOptionKey("second::model-b", merged.providerConfigIdRemap),
        )
    }

    @Test
    fun pooledProviderPresentsAsSingleCleanToken() {
        fun config(id: String, name: String, key: String) = LlmProviderConfig(
            id = id,
            providerId = id,
            name = name,
            piProviderId = "openai-compatible",
            apiKey = key,
            baseUrl = "https://api.inferway.example/v1",
            modelId = "model-a",
            manualModelIds = listOf("model-a", "model-b"),
            enabledModelIds = listOf("model-a", "model-b"),
        )
        val merged = mergeSameBaseUrlProviderConfigs(
            listOf(
                config("inferway_ai", "inferway.ai", "key-one"),
                config("inferway2", "inferway2", "key-two"),
                config("inferway_5", "Inferway 5", "key-three"),
            )
        )

        assertEquals(1, merged.configs.size)
        val pooled = merged.configs.single()
        assertEquals("Inferway", pooled.name)
        assertEquals("inferway", pooled.providerId)
        assertEquals(3, pooled.effectiveApiKeys().size)
        // Models listed once under the single provider token.
        val options = merged.configs.availableModelOptions()
        assertEquals(listOf("model-a", "model-b"), options.map { it.modelId }.sorted())
        assertTrue(options.all { it.providerName == "Inferway" })
        assertTrue(options.all { it.apiKeys.size == 3 })
    }

    @Test
    fun unmergedSameBaseUrlModelsDedupeWithPooledKeys() {
        fun config(id: String, name: String, key: String) = LlmProviderConfig(
            id = id,
            providerId = id,
            name = name,
            piProviderId = "openai-compatible",
            apiKey = key,
            baseUrl = "https://api.example.com/v1",
            modelId = "model-a",
            manualModelIds = listOf("model-a"),
            enabledModelIds = listOf("model-a"),
            // Differing headers keep these unmerged; picker still dedupes.
            customHeaders = listOf(LlmCustomHeader("X-Account", id)),
        )
        val options = listOf(
            config("google1", "Google 1", "key-one"),
            config("google2", "Google 2", "key-two"),
        ).availableModelOptions()

        assertEquals(1, options.size)
        assertEquals("Google", options.single().providerName)
        assertEquals(listOf("key-one", "key-two"), options.single().apiKeys)
    }

    @Test
    fun pooledUsageSumsAcrossAllKeys() {
        val config = LlmProviderConfig(
            providerId = "google",
            name = "Google",
            piProviderId = "openai-compatible",
            apiKey = "key-one",
            apiKeys = listOf("key-one", "key-two", "key-three", "key-four", "key-five"),
            baseUrl = "https://api.example.com/v1",
            modelId = "model",
        )
        val usage = mapOf(
            providerKeyUsageId("key-one") to ProviderKeyUsageTotals(
                tokensConsumed = 100, apiReportedTokens = 100, requests = 2,
            ),
            providerKeyUsageId("key-three") to ProviderKeyUsageTotals(
                tokensConsumed = 250, estimatedTokens = 250, requests = 1,
            ),
            providerKeyUsageId("key-five") to ProviderKeyUsageTotals(
                tokensConsumed = 50, apiReportedTokens = 50, requests = 1,
            ),
        )

        val pooled = config.pooledUsageTotals(usage)
        assertEquals(400L, pooled.tokensConsumed)
        assertEquals(150L, pooled.apiReportedTokens)
        assertEquals(250L, pooled.estimatedTokens)
        assertEquals(4L, pooled.requests)
    }

    @Test
    fun providerConfigDropsEnabledManualModelWhenManualModelIdIsRemoved() {
        val config = LlmProviderConfig(
            providerId = "custom",
            name = "Custom",
            piProviderId = "openai-compatible",
            apiKey = "test-key",
            baseUrl = "https://api.example.com/v1",
            modelId = "fetched-a",
            manualModelIds = emptyList(),
            cachedModels = listOf("fetched-a"),
            enabledModelIds = listOf("manual-a", "fetched-a"),
        )

        assertEquals(listOf("fetched-a"), config.availableModels())
        assertEquals(listOf("fetched-a"), config.enabledModels())
    }
}

package com.example.data.model

import java.util.UUID

/**
 * User-configured private / third-party OpenAI-compatible LLM provider
 * (e.g., OmniRoute, OpenRouter, Ollama, LM Studio, Groq, LiteLLM, vLLM).
 * Stored strictly on-device with Android Keystore AES-256-GCM encryption for API keys.
 */
data class CustomLlmProvider(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val modelId: String,
    val apiKey: String = "",
    val supportsVision: Boolean = true
) {
    val hasApiKey: Boolean
        get() = apiKey.isNotBlank()

    val shortBadge: String
        get() = if (baseUrl.startsWith("http://", ignoreCase = true)) "LAN • Private" else "Custom API"
}

enum class ProviderPreset(
    val label: String,
    val defaultName: String,
    val defaultBaseUrl: String,
    val defaultModelId: String,
    val apiKeyHint: String
) {
    OMNIROUTE(
        label = "OmniRoute",
        defaultName = "OmniRoute",
        defaultBaseUrl = "http://192.168.1.100:20128/v1",
        defaultModelId = "openai/gpt-4o-mini",
        apiKeyHint = "OmniRoute API key (if configured)"
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModelId = "meta-llama/llama-3.3-70b-instruct:free",
        apiKeyHint = "sk-or-v1-..."
    ),
    OLLAMA(
        label = "Ollama (LAN)",
        defaultName = "Ollama Local",
        defaultBaseUrl = "http://192.168.1.100:11434/v1",
        defaultModelId = "llama3.2",
        apiKeyHint = "Optional for local Ollama"
    ),
    GROQ(
        label = "Groq",
        defaultName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModelId = "llama-3.3-70b-versatile",
        apiKeyHint = "gsk_..."
    ),
    CUSTOM(
        label = "Custom",
        defaultName = "My Private LLM",
        defaultBaseUrl = "https://",
        defaultModelId = "",
        apiKeyHint = "Bearer token / API key (optional)"
    )
}

package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ai.CustomLlmClient
import com.example.data.model.CustomLlmProvider
import com.example.data.model.ProviderPreset
import com.example.ui.theme.CyanAura
import com.example.ui.theme.ElectricIndigo
import com.example.ui.theme.InkMuted
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.MidnightOutline
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.MidnightSurfaceElevated
import com.example.ui.theme.MidnightSurfaceHigh
import com.example.ui.theme.MidnightVoid
import com.example.ui.theme.PrometheusEmber
import kotlinx.coroutines.launch

@Composable
fun AddPrivateProviderDialog(
    initialProvider: CustomLlmProvider? = null,
    onFetchModels: suspend (baseUrl: String, apiKey: String) -> Result<List<String>>,
    onSave: (CustomLlmProvider) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val isEditing = initialProvider != null

    var selectedPreset by remember { mutableStateOf<ProviderPreset?>(null) }
    var name by remember { mutableStateOf(initialProvider?.name ?: ProviderPreset.OMNIROUTE.defaultName) }
    var baseUrl by remember { mutableStateOf(initialProvider?.baseUrl ?: ProviderPreset.OMNIROUTE.defaultBaseUrl) }
    var modelId by remember { mutableStateOf(initialProvider?.modelId ?: ProviderPreset.OMNIROUTE.defaultModelId) }
    var apiKey by remember { mutableStateOf(initialProvider?.apiKey ?: "") }
    var showApiKey by remember { mutableStateOf(false) }
    var supportsVision by remember { mutableStateOf(initialProvider?.supportsVision ?: true) }

    var isFetchingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchStatus by remember { mutableStateOf<String?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = ElectricIndigo,
        unfocusedBorderColor = MidnightOutline,
        focusedContainerColor = MidnightSurfaceElevated,
        unfocusedContainerColor = MidnightSurfaceElevated,
        focusedTextColor = InkPrimary,
        unfocusedTextColor = InkPrimary
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MidnightSurface,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 560.dp)
                .border(1.dp, MidnightSurfaceHigh, RoundedCornerShape(24.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Hub,
                        contentDescription = null,
                        tint = CyanAura,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (isEditing) "Edit Private Provider" else "Add Private LLM Provider",
                        style = MaterialTheme.typography.titleLarge,
                        color = InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("private_provider_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close dialog",
                            tint = InkSecondary
                        )
                    }
                }

                Text(
                    text = "Connect OmniRoute, OpenRouter, Ollama, Groq, LM Studio, or any OpenAI-compatible gateway.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSecondary
                )

                // Quick Provider Presets
                if (!isEditing) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProviderPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = selectedPreset == preset,
                                onClick = {
                                    selectedPreset = preset
                                    name = preset.defaultName
                                    baseUrl = preset.defaultBaseUrl
                                    modelId = preset.defaultModelId
                                    validationError = null
                                    fetchStatus = null
                                    fetchedModels = emptyList()
                                },
                                label = { Text(preset.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = CyanAura.copy(alpha = 0.22f),
                                    selectedLabelColor = CyanAura
                                ),
                                modifier = Modifier.testTag("preset_${preset.name.lowercase()}")
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        validationError = null
                    },
                    label = { Text("Provider Name") },
                    placeholder = { Text("e.g. OmniRoute") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("private_provider_name_input")
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        validationError = null
                    },
                    label = { Text("Base URL (OpenAI-compatible)") },
                    placeholder = { Text("https://... or http://192.168.1.x:20128/v1") },
                    supportingText = {
                        Text(
                            text = "Requires https:// for public endpoints; http:// allowed for local LAN servers.",
                            color = InkMuted
                        )
                    },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("private_provider_url_input")
                )

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key / Bearer Token (optional for local)") },
                    placeholder = { Text(selectedPreset?.apiKeyHint ?: "sk-...") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                                tint = InkSecondary
                            )
                        }
                    },
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("private_provider_key_input")
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = CyanAura,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "API key is encrypted on-device with Android Keystore and never synced to the cloud.",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkMuted
                    )
                }

                // Test & Fetch Models Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            validationError = null
                            fetchStatus = null
                            scope.launch {
                                isFetchingModels = true
                                val result = onFetchModels(baseUrl, apiKey)
                                isFetchingModels = false
                                result.onSuccess { list ->
                                    fetchedModels = list
                                    if (list.isNotEmpty()) {
                                        if (modelId.isBlank()) modelId = list.first()
                                        fetchStatus = "Connected! Found ${list.size} model(s). Tap one below:"
                                    } else {
                                        fetchStatus = "Connected, but /models returned an empty list. Enter Model ID manually."
                                    }
                                }.onFailure { err ->
                                    fetchedModels = emptyList()
                                    fetchStatus = err.localizedMessage ?: "Connection failed."
                                }
                            }
                        },
                        enabled = !isFetchingModels && baseUrl.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("private_provider_fetch_models_button")
                    ) {
                        if (isFetchingModels) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = CyanAura
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Connecting...")
                        } else {
                            Icon(
                                imageVector = Icons.Filled.CloudSync,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Test & Fetch Models")
                        }
                    }
                }

                if (!fetchStatus.isNullOrBlank()) {
                    Text(
                        text = fetchStatus!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (fetchedModels.isNotEmpty()) CyanAura else PrometheusEmber
                    )
                }

                if (fetchedModels.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        fetchedModels.take(30).forEach { id ->
                            val picked = modelId.trim() == id
                            SuggestionChip(
                                onClick = { modelId = id },
                                label = {
                                    Text(
                                        text = id,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                icon = if (picked) {
                                    {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                } else null,
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    containerColor = if (picked) ElectricIndigo.copy(alpha = 0.25f) else MidnightSurfaceElevated,
                                    labelColor = if (picked) ElectricIndigo else InkPrimary
                                )
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = modelId,
                    onValueChange = {
                        modelId = it
                        validationError = null
                    },
                    label = { Text("Model ID") },
                    placeholder = { Text("e.g. openai/gpt-4o-mini or llama3.2") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("private_provider_model_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MidnightSurfaceElevated, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Vision / Image Input",
                            style = MaterialTheme.typography.titleSmall,
                            color = InkPrimary
                        )
                        Text(
                            text = "Send attached photos using OpenAI image_url format",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSecondary
                        )
                    }
                    Switch(
                        checked = supportsVision,
                        onCheckedChange = { supportsVision = it },
                        modifier = Modifier.testTag("private_provider_vision_switch")
                    )
                }

                if (!validationError.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = validationError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = InkSecondary)
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val trimmedName = name.trim()
                            val trimmedModel = modelId.trim()
                            if (trimmedName.isBlank()) {
                                validationError = "Enter a provider name (e.g. OmniRoute)."
                                return@Button
                            }
                            val urlResult = CustomLlmClient.validateAndNormalizeBaseUrl(baseUrl)
                            if (urlResult.isFailure) {
                                validationError = urlResult.exceptionOrNull()?.message
                                    ?: "Enter a valid base URL."
                                return@Button
                            }
                            if (trimmedModel.isBlank()) {
                                validationError = "Enter a Model ID or tap 'Test & Fetch Models'."
                                return@Button
                            }
                            val saved = CustomLlmProvider(
                                id = initialProvider?.id ?: java.util.UUID.randomUUID().toString(),
                                name = trimmedName,
                                baseUrl = urlResult.getOrThrow(),
                                modelId = trimmedModel,
                                apiKey = apiKey.trim(),
                                supportsVision = supportsVision
                            )
                            onSave(saved)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricIndigo,
                            contentColor = MidnightVoid
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("private_provider_save_button")
                    ) {
                        Text(if (isEditing) "Save Changes" else "Save & Activate")
                    }
                }
            }
        }
    }
}

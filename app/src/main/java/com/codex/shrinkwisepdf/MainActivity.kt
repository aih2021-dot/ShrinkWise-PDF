package com.codex.shrinkwisepdf

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val pickPdfs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.addFiles(uris)
    }

    private val pickOutputFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.setOutputFolder(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            ShrinkWiseTheme {
                ShrinkWiseScreen(
                    state = state,
                    defaultOutputFolder = viewModel.defaultOutputFolderName(),
                    onPickFiles = { pickPdfs.launch(arrayOf("application/pdf")) },
                    onPickOutputFolder = { pickOutputFolder.launch(null) },
                    onRemoveFile = viewModel::removeFile,
                    onPreset = viewModel::setPreset,
                    onSuffixMode = viewModel::setSuffixMode,
                    onCustomSuffix = viewModel::setCustomSuffix,
                    onCustomOptions = viewModel::updateCustomOptions,
                    onLanguage = viewModel::setLanguage,
                    onStart = viewModel::startCompression,
                    onCancel = viewModel::cancelCompression,
                    onClearFinished = viewModel::clearFinished,
                    onOpen = ::openPdf,
                    onShare = ::sharePdf
                )
            }
        }
    }

    private fun openPdf(uri: Uri) {
        val shareable = shareableUri(uri)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(shareable, "application/pdf")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(this, "No PDF viewer is available.", Toast.LENGTH_LONG).show()
        }
    }

    private fun sharePdf(uri: Uri) {
        val shareable = shareableUri(uri)
        val intent = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, shareable)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, getString(R.string.share)))
    }

    private fun shareableUri(uri: Uri): Uri {
        if (uri.scheme != "file") return uri
        val path = uri.path ?: return uri
        return FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", File(path))
    }
}

@Composable
fun ShrinkWiseTheme(content: @Composable () -> Unit) {
    val colorScheme = if (isSystemInDarkTheme()) {
        darkColorScheme()
    } else {
        lightColorScheme(
            primary = androidx.compose.ui.graphics.Color(0xFF185ABC),
            secondary = androidx.compose.ui.graphics.Color(0xFF376B7E),
            tertiary = androidx.compose.ui.graphics.Color(0xFF756A00)
        )
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}

@Composable
private fun ShrinkWiseScreen(
    state: MainUiState,
    defaultOutputFolder: String,
    onPickFiles: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onRemoveFile: (Long) -> Unit,
    onPreset: (CompressionPreset) -> Unit,
    onSuffixMode: (SuffixMode) -> Unit,
    onCustomSuffix: (String) -> Unit,
    onCustomOptions: ((CompressionOptions) -> CompressionOptions) -> Unit,
    onLanguage: (LanguageOption) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onClearFinished: () -> Unit,
    onOpen: (Uri) -> Unit,
    onShare: (Uri) -> Unit
) {
    val text = rememberLocalizedText(state.language)
    val effectiveOptions = if (state.preset == CompressionPreset.CUSTOM) {
        state.customOptions
    } else {
        CompressionOptions.forPreset(state.preset)
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Header(text)
            LanguageSection(text, state.language, onLanguage)
            FilePickerSection(
                text = text,
                files = state.files,
                isProcessing = state.isProcessing,
                onPickFiles = onPickFiles,
                onRemoveFile = onRemoveFile,
                onOpen = onOpen,
                onShare = onShare
            )
            PresetSection(text, state.preset, onPreset)
            OutputSection(
                text = text,
                outputFolderLabel = state.outputFolderLabel.ifBlank { defaultOutputFolder },
                suffixMode = state.suffixMode,
                customSuffix = state.customSuffix,
                onPickOutputFolder = onPickOutputFolder,
                onSuffixMode = onSuffixMode,
                onCustomSuffix = onCustomSuffix
            )
            AdvancedSection(
                text = text,
                options = effectiveOptions,
                onCustomOptions = onCustomOptions
            )
            ActionSection(
                text = text,
                isProcessing = state.isProcessing,
                hasFiles = state.files.isNotEmpty(),
                message = state.message,
                onStart = onStart,
                onCancel = onCancel,
                onClearFinished = onClearFinished
            )
            Text(
                text = text.get(R.string.true_pdf_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Header(text: LocalizedText) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = text.get(R.string.app_name),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = text.get(R.string.tagline),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = text.get(R.string.no_ads_promise),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun LanguageSection(
    text: LocalizedText,
    selected: LanguageOption,
    onLanguage: (LanguageOption) -> Unit
) {
    SectionCard(title = text.get(R.string.language)) {
        ChipRow(
            entries = LanguageOption.entries,
            selected = selected,
            label = {
                when (it) {
                    LanguageOption.SYSTEM -> text.get(R.string.language_system)
                    LanguageOption.ENGLISH -> text.get(R.string.language_en)
                    LanguageOption.RUSSIAN -> text.get(R.string.language_ru)
                    LanguageOption.GERMAN -> text.get(R.string.language_de)
                    LanguageOption.TURKISH -> text.get(R.string.language_tr)
                }
            },
            onSelected = onLanguage
        )
    }
}

@Composable
private fun FilePickerSection(
    text: LocalizedText,
    files: List<PdfQueueItem>,
    isProcessing: Boolean,
    onPickFiles: () -> Unit,
    onRemoveFile: (Long) -> Unit,
    onOpen: (Uri) -> Unit,
    onShare: (Uri) -> Unit
) {
    SectionCard(title = text.get(R.string.files)) {
        Text(
            text = text.get(R.string.select_files_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = onPickFiles, enabled = !isProcessing) {
            Text(text.get(R.string.add_files))
        }
        Spacer(Modifier.height(12.dp))
        if (files.isEmpty()) {
            Text(text.get(R.string.no_files), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                files.forEach { file ->
                    PdfFileRow(text, file, isProcessing, onRemoveFile, onOpen, onShare)
                }
            }
        }
    }
}

@Composable
private fun PdfFileRow(
    text: LocalizedText,
    file: PdfQueueItem,
    isProcessing: Boolean,
    onRemoveFile: (Long) -> Unit,
    onOpen: (Uri) -> Unit,
    onShare: (Uri) -> Unit
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(file.displayName, fontWeight = FontWeight.SemiBold)
            Text(
                "${text.get(R.string.original_size)}: ${formatBytes(file.originalBytes)} · ${statusLabel(text, file.status)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (file.status == PdfStatus.PROCESSING) {
                LinearProgressIndicator(progress = file.progress, modifier = Modifier.fillMaxWidth())
                Text(file.statusMessage, style = MaterialTheme.typography.bodySmall)
            }
            if (file.status == PdfStatus.FAILED || file.status == PdfStatus.CANCELLED) {
                Text(file.statusMessage, color = MaterialTheme.colorScheme.error)
            }
            val result = file.result
            if (result != null) {
                ResultSummary(text, result)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onOpen(result.outputUri) }) {
                        Text(text.get(R.string.open))
                    }
                    OutlinedButton(onClick = { onShare(result.outputUri) }) {
                        Text(text.get(R.string.share))
                    }
                }
            }
            if (!isProcessing) {
                OutlinedButton(onClick = { onRemoveFile(file.id) }) {
                    Text(text.get(R.string.remove))
                }
            }
        }
    }
}

@Composable
private fun ResultSummary(text: LocalizedText, result: CompressionResult) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "${text.get(R.string.final_size)}: ${formatBytes(result.finalBytes)} · ${text.get(R.string.ratio)}: ${result.reductionPercent}%",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "${text.get(R.string.pages)}: ${result.pageCount} · ${text.get(R.string.images)}: ${result.imageCount} · recompressed: ${result.recompressedImages}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (result.warnings.isNotEmpty()) {
            Text(
                "${text.get(R.string.warnings)}: ${result.warnings.joinToString(" ")}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun PresetSection(
    text: LocalizedText,
    selected: CompressionPreset,
    onPreset: (CompressionPreset) -> Unit
) {
    SectionCard(title = text.get(R.string.preset)) {
        ChipRow(
            entries = CompressionPreset.entries,
            selected = selected,
            label = { presetLabel(text, it) },
            onSelected = onPreset
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = presetDescription(text, selected),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OutputSection(
    text: LocalizedText,
    outputFolderLabel: String,
    suffixMode: SuffixMode,
    customSuffix: String,
    onPickOutputFolder: () -> Unit,
    onSuffixMode: (SuffixMode) -> Unit,
    onCustomSuffix: (String) -> Unit
) {
    SectionCard(title = text.get(R.string.output_folder)) {
        Text(outputFolderLabel, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = text.get(R.string.output_choose_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(10.dp))
        Button(onClick = onPickOutputFolder) {
            Text(text.get(R.string.choose_output_folder))
        }
        Spacer(Modifier.height(14.dp))
        Text(text.get(R.string.output_naming), fontWeight = FontWeight.SemiBold)
        ChipRow(
            entries = SuffixMode.entries,
            selected = suffixMode,
            label = { suffixLabel(text, it) },
            onSelected = onSuffixMode
        )
        if (suffixMode == SuffixMode.CUSTOM) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = customSuffix,
                onValueChange = onCustomSuffix,
                label = { Text(text.get(R.string.custom_suffix)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun AdvancedSection(
    text: LocalizedText,
    options: CompressionOptions,
    onCustomOptions: ((CompressionOptions) -> CompressionOptions) -> Unit
) {
    SectionCard(title = text.get(R.string.advanced_settings)) {
        Text("${text.get(R.string.dpi)}: ${options.imageDpi}")
        Slider(
            value = options.imageDpi.toFloat(),
            onValueChange = { value -> onCustomOptions { it.copy(imageDpi = value.roundToInt().coerceIn(72, 300)) } },
            valueRange = 72f..300f
        )
        Text("${text.get(R.string.jpeg_quality)}: ${options.jpegQuality}")
        Slider(
            value = options.jpegQuality.toFloat(),
            onValueChange = { value -> onCustomOptions { it.copy(jpegQuality = value.roundToInt().coerceIn(20, 95)) } },
            valueRange = 20f..95f
        )
        SwitchSetting(text.get(R.string.recompress_images), options.recompressImages) {
            onCustomOptions { option -> option.copy(recompressImages = it) }
        }
        SwitchSetting(text.get(R.string.convert_to_jpeg), options.convertToJpeg) {
            onCustomOptions { option -> option.copy(convertToJpeg = it) }
        }
        SwitchSetting(text.get(R.string.remove_metadata), options.removeMetadata) {
            onCustomOptions { option -> option.copy(removeMetadata = it) }
        }
        SwitchSetting(text.get(R.string.preserve_bookmarks), options.preserveBookmarks) {
            onCustomOptions { option -> option.copy(preserveBookmarks = it) }
        }
        SwitchSetting(text.get(R.string.preserve_links), options.preserveLinks) {
            onCustomOptions { option -> option.copy(preserveLinks = it) }
        }
        SwitchSetting(text.get(R.string.preserve_annotations), options.preserveAnnotations) {
            onCustomOptions { option -> option.copy(preserveAnnotations = it) }
        }
        SwitchSetting(text.get(R.string.preserve_forms), options.preserveForms) {
            onCustomOptions { option -> option.copy(preserveForms = it) }
        }
        Spacer(Modifier.height(8.dp))
        SwitchSetting(text.get(R.string.extreme_mode), options.extremeRasterMode) {
            onCustomOptions { option -> option.copy(extremeRasterMode = it) }
        }
        if (options.extremeRasterMode) {
            ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text.get(R.string.extreme_warning), color = MaterialTheme.colorScheme.onTertiaryContainer)
                    Text(text.get(R.string.extreme_quality), fontWeight = FontWeight.SemiBold)
                    ChipRow(
                        entries = ExtremeQuality.entries,
                        selected = options.extremeQuality,
                        label = {
                            when (it) {
                                ExtremeQuality.READABLE -> text.get(R.string.extreme_readable)
                                ExtremeQuality.COMPACT -> text.get(R.string.extreme_compact)
                                ExtremeQuality.SMALLEST -> text.get(R.string.extreme_smallest)
                            }
                        },
                        onSelected = { quality -> onCustomOptions { it.copy(extremeQuality = quality) } }
                    )
                }
            }
        }
        Text(text.get(R.string.linearize_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text.get(R.string.page_range_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ActionSection(
    text: LocalizedText,
    isProcessing: Boolean,
    hasFiles: Boolean,
    message: String,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onClearFinished: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onStart, enabled = hasFiles && !isProcessing) {
            Text(text.get(R.string.start_compression))
        }
        OutlinedButton(onClick = onCancel, enabled = isProcessing) {
            Text(text.get(R.string.cancel))
        }
    }
    OutlinedButton(onClick = onClearFinished, enabled = !isProcessing) {
        Text(text.get(R.string.clear_finished))
    }
    if (message.isNotBlank()) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun SwitchSetting(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> ChipRow(
    entries: List<T>,
    selected: T,
    label: (T) -> String,
    onSelected: (T) -> Unit
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        entries.forEach { entry ->
            FilterChip(
                selected = entry == selected,
                onClick = { onSelected(entry) },
                label = { Text(label(entry)) }
            )
        }
    }
}

@Composable
private fun rememberLocalizedText(language: LanguageOption): LocalizedText {
    val base = LocalContext.current
    val currentConfiguration = LocalConfiguration.current
    return remember(base, currentConfiguration, language) {
        val localized = language.tag?.let { tag ->
            val config = Configuration(currentConfiguration)
            config.setLocale(Locale.forLanguageTag(tag))
            base.createConfigurationContext(config)
        } ?: base
        LocalizedText(localized)
    }
}

private class LocalizedText(private val context: Context) {
    fun get(@StringRes id: Int): String = context.getString(id)
}

private fun presetLabel(text: LocalizedText, preset: CompressionPreset): String = when (preset) {
    CompressionPreset.SAFE -> text.get(R.string.preset_safe)
    CompressionPreset.BALANCED -> text.get(R.string.preset_balanced)
    CompressionPreset.STRONG -> text.get(R.string.preset_strong)
    CompressionPreset.MAXIMUM -> text.get(R.string.preset_maximum)
    CompressionPreset.CUSTOM -> text.get(R.string.preset_custom)
}

private fun presetDescription(text: LocalizedText, preset: CompressionPreset): String = when (preset) {
    CompressionPreset.SAFE -> text.get(R.string.preset_safe_desc)
    CompressionPreset.BALANCED -> text.get(R.string.preset_balanced_desc)
    CompressionPreset.STRONG -> text.get(R.string.preset_strong_desc)
    CompressionPreset.MAXIMUM -> text.get(R.string.preset_maximum_desc)
    CompressionPreset.CUSTOM -> text.get(R.string.preset_custom_desc)
}

private fun suffixLabel(text: LocalizedText, mode: SuffixMode): String = when (mode) {
    SuffixMode.PRESET -> text.get(R.string.suffix_preset)
    SuffixMode.CUSTOM -> text.get(R.string.suffix_custom)
    SuffixMode.TIMESTAMP -> text.get(R.string.suffix_timestamp)
    SuffixMode.KEEP_NAME -> text.get(R.string.suffix_keep)
}

private fun statusLabel(text: LocalizedText, status: PdfStatus): String = when (status) {
    PdfStatus.QUEUED -> text.get(R.string.queued)
    PdfStatus.PROCESSING -> text.get(R.string.processing)
    PdfStatus.DONE -> text.get(R.string.done)
    PdfStatus.FAILED -> text.get(R.string.failed)
    PdfStatus.CANCELLED -> text.get(R.string.cancelled)
}

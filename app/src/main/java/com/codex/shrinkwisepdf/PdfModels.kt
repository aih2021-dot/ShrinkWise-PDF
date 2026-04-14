package com.codex.shrinkwisepdf

import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CompressionPreset(val suffix: String) {
    SAFE("safe"),
    BALANCED("balanced"),
    STRONG("strong"),
    MAXIMUM("maximum"),
    CUSTOM("custom")
}

enum class SuffixMode {
    PRESET,
    CUSTOM,
    TIMESTAMP,
    KEEP_NAME
}

enum class PdfStatus {
    QUEUED,
    PROCESSING,
    DONE,
    FAILED,
    CANCELLED
}

enum class LanguageOption(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    RUSSIAN("ru"),
    GERMAN("de"),
    TURKISH("tr")
}

enum class ExtremeQuality(val dpi: Int, val jpegQuality: Int) {
    READABLE(140, 58),
    COMPACT(110, 45),
    SMALLEST(90, 35)
}

data class CompressionOptions(
    val imageDpi: Int,
    val jpegQuality: Int,
    val recompressImages: Boolean,
    val convertToJpeg: Boolean,
    val removeMetadata: Boolean,
    val preserveBookmarks: Boolean,
    val preserveLinks: Boolean,
    val preserveAnnotations: Boolean,
    val preserveForms: Boolean,
    val extremeRasterMode: Boolean,
    val extremeQuality: ExtremeQuality
) {
    companion object {
        fun forPreset(preset: CompressionPreset): CompressionOptions = when (preset) {
            CompressionPreset.SAFE -> CompressionOptions(
                imageDpi = 300,
                jpegQuality = 92,
                recompressImages = false,
                convertToJpeg = false,
                removeMetadata = true,
                preserveBookmarks = true,
                preserveLinks = true,
                preserveAnnotations = true,
                preserveForms = true,
                extremeRasterMode = false,
                extremeQuality = ExtremeQuality.READABLE
            )

            CompressionPreset.BALANCED -> CompressionOptions(
                imageDpi = 160,
                jpegQuality = 76,
                recompressImages = true,
                convertToJpeg = true,
                removeMetadata = true,
                preserveBookmarks = true,
                preserveLinks = true,
                preserveAnnotations = true,
                preserveForms = true,
                extremeRasterMode = false,
                extremeQuality = ExtremeQuality.READABLE
            )

            CompressionPreset.STRONG -> CompressionOptions(
                imageDpi = 130,
                jpegQuality = 58,
                recompressImages = true,
                convertToJpeg = true,
                removeMetadata = true,
                preserveBookmarks = true,
                preserveLinks = true,
                preserveAnnotations = true,
                preserveForms = true,
                extremeRasterMode = false,
                extremeQuality = ExtremeQuality.COMPACT
            )

            CompressionPreset.MAXIMUM -> CompressionOptions(
                imageDpi = 100,
                jpegQuality = 42,
                recompressImages = true,
                convertToJpeg = true,
                removeMetadata = true,
                preserveBookmarks = true,
                preserveLinks = true,
                preserveAnnotations = true,
                preserveForms = true,
                extremeRasterMode = false,
                extremeQuality = ExtremeQuality.SMALLEST
            )

            CompressionPreset.CUSTOM -> forPreset(CompressionPreset.BALANCED)
        }
    }
}

data class PdfQueueItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val originalBytes: Long,
    val status: PdfStatus = PdfStatus.QUEUED,
    val progress: Float = 0f,
    val statusMessage: String = "",
    val result: CompressionResult? = null
)

data class CompressionResult(
    val outputUri: Uri,
    val outputName: String,
    val originalBytes: Long,
    val finalBytes: Long,
    val pageCount: Int,
    val imageCount: Int,
    val recompressedImages: Int,
    val skippedImages: Int,
    val usedExtremeRasterMode: Boolean,
    val keptOriginalBytesBecauseSmaller: Boolean,
    val warnings: List<String>
) {
    val reductionPercent: Int
        get() = if (originalBytes <= 0L) {
            0
        } else {
            (((originalBytes - finalBytes).coerceAtLeast(0L) * 100.0) / originalBytes).toInt()
        }
}

data class MainUiState(
    val files: List<PdfQueueItem> = emptyList(),
    val preset: CompressionPreset = CompressionPreset.BALANCED,
    val customOptions: CompressionOptions = CompressionOptions.forPreset(CompressionPreset.CUSTOM),
    val suffixMode: SuffixMode = SuffixMode.PRESET,
    val customSuffix: String = "_compressed",
    val outputFolderUri: Uri? = null,
    val outputFolderLabel: String = "",
    val language: LanguageOption = LanguageOption.SYSTEM,
    val isProcessing: Boolean = false,
    val message: String = ""
)

fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "Unknown"
    val units = arrayOf("B", "KB", "MB", "GB")
    var size = bytes.toDouble()
    var unit = 0
    while (size >= 1024.0 && unit < units.lastIndex) {
        size /= 1024.0
        unit += 1
    }
    return if (unit == 0) {
        "${bytes} ${units[unit]}"
    } else {
        String.format(Locale.US, "%.1f %s", size, units[unit])
    }
}

fun buildOutputName(
    displayName: String,
    preset: CompressionPreset,
    suffixMode: SuffixMode,
    customSuffix: String
): String {
    val clean = displayName.ifBlank { "document.pdf" }
    val dot = clean.lastIndexOf('.')
    val base = if (dot > 0) clean.substring(0, dot) else clean
    val extension = if (dot > 0) clean.substring(dot) else ".pdf"
    val suffix = when (suffixMode) {
        SuffixMode.PRESET -> "_${preset.suffix}"
        SuffixMode.CUSTOM -> customSuffix.ifBlank { "_compressed" }
        SuffixMode.TIMESTAMP -> "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        SuffixMode.KEEP_NAME -> ""
    }
    return "$base$suffix$extension"
}

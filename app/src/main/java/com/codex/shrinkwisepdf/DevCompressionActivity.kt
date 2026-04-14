package com.codex.shrinkwisepdf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class DevCompressionActivity : ComponentActivity() {
    private var status by mutableStateOf("Starting")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ShrinkWiseTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(getString(R.string.dev_title), style = MaterialTheme.typography.headlineSmall)
                        Text(status)
                    }
                }
            }
        }
        lifecycleScope.launch {
            runCatching { runDevelopmentCompression() }
                .onSuccess { status = getString(R.string.dev_done) }
                .onFailure { status = "${getString(R.string.dev_failed)} ${it.message.orEmpty()}" }
        }
    }

    private suspend fun runDevelopmentCompression() = withContext(Dispatchers.IO) {
        val inputName = intent.getStringExtra("inputDir") ?: "pdf-original"
        val outputName = intent.getStringExtra("outputDir") ?: "pdf-compressed"
        val presetText = intent.getStringExtra("preset") ?: "balanced"
        val extremeMode = intent.getBooleanExtra("extreme", false)
        val extremeQuality = parseExtremeQuality(intent.getStringExtra("extremeQuality"))
        val inputDir = File(getExternalFilesDir(null), inputName)
        val outputDir = File(getExternalFilesDir(null), outputName)
        outputDir.mkdirs()
        if (!inputDir.exists()) {
            throw IllegalStateException("Missing input directory: ${inputDir.absolutePath}")
        }

        val presets = parsePresets(presetText)
        val files = inputDir.listFiles { file -> file.isFile && file.extension.equals("pdf", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
        if (files.isEmpty()) {
            throw IllegalStateException("No PDFs found in ${inputDir.absolutePath}")
        }

        val compressor = PdfCompressor(applicationContext)
        val results = JSONArray()
        val started = System.currentTimeMillis()
        for (file in files) {
            for (preset in presets) {
                val options = CompressionOptions.forPreset(preset).copy(
                    extremeRasterMode = extremeMode,
                    extremeQuality = extremeQuality
                )
                val outputFileName = if (extremeMode) {
                    buildOutputName(file.name, preset, SuffixMode.CUSTOM, "_extreme_${extremeQuality.name.lowercase()}")
                } else {
                    buildOutputName(file.name, preset, SuffixMode.PRESET, "_compressed")
                }
                val presetLabel = if (extremeMode) {
                    "${preset.name.lowercase()}-${extremeQuality.name.lowercase()}-extreme"
                } else {
                    preset.name.lowercase()
                }
                status = "Compressing ${file.name} with $presetLabel"
                val row = JSONObject()
                    .put("input", file.name)
                    .put("preset", presetLabel)
                    .put("originalBytes", file.length())
                runCatching {
                    compressor.compressFile(
                        inputFile = file,
                        outputName = outputFileName,
                        outputDestination = OutputDestination.AppFolder(outputDir),
                        options = options
                    ) { _, message -> status = "${file.name}: $message" }
                }.onSuccess { result ->
                    row.put("status", "ok")
                        .put("output", result.outputName)
                        .put("finalBytes", result.finalBytes)
                        .put("reductionPercent", result.reductionPercent)
                        .put("pages", result.pageCount)
                        .put("images", result.imageCount)
                        .put("recompressedImages", result.recompressedImages)
                        .put("keptOriginalBytesBecauseSmaller", result.keptOriginalBytesBecauseSmaller)
                        .put("warnings", JSONArray(result.warnings))
                }.onFailure { error ->
                    row.put("status", "failed")
                        .put("error", error.message ?: error::class.java.simpleName)
                }
                results.put(row)
            }
        }

        val summary = JSONObject()
            .put("startedAtEpochMs", started)
            .put("finishedAtEpochMs", System.currentTimeMillis())
            .put("inputDir", inputDir.absolutePath)
            .put("outputDir", outputDir.absolutePath)
            .put("results", results)
        File(outputDir, "dev-results.json").writeText(summary.toString(2))
    }

    private fun parsePresets(raw: String): List<CompressionPreset> {
        if (raw.equals("all", ignoreCase = true)) {
            return listOf(
                CompressionPreset.SAFE,
                CompressionPreset.BALANCED,
                CompressionPreset.STRONG,
                CompressionPreset.MAXIMUM
            )
        }
        return raw.split(',')
            .mapNotNull { value ->
                CompressionPreset.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            }
            .ifEmpty { listOf(CompressionPreset.BALANCED) }
    }

    private fun parseExtremeQuality(raw: String?): ExtremeQuality {
        return ExtremeQuality.entries.firstOrNull { it.name.equals(raw.orEmpty(), ignoreCase = true) }
            ?: ExtremeQuality.SMALLEST
    }
}

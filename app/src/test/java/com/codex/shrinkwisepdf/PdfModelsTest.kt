package com.codex.shrinkwisepdf

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfModelsTest {
    @Test
    fun outputNameUsesPresetSuffixBeforeExtension() {
        val name = buildOutputName(
            displayName = "report.final.pdf",
            preset = CompressionPreset.STRONG,
            suffixMode = SuffixMode.PRESET,
            customSuffix = "_compressed"
        )

        assertEquals("report.final_strong.pdf", name)
    }

    @Test
    fun outputNameKeepsUnicodeBaseName() {
        val name = buildOutputName(
            displayName = "Методичка 1.pdf",
            preset = CompressionPreset.BALANCED,
            suffixMode = SuffixMode.CUSTOM,
            customSuffix = "_small"
        )

        assertEquals("Методичка 1_small.pdf", name)
    }
}

package com.codex.shrinkwisepdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class PdfCompressor(private val context: Context) {
    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun compressUri(
        inputUri: Uri,
        displayName: String,
        outputName: String,
        outputDestination: OutputDestination,
        options: CompressionOptions,
        onProgress: (Float, String) -> Unit
    ): CompressionResult = withContext(Dispatchers.IO) {
        val jobContext = coroutineContext
        val checkCancelled = { jobContext.ensureActive() }
        val workDir = createWorkDir()
        val inputFile = File(workDir, "input.pdf")
        onProgress(0.03f, "Copying input")
        context.contentResolver.openInputStream(inputUri)?.use { input ->
            FileOutputStream(inputFile).use { output -> input.copyTo(output) }
        } ?: throw IOException("Could not open selected PDF")
        compressFileInternal(
            inputFile = inputFile,
            displayName = displayName,
            outputName = outputName,
            outputDestination = outputDestination,
            options = options,
            workDir = workDir,
            checkCancelled = checkCancelled,
            onProgress = onProgress
        )
    }

    suspend fun compressFile(
        inputFile: File,
        outputName: String,
        outputDestination: OutputDestination,
        options: CompressionOptions,
        onProgress: (Float, String) -> Unit
    ): CompressionResult = withContext(Dispatchers.IO) {
        val jobContext = coroutineContext
        compressFileInternal(
            inputFile = inputFile,
            displayName = inputFile.name,
            outputName = outputName,
            outputDestination = outputDestination,
            options = options,
            workDir = createWorkDir(),
            checkCancelled = { jobContext.ensureActive() },
            onProgress = onProgress
        )
    }

    private fun compressFileInternal(
        inputFile: File,
        displayName: String,
        outputName: String,
        outputDestination: OutputDestination,
        options: CompressionOptions,
        workDir: File,
        checkCancelled: () -> Unit,
        onProgress: (Float, String) -> Unit
    ): CompressionResult {
        checkCancelled()
        if (!inputFile.exists() || inputFile.length() == 0L) {
            throw IOException("Input PDF is empty or unavailable: $displayName")
        }

        val optimizedFile = File(workDir, "optimized.pdf")
        val stats = if (options.extremeRasterMode) {
            onProgress(0.08f, "Rendering pages")
            rasterizeAndRebuild(inputFile, optimizedFile, options, checkCancelled, onProgress)
        } else {
            onProgress(0.08f, "Optimizing PDF objects")
            optimizeTruePdf(inputFile, optimizedFile, options, workDir, checkCancelled, onProgress)
        }

        checkCancelled()
        validatePdf(optimizedFile, stats.pageCount)

        val warnings = stats.warnings.toMutableList()
        val keepOriginal = optimizedFile.length() >= inputFile.length()
        val chosenFile = if (keepOriginal) {
            warnings += "Optimized candidate was not smaller; copied the original bytes instead."
            inputFile
        } else {
            optimizedFile
        }

        onProgress(0.92f, "Writing output")
        val writeResult = writeOutput(chosenFile, outputDestination, outputName, overwrite = false)
        validatePdfReadable(writeResult.uri, writeResult.file, stats.pageCount)
        onProgress(1f, "Done")
        return CompressionResult(
            outputUri = writeResult.uri,
            outputName = writeResult.name,
            originalBytes = inputFile.length(),
            finalBytes = writeResult.bytes,
            pageCount = stats.pageCount,
            imageCount = stats.imageCount,
            recompressedImages = stats.recompressedImages,
            skippedImages = stats.skippedImages,
            usedExtremeRasterMode = options.extremeRasterMode,
            keptOriginalBytesBecauseSmaller = keepOriginal,
            warnings = warnings
        )
    }

    private fun optimizeTruePdf(
        inputFile: File,
        outputFile: File,
        options: CompressionOptions,
        workDir: File,
        checkCancelled: () -> Unit,
        onProgress: (Float, String) -> Unit
    ): CompressionStats {
        val warnings = mutableListOf<String>()
        var imageCount = 0
        var recompressedImages = 0
        var skippedImages = 0
        val memory = MemoryUsageSetting.setupMixed(32L * 1024L * 1024L).setTempDir(workDir)

        PDDocument.load(inputFile, memory).use { document ->
            checkCancelled()
            if (document.isEncrypted) {
                throw IOException("Encrypted PDFs are not supported without a password.")
            }
            val pageCount = document.numberOfPages
            if (pageCount <= 0) {
                throw IOException("PDF has no pages.")
            }

            if (options.removeMetadata) {
                document.setDocumentInformation(PDDocumentInformation())
                document.documentCatalog.setMetadata(null)
            }
            if (!options.preserveBookmarks) {
                document.documentCatalog.setDocumentOutline(null)
            }
            if (!options.preserveForms) {
                document.documentCatalog.setAcroForm(null)
            }

            for (pageIndex in 0 until pageCount) {
                checkCancelled()
                val page = document.getPage(pageIndex)
                if (options.removeMetadata) {
                    page.setMetadata(null)
                }
                updateAnnotations(page, options)
                val resources = page.resources
                if (resources != null) {
                    val pageBox = page.mediaBox ?: PDRectangle.LETTER
                    val pageStats = optimizeResources(
                        document = document,
                        resources = resources,
                        pageWidthPoints = pageBox.width,
                        pageHeightPoints = pageBox.height,
                        options = options,
                        warnings = warnings
                    )
                    imageCount += pageStats.imageCount
                    recompressedImages += pageStats.recompressedImages
                    skippedImages += pageStats.skippedImages
                }
                onProgress(0.1f + (0.72f * (pageIndex + 1) / pageCount), "Page ${pageIndex + 1} of $pageCount")
            }

            document.save(outputFile)
            return CompressionStats(
                pageCount = pageCount,
                imageCount = imageCount,
                recompressedImages = recompressedImages,
                skippedImages = skippedImages,
                warnings = warnings
            )
        }
    }

    private fun optimizeResources(
        document: PDDocument,
        resources: PDResources,
        pageWidthPoints: Float,
        pageHeightPoints: Float,
        options: CompressionOptions,
        warnings: MutableList<String>
    ): ImageStats {
        var imageCount = 0
        var recompressedImages = 0
        var skippedImages = 0
        val names = resources.xObjectNames.toList()
        for (name in names) {
            val xObject = try {
                resources.getXObject(name)
            } catch (error: Throwable) {
                warnings += "Skipped unreadable XObject ${name.name}: ${error.message.orEmpty()}"
                skippedImages += 1
                continue
            }

            when (xObject) {
                is PDImageXObject -> {
                    imageCount += 1
                    val replacement = optimizeImage(
                        document = document,
                        image = xObject,
                        pageWidthPoints = pageWidthPoints,
                        pageHeightPoints = pageHeightPoints,
                        options = options,
                        warnings = warnings
                    )
                    if (replacement != null) {
                        resources.put(name, replacement)
                        recompressedImages += 1
                    } else {
                        skippedImages += 1
                    }
                }

                is PDFormXObject -> {
                    val childResources = xObject.resources
                    if (childResources != null) {
                        val nested = optimizeResources(
                            document = document,
                            resources = childResources,
                            pageWidthPoints = pageWidthPoints,
                            pageHeightPoints = pageHeightPoints,
                            options = options,
                            warnings = warnings
                        )
                        imageCount += nested.imageCount
                        recompressedImages += nested.recompressedImages
                        skippedImages += nested.skippedImages
                    }
                }
            }
        }
        return ImageStats(imageCount, recompressedImages, skippedImages)
    }

    private fun optimizeImage(
        document: PDDocument,
        image: PDImageXObject,
        pageWidthPoints: Float,
        pageHeightPoints: Float,
        options: CompressionOptions,
        warnings: MutableList<String>
    ): PDImageXObject? {
        if (!options.recompressImages || image.isStencil || image.isEmpty) {
            return null
        }

        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null

        return try {
            val bitmap = image.image ?: return null
            val targetSize = targetImageSize(
                sourceWidth = width,
                sourceHeight = height,
                pageWidthPoints = pageWidthPoints,
                pageHeightPoints = pageHeightPoints,
                targetDpi = options.imageDpi
            )
            val scaledBitmap = if (targetSize.first < width || targetSize.second < height) {
                Bitmap.createScaledBitmap(bitmap, targetSize.first, targetSize.second, true)
            } else {
                bitmap
            }

            val hasTransparency = scaledBitmap.hasAlpha() || image.softMask != null || image.colorKeyMask != null
            val replacement = if (options.convertToJpeg && !hasTransparency) {
                JPEGFactory.createFromImage(
                    document,
                    scaledBitmap,
                    options.jpegQuality.coerceIn(1, 100) / 100f,
                    options.imageDpi
                )
            } else if (scaledBitmap !== bitmap) {
                LosslessFactory.createFromImage(document, scaledBitmap)
            } else {
                null
            }
            if (replacement != null) {
                replacement.setMetadata(null)
            }
            if (scaledBitmap !== bitmap) scaledBitmap.recycle()
            replacement
        } catch (oom: OutOfMemoryError) {
            warnings += "Skipped a large image because the device ran out of memory."
            null
        } catch (error: Throwable) {
            warnings += "Skipped an image that could not be decoded: ${error.message.orEmpty()}"
            Log.w(TAG, "Image optimization failed", error)
            null
        }
    }

    private fun targetImageSize(
        sourceWidth: Int,
        sourceHeight: Int,
        pageWidthPoints: Float,
        pageHeightPoints: Float,
        targetDpi: Int
    ): Pair<Int, Int> {
        val pageWidthInches = max(pageWidthPoints, 1f) / 72f
        val pageHeightInches = max(pageHeightPoints, 1f) / 72f
        val maxWidth = max(1, (pageWidthInches * targetDpi).roundToInt())
        val maxHeight = max(1, (pageHeightInches * targetDpi).roundToInt())
        val scale = min(1f, min(maxWidth.toFloat() / sourceWidth, maxHeight.toFloat() / sourceHeight))
        if (scale > 0.92f) {
            return sourceWidth to sourceHeight
        }
        return max(1, (sourceWidth * scale).roundToInt()) to max(1, (sourceHeight * scale).roundToInt())
    }

    private fun rasterizeAndRebuild(
        inputFile: File,
        outputFile: File,
        options: CompressionOptions,
        checkCancelled: () -> Unit,
        onProgress: (Float, String) -> Unit
    ): CompressionStats {
        val warnings = mutableListOf(
            "Extreme raster mode was used; text search, links, forms, bookmarks, accessibility, and vector sharpness may be lost."
        )
        val quality = options.extremeQuality
        val pageBoxes = readPageBoxes(inputFile)
        ParcelFileDescriptor.open(inputFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                PDDocument().use { outputDocument ->
                    val pageCount = renderer.pageCount
                    for (pageIndex in 0 until pageCount) {
                        checkCancelled()
                        val box = pageBoxes.getOrElse(pageIndex) { PDRectangle.LETTER }
                        renderer.openPage(pageIndex).use { renderedPage ->
                            val widthPx = max(1, ((box.width / 72f) * quality.dpi).roundToInt())
                            val heightPx = max(1, ((box.height / 72f) * quality.dpi).roundToInt())
                            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                            Canvas(bitmap).drawColor(Color.WHITE)
                            renderedPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val pdfPage = PDPage(PDRectangle(box.width, box.height))
                            outputDocument.addPage(pdfPage)
                            val image = JPEGFactory.createFromImage(
                                outputDocument,
                                bitmap,
                                quality.jpegQuality.coerceIn(1, 100) / 100f,
                                quality.dpi
                            )
                            PDPageContentStream(outputDocument, pdfPage).use { content ->
                                content.drawImage(image, 0f, 0f, box.width, box.height)
                            }
                            bitmap.recycle()
                        }
                        onProgress(0.1f + (0.75f * (pageIndex + 1) / pageCount), "Raster page ${pageIndex + 1} of $pageCount")
                    }
                    outputDocument.save(outputFile)
                    return CompressionStats(
                        pageCount = pageCount,
                        imageCount = pageCount,
                        recompressedImages = pageCount,
                        skippedImages = 0,
                        warnings = warnings
                    )
                }
            }
        }
    }

    private fun readPageBoxes(inputFile: File): List<PDRectangle> {
        return try {
            PDDocument.load(inputFile).use { document ->
                (0 until document.numberOfPages).map { index ->
                    document.getPage(index).mediaBox ?: PDRectangle.LETTER
                }
            }
        } catch (error: Throwable) {
            listOf(PDRectangle.LETTER)
        }
    }

    private fun updateAnnotations(page: PDPage, options: CompressionOptions) {
        if (!options.preserveAnnotations) {
            page.setAnnotations(emptyList<PDAnnotation>())
            return
        }
        if (!options.preserveLinks) {
            val filtered = page.annotations.filterNot { annotation -> annotation is PDAnnotationLink }
            page.setAnnotations(filtered)
        }
    }

    private fun validatePdf(file: File, expectedPages: Int) {
        PDDocument.load(file).use { document ->
            if (document.isEncrypted) {
                throw IOException("Output validation failed because the PDF is encrypted.")
            }
            if (document.numberOfPages != expectedPages) {
                throw IOException("Output validation failed: expected $expectedPages pages, found ${document.numberOfPages}.")
            }
        }
    }

    private fun validatePdfReadable(uri: Uri, file: File?, expectedPages: Int) {
        if (file != null) {
            validatePdf(file, expectedPages)
            return
        }
        val temp = File(createWorkDir(), "validate.pdf")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(temp).use { output -> input.copyTo(output) }
        } ?: throw IOException("Could not validate written output.")
        validatePdf(temp, expectedPages)
    }

    private fun writeOutput(
        sourceFile: File,
        destination: OutputDestination,
        requestedName: String,
        overwrite: Boolean
    ): OutputWriteResult {
        return when (destination) {
            is OutputDestination.AppFolder -> {
                destination.folder.mkdirs()
                val finalFile = chooseUniqueFile(destination.folder, requestedName, overwrite)
                FileInputStream(sourceFile).use { input ->
                    FileOutputStream(finalFile, false).use { output -> input.copyTo(output) }
                }
                OutputWriteResult(Uri.fromFile(finalFile), finalFile.name, finalFile.length(), finalFile)
            }

            is OutputDestination.SafFolder -> {
                val tree = DocumentFile.fromTreeUri(context, destination.treeUri)
                    ?: throw IOException("Output folder is no longer available.")
                val outputName = chooseSafName(tree, requestedName, overwrite)
                val target = tree.createFile("application/pdf", outputName)
                    ?: throw IOException("Could not create output PDF in the selected folder.")
                context.contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(output) }
                } ?: throw IOException("Could not write output PDF.")
                OutputWriteResult(target.uri, target.name ?: outputName, sourceFile.length(), null)
            }
        }
    }

    private fun chooseUniqueFile(folder: File, requestedName: String, overwrite: Boolean): File {
        val safeName = requestedName.ifBlank { "compressed.pdf" }
        val candidate = File(folder, safeName)
        if (!candidate.exists() || overwrite) return candidate
        val base = safeName.substringBeforeLast('.', safeName)
        val extension = safeName.substringAfterLast('.', "pdf")
        for (index in 1..999) {
            val next = File(folder, "$base-$index.$extension")
            if (!next.exists()) return next
        }
        return File(folder, "${base}-${System.currentTimeMillis()}.$extension")
    }

    private fun chooseSafName(tree: DocumentFile, requestedName: String, overwrite: Boolean): String {
        val safeName = requestedName.ifBlank { "compressed.pdf" }
        val existing = tree.findFile(safeName)
        if (existing == null) return safeName
        if (overwrite && existing.delete()) return safeName
        val base = safeName.substringBeforeLast('.', safeName)
        val extension = safeName.substringAfterLast('.', "pdf")
        for (index in 1..999) {
            val next = "$base-$index.$extension"
            if (tree.findFile(next) == null) return next
        }
        return "$base-${System.currentTimeMillis()}.$extension"
    }

    private fun createWorkDir(): File {
        val folder = File(context.cacheDir, "pdf-work-${System.nanoTime()}")
        folder.mkdirs()
        return folder
    }

    companion object {
        private const val TAG = "PdfCompressor"

        fun defaultOutputFolder(context: Context): File {
            val documents = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            return File(documents, "ShrinkWise PDF")
        }
    }
}

sealed class OutputDestination {
    data class SafFolder(val treeUri: Uri) : OutputDestination()
    data class AppFolder(val folder: File) : OutputDestination()
}

private data class CompressionStats(
    val pageCount: Int,
    val imageCount: Int,
    val recompressedImages: Int,
    val skippedImages: Int,
    val warnings: List<String>
)

private data class ImageStats(
    val imageCount: Int,
    val recompressedImages: Int,
    val skippedImages: Int
)

private data class OutputWriteResult(
    val uri: Uri,
    val name: String,
    val bytes: Long,
    val file: File?
)

private val PDDocument.numberOfPages: Int
    get() = getNumberOfPages()

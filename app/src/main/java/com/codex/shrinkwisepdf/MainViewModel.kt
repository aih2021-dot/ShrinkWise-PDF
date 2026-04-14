package com.codex.shrinkwisepdf

import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val compressor = PdfCompressor(application.applicationContext)
    private val preferences = application.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private var compressionJob: Job? = null

    private val _uiState = MutableStateFlow(
        MainUiState(
            language = runCatching {
                LanguageOption.valueOf(preferences.getString("language", LanguageOption.SYSTEM.name) ?: LanguageOption.SYSTEM.name)
            }.getOrDefault(LanguageOption.SYSTEM)
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState

    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val resolver = getApplication<Application>().contentResolver
        val newItems = uris.distinct().map { uri ->
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val metadata = queryMetadata(uri)
            PdfQueueItem(
                id = System.nanoTime() + uri.hashCode(),
                uri = uri,
                displayName = metadata.name,
                originalBytes = metadata.size
            )
        }
        _uiState.update { state ->
            val existingUris = state.files.map { it.uri }.toSet()
            state.copy(
                files = state.files + newItems.filterNot { it.uri in existingUris },
                message = ""
            )
        }
    }

    fun removeFile(id: Long) {
        if (_uiState.value.isProcessing) return
        _uiState.update { state -> state.copy(files = state.files.filterNot { it.id == id }) }
    }

    fun setPreset(preset: CompressionPreset) {
        _uiState.update { state -> state.copy(preset = preset) }
    }

    fun setSuffixMode(mode: SuffixMode) {
        _uiState.update { state -> state.copy(suffixMode = mode) }
    }

    fun setCustomSuffix(suffix: String) {
        _uiState.update { state -> state.copy(customSuffix = suffix) }
    }

    fun updateCustomOptions(transform: (CompressionOptions) -> CompressionOptions) {
        _uiState.update { state ->
            val base = if (state.preset == CompressionPreset.CUSTOM) {
                state.customOptions
            } else {
                CompressionOptions.forPreset(state.preset)
            }
            state.copy(
                preset = CompressionPreset.CUSTOM,
                customOptions = transform(base)
            )
        }
    }

    fun setOutputFolder(uri: Uri) {
        val resolver = getApplication<Application>().contentResolver
        runCatching {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val label = DocumentFile.fromTreeUri(getApplication(), uri)?.name ?: uri.lastPathSegment.orEmpty()
        _uiState.update { state ->
            state.copy(outputFolderUri = uri, outputFolderLabel = label, message = "")
        }
    }

    fun setLanguage(language: LanguageOption) {
        preferences.edit().putString("language", language.name).apply()
        _uiState.update { state -> state.copy(language = language) }
    }

    fun startCompression() {
        if (compressionJob?.isActive == true) return
        val snapshot = _uiState.value
        if (snapshot.files.isEmpty()) {
            _uiState.update { state -> state.copy(message = "Select at least one PDF first.") }
            return
        }

        compressionJob = viewModelScope.launch {
            val options = effectiveOptions(snapshot)
            val destination = snapshot.outputFolderUri?.let { OutputDestination.SafFolder(it) }
                ?: OutputDestination.AppFolder(PdfCompressor.defaultOutputFolder(getApplication()))
            _uiState.update { state ->
                state.copy(
                    isProcessing = true,
                    files = state.files.map {
                        it.copy(status = PdfStatus.QUEUED, progress = 0f, statusMessage = "", result = null)
                    },
                    message = ""
                )
            }

            for (item in snapshot.files) {
                try {
                    updateFile(item.id) {
                        it.copy(status = PdfStatus.PROCESSING, progress = 0f, statusMessage = "Starting")
                    }
                    val outputName = buildOutputName(
                        displayName = item.displayName,
                        preset = snapshot.preset,
                        suffixMode = snapshot.suffixMode,
                        customSuffix = snapshot.customSuffix
                    )
                    val result = compressor.compressUri(
                        inputUri = item.uri,
                        displayName = item.displayName,
                        outputName = outputName,
                        outputDestination = destination,
                        options = options
                    ) { progress, message ->
                        updateFile(item.id) {
                            it.copy(progress = progress.coerceIn(0f, 1f), statusMessage = message)
                        }
                    }
                    updateFile(item.id) {
                        it.copy(
                            status = PdfStatus.DONE,
                            progress = 1f,
                            statusMessage = "Done",
                            result = result
                        )
                    }
                } catch (cancelled: CancellationException) {
                    updateFile(item.id) {
                        it.copy(status = PdfStatus.CANCELLED, statusMessage = "Cancelled")
                    }
                    throw cancelled
                } catch (error: Throwable) {
                    updateFile(item.id) {
                        it.copy(
                            status = PdfStatus.FAILED,
                            progress = 0f,
                            statusMessage = error.message ?: error::class.java.simpleName
                        )
                    }
                }
            }
            _uiState.update { state -> state.copy(isProcessing = false, message = "Compression finished.") }
        }.also { job ->
            job.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    _uiState.update { state ->
                        state.copy(
                            isProcessing = false,
                            message = "Compression cancelled.",
                            files = state.files.map {
                                if (it.status == PdfStatus.PROCESSING) it.copy(status = PdfStatus.CANCELLED) else it
                            }
                        )
                    }
                }
            }
        }
    }

    fun cancelCompression() {
        compressionJob?.cancel()
    }

    fun clearFinished() {
        if (_uiState.value.isProcessing) return
        _uiState.update { state ->
            state.copy(files = state.files.filter { it.status == PdfStatus.QUEUED || it.status == PdfStatus.PROCESSING })
        }
    }

    fun defaultOutputFolderName(): String {
        return PdfCompressor.defaultOutputFolder(getApplication()).absolutePath
    }

    private fun updateFile(id: Long, transform: (PdfQueueItem) -> PdfQueueItem) {
        _uiState.update { state ->
            state.copy(files = state.files.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun effectiveOptions(state: MainUiState): CompressionOptions {
        return if (state.preset == CompressionPreset.CUSTOM) {
            state.customOptions
        } else {
            CompressionOptions.forPreset(state.preset)
        }
    }

    private fun queryMetadata(uri: Uri): FileMetadata {
        val resolver = getApplication<Application>().contentResolver
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) {
                return FileMetadata(uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf", 0L)
            }
            val name = cursor.stringColumn(OpenableColumns.DISPLAY_NAME)
            val size = cursor.longColumn(OpenableColumns.SIZE)
            return FileMetadata(
                name = name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf",
                size = size ?: 0L
            )
        }
        return FileMetadata(uri.lastPathSegment?.substringAfterLast('/') ?: "document.pdf", 0L)
    }

    private fun Cursor.stringColumn(columnName: String): String? {
        val index = getColumnIndex(columnName)
        if (index < 0) return null
        return getString(index)
    }

    private fun Cursor.longColumn(columnName: String): Long? {
        val index = getColumnIndex(columnName)
        if (index < 0 || isNull(index)) return null
        return getLong(index)
    }

    private data class FileMetadata(val name: String, val size: Long)
}

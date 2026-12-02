package com.example.linkdownloader

import android.app.Application
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.resume

enum class OutputFormat { MP4, MP3 }

enum class Quality(val bitrate: Int?) {
    HIGH(320),
    MEDIUM(null),
    LOW(128);

    fun label(format: OutputFormat): String = when {
        format == OutputFormat.MP3 && this == HIGH -> "320kbps"
        format == OutputFormat.MP3 -> "128kbps"
        this == HIGH -> "عالية · 1080p"
        this == MEDIUM -> "متوسطة · 720p"
        else -> "منخفضة · 480p"
    }

    companion object {
        fun options(format: OutputFormat): List<Quality> =
            if (format == OutputFormat.MP3) listOf(HIGH, LOW) else entries
    }
}

data class DownloadUiState(
    val url: String = "",
    val format: OutputFormat = OutputFormat.MP4,
    val quality: Quality = Quality.HIGH,
    val progress: Float = 0f,
    val isBusy: Boolean = false,
    val statusMessage: String = "بانتظار رابط الملف."
)

class DownloadViewModel(application: Application) : AndroidViewModel(application) {
    private val downloadManager =
        application.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val _uiState = MutableStateFlow(DownloadUiState())
    val uiState: StateFlow<DownloadUiState> = _uiState.asStateFlow()
    private var downloadJob: Job? = null
    private var downloadId: Long? = null

    fun updateUrl(url: String) = _uiState.update { it.copy(url = url) }

    fun updateFormat(format: OutputFormat) = _uiState.update {
        it.copy(
            format = format,
            quality = if (format == OutputFormat.MP3 && it.quality == Quality.MEDIUM) {
                Quality.HIGH
            } else {
                it.quality
            }
        )
    }

    fun updateQuality(quality: Quality) = _uiState.update { it.copy(quality = quality) }

    fun startDownload() {
        if (_uiState.value.isBusy) return
        val url = _uiState.value.url.trim()
        val parsed = runCatching { URI(url) }.getOrNull()
        val scheme = parsed?.scheme?.lowercase()
        val host = parsed?.host?.lowercase()?.trimEnd('.')
        if (scheme !in setOf("http", "https") || host.isNullOrBlank()) {
            showError("يرجى إدخال رابط مباشر صالح يبدأ بـ http أو https.")
            return
        }
        if (
            host == "youtu.be" || host == "youtube.com" ||
            host.endsWith(".youtube.com") || host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
        ) {
            showError("هذا رابط صفحة فيديو وليس رابط ملف مباشر. أدخل رابط الملف المباشر.")
            return
        }

        val initialState = _uiState.value
        _uiState.update {
            it.copy(progress = 0f, isBusy = true, statusMessage = "جارٍ بدء التحميل…")
        }
        downloadJob = viewModelScope.launch {
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                    .setTitle("محمّل الروابط")
                    .setDescription("جارٍ تنزيل الملف")
                    .setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    )
                    .setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        suggestedFileName(url)
                    )
                val id = downloadManager.enqueue(request)
                downloadId = id
                val downloadedUri = awaitDownload(id)
                if (initialState.format == OutputFormat.MP4) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            progress = 1f,
                            statusMessage = "اكتمل التحميل بنجاح."
                        )
                    }
                } else {
                    convertToMp3(downloadedUri, id, initialState.quality.bitrate ?: 320)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "حدث خطأ أثناء العملية: ${error.message ?: "يرجى المحاولة مجدداً."}"
                    )
                }
            } finally {
                downloadId = null
            }
        }
    }

    fun cancelDownload() {
        downloadId?.let { downloadManager.remove(it) }
        downloadJob?.cancel()
        downloadJob = null
        _uiState.update {
            it.copy(isBusy = false, statusMessage = "تم إلغاء العملية.")
        }
    }

    private suspend fun awaitDownload(id: Long): Uri {
        while (true) {
            val query = DownloadManager.Query().setFilterById(id)
            downloadManager.query(query)?.use { cursor ->
                if (!cursor.moveToFirst()) error("تعذّر العثور على عملية التحميل.")
                val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val downloaded = cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                )
                val total = cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                )
                when (status) {
                    DownloadManager.STATUS_PENDING -> setStatus("بانتظار بدء التحميل.")
                    DownloadManager.STATUS_RUNNING -> {
                        setProgress(if (total > 0) downloaded.toFloat() / total else 0f)
                        setStatus("جارٍ تنزيل الملف…")
                    }
                    DownloadManager.STATUS_PAUSED -> setStatus("التحميل متوقف مؤقتاً.")
                    DownloadManager.STATUS_FAILED -> {
                        val reason = cursor.getInt(
                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                        )
                        error("فشل التحميل (رمز الخطأ $reason).")
                    }
                    DownloadManager.STATUS_SUCCESSFUL ->
                        return downloadManager.getUriForDownloadedFile(id)
                            ?: error("تعذّر الوصول إلى الملف بعد اكتمال التحميل.")
                }
            } ?: error("تعذّر قراءة حالة التحميل.")
            delay(400)
        }
    }

    private suspend fun convertToMp3(inputUri: Uri, id: Long, bitrate: Int) {
        setStatus("جارٍ تجهيز الملف للتحويل…")
        val context = getApplication<Application>()
        val input = File(context.cacheDir, "source-$id.mp4")
        val output = File(context.cacheDir, "converted-$id.mp3")
        try {
            withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(inputUri).use { stream ->
                    requireNotNull(stream) { "تعذّر قراءة الملف الذي تم تنزيله." }
                    input.outputStream().use(stream::copyTo)
                }
            }
            val durationMs = withContext(Dispatchers.IO) {
                MediaMetadataRetriever().run {
                    try {
                        setDataSource(input.absolutePath)
                        extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                    } finally {
                        release()
                    }
                }
            }
            setProgress(0f)
            setStatus("جارٍ تحويل الملف إلى MP3…")
            val success = runFfmpeg(input, output, bitrate, durationMs)
            if (!success || !output.exists() || output.length() == 0L) {
                error(
                    "فشل تحويل الملف إلى MP3؛ قد يفتقر إصدار FFmpeg إلى دعم libmp3lame."
                )
            }
            saveMp3(context, output, suggestedFileName(_uiState.value.url).substringBeforeLast('.') + ".mp3")
            downloadManager.remove(id)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    progress = 1f,
                    statusMessage = "اكتمل التحميل والتحويل بنجاح."
                )
            }
        } finally {
            input.delete()
            output.delete()
        }
    }

    private suspend fun runFfmpeg(
        input: File,
        output: File,
        bitrate: Int,
        durationMs: Long
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val session = FFmpegKit.executeWithArgumentsAsync(
            arrayOf(
                "-y", "-i", input.absolutePath, "-vn", "-c:a", "libmp3lame",
                "-b:a", "${bitrate}k", output.absolutePath
            ),
            { completed ->
                if (continuation.isActive) {
                    val returnCode = completed.returnCode
                    continuation.resume(returnCode != null && ReturnCode.isSuccess(returnCode))
                }
            },
            null,
            { statistics ->
                if (durationMs > 0 && continuation.isActive) {
                    val ratio = (statistics.time.toFloat() / durationMs).coerceIn(0f, 1f)
                    setProgress(ratio)
                    setStatus("جارٍ تحويل الملف إلى MP3…")
                }
            }
        )
        continuation.invokeOnCancellation { FFmpegKit.cancel(session.sessionId) }
    }

    private suspend fun saveMp3(context: Context, source: File, fileName: String) {
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "audio/mpeg")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = requireNotNull(
                    context.contentResolver.insert(
                        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        values
                    )
                ) { "تعذّر حفظ ملف MP3." }
                try {
                    context.contentResolver.openOutputStream(uri).use { output ->
                        requireNotNull(output) { "تعذّر فتح ملف MP3 للحفظ." }
                        source.inputStream().use { it.copyTo(output) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                } catch (error: Exception) {
                    context.contentResolver.delete(uri, null, null)
                    throw error
                }
            } else {
                val directory =
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!directory.exists() && !directory.mkdirs()) error("تعذّر إنشاء مجلد التنزيلات.")
                val destination = File(directory, fileName)
                source.copyTo(destination, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destination.absolutePath),
                    arrayOf("audio/mpeg"),
                    null
                )
            }
        }
    }

    private fun suggestedFileName(url: String): String {
        val name = Uri.parse(url).lastPathSegment
            ?.substringBefore('?')
            ?.takeIf { it.isNotBlank() && it.matches(Regex("[\\w.-]+")) }
            ?: "download-${System.currentTimeMillis()}.mp4"
        return if (name.contains('.')) name else "$name.mp4"
    }

    private fun setProgress(progress: Float) = _uiState.update {
        it.copy(progress = progress.coerceIn(0f, 1f))
    }

    private fun setStatus(message: String) = _uiState.update { it.copy(statusMessage = message) }

    private fun showError(message: String) {
        _uiState.update { it.copy(isBusy = false, statusMessage = message) }
    }
}

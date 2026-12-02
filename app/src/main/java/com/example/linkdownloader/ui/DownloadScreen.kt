package com.example.linkdownloader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.linkdownloader.DownloadFormat
import com.example.linkdownloader.DownloadStatus
import com.example.linkdownloader.DownloadViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(viewModel: DownloadViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val qualities = if (state.format == DownloadFormat.MP4) {
        listOf("1080p", "720p", "480p")
    } else {
        listOf("320", "128")
    }
    var menuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(title = { Text("محمّل الروابط") })
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = state.url,
                onValueChange = viewModel::updateUrl,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("رابط الملف المباشر") },
                placeholder = { Text("https://example.com/video.mp4") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                trailingIcon = {
                    TextButton(onClick = {
                        clipboard.getText()?.text?.let(viewModel::updateUrl)
                    }) {
                        Text("لصق")
                    }
                }
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf(DownloadFormat.MP4, DownloadFormat.MP3).forEachIndexed { index, format ->
                    SegmentedButton(
                        selected = state.format == format,
                        onClick = { viewModel.selectFormat(format) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2)
                    ) {
                        Text(if (format == DownloadFormat.MP4) "فيديو MP4" else "صوت MP3")
                    }
                }
            }

            ExposedDropdownMenuBox(
                expanded = menuExpanded,
                onExpandedChange = { menuExpanded = !menuExpanded }
            ) {
                OutlinedTextField(
                    value = when (state.quality) {
                        "1080p" -> "عالية (1080p)"
                        "720p" -> "متوسطة (720p)"
                        "480p" -> "منخفضة (480p)"
                        "320" -> "320 كيلوبت/ث"
                        else -> "128 كيلوبت/ث"
                    },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("الجودة") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(menuExpanded) },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    qualities.forEach { quality ->
                        val label = when (quality) {
                            "1080p" -> "عالية (1080p)"
                            "720p" -> "متوسطة (720p)"
                            "480p" -> "منخفضة (480p)"
                            else -> "$quality كيلوبت/ث"
                        }
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                viewModel.selectQuality(quality)
                                menuExpanded = false
                            }
                        )
                    }
                }
            }
            Text(
                if (state.format == DownloadFormat.MP4) {
                    "الجودة لا تغيّر الملف عند استخدام رابط مباشر."
                } else {
                    "تُحدّد الجودة معدل بت الصوت لملف MP3."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = viewModel::startDownload,
                    enabled = !state.isBusy && state.url.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("بدء التحميل")
                }
                if (state.isBusy) {
                    TextButton(onClick = viewModel::cancelDownload) {
                        Text("إلغاء")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(statusTitle(state.status), style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("${(state.progress * 100).toInt()}٪")
                    Text(state.message)
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

private fun statusTitle(status: DownloadStatus): String = when (status) {
    DownloadStatus.WAITING -> "بانتظار التحميل"
    DownloadStatus.DOWNLOADING -> "جارٍ التحميل"
    DownloadStatus.CONVERTING -> "جارٍ التحويل"
    DownloadStatus.DONE -> "اكتمل"
    DownloadStatus.ERROR -> "حدث خطأ"
    DownloadStatus.CANCELLED -> "تم الإلغاء"
}

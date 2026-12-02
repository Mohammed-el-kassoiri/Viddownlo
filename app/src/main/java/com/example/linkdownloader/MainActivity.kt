package com.example.linkdownloader

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (permissions.isNotEmpty()) {
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}.launch(
                permissions.toTypedArray()
            )
        }

        setContent {
            LinkDownloaderTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    DownloadScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadScreen(downloadViewModel: DownloadViewModel = viewModel()) {
    val state by downloadViewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var expanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("محمّل الروابط") },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors()
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = state.url,
                onValueChange = downloadViewModel::updateUrl,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("رابط ملف مباشر أو فيديو YouTube") },
                placeholder = { Text("https://example.com/file.mp4") },
                singleLine = true,
                trailingIcon = {
                    TextButton(onClick = {
                        clipboard.getText()?.text?.let(downloadViewModel::updateUrl)
                    }) {
                        Text("لصق")
                    }
                }
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("نوع الملف", style = MaterialTheme.typography.titleMedium)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    OutputFormat.entries.forEachIndexed { index, format ->
                        SegmentedButton(
                            selected = state.format == format,
                            onClick = { downloadViewModel.updateFormat(format) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = OutputFormat.entries.size
                            )
                        ) {
                            Text(if (format == OutputFormat.MP4) "فيديو MP4" else "صوت MP3")
                        }
                    }
                }
            }

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded }
            ) {
                OutlinedTextField(
                    value = state.quality.label(state.format),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("الجودة / معدل البت") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false }
                ) {
                    Quality.options(state.format).forEach { quality ->
                        DropdownMenuItem(
                            text = { Text(quality.label(state.format)) },
                            onClick = {
                                downloadViewModel.updateQuality(quality)
                                expanded = false
                            }
                        )
                    }
                }
            }
            Text(
                if (state.format == OutputFormat.MP4) {
                    "الروابط المباشرة تُحفظ كما هي. لفيديوهات YouTube يُنزّل التطبيق أفضل صيغة متاحة ضمن الجودة المحددة."
                } else {
                    "يحدد هذا الخيار معدل بت ملف MP3 الناتج من الرابط المباشر أو فيديو YouTube."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = downloadViewModel::startDownload,
                    enabled = !state.isBusy && state.url.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("بدء التحميل")
                }
                if (state.isBusy) {
                    TextButton(
                        onClick = downloadViewModel::cancelDownload,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    ) {
                        Text("إلغاء")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("حالة التحميل", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("${(state.progress * 100).toInt()}٪")
                    Text(state.statusMessage, textAlign = TextAlign.Start)
                }
            }
        }
    }
}

@Composable
private fun LinkDownloaderTheme(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val darkTheme = androidx.compose.foundation.isSystemInDarkTheme()
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) {
            androidx.compose.material3.dynamicDarkColorScheme(context)
        } else {
            androidx.compose.material3.dynamicLightColorScheme(context)
        }
    } else if (darkTheme) {
        androidx.compose.material3.darkColorScheme()
    } else {
        androidx.compose.material3.lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

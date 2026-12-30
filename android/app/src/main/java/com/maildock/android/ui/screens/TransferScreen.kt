package com.maildock.android.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.maildock.android.transfer.MAX_SEALED_JSON_BYTES
import com.maildock.android.transfer.QrAcceptResult
import com.maildock.android.transfer.QrChunkCollector
import com.maildock.android.transfer.QrScanProgress
import com.maildock.android.transfer.generateTransferPassphrase
import com.maildock.android.transfer.reconcileSelectedAccountIds
import com.maildock.android.transfer.validatePastedSealedJson
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.LiquidGlassDialogSurface
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.components.LocalFloatingNavBarClearance
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.copySensitiveTextToClipboard
import com.maildock.android.ui.util.parseComposeColor
import com.maildock.android.ui.util.renderQrImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.maildock_uniffi.FfiAccountSummary
import uniffi.maildock_uniffi.FfiImportReport
import java.util.concurrent.Executors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferScreen(
    viewModel: MailDockViewModel,
    showBackButton: Boolean = false,
    onBack: () -> Unit = {},
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var pendingSealedJson by remember { mutableStateOf<String?>(null) }
    var importReport by remember { mutableStateOf<FfiImportReport?>(null) }
    var importing by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        LiquidGlassTopBar(
            navigationIcon = if (showBackButton) {
                {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            } else {
                null
            },
            title = { Text("多端加密同步", style = MaterialTheme.typography.titleLarge) },
        )

        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("扫码导入") },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text(".mdock 文件与导出") },
            )
        }

        if (importReport != null) {
            ImportReportCard(
                report = importReport!!,
                onDismiss = { importReport = null },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }

        when (selectedTab) {
            0 -> QrScanImportTab(
                viewModel = viewModel,
                paused = pendingSealedJson != null || importing,
                onDecodedSealedJson = { sealed -> pendingSealedJson = sealed },
            )
            1 -> FileAndExportTab(
                viewModel = viewModel,
                onLoadedSealedJson = { sealed -> pendingSealedJson = sealed },
            )
        }
    }

    if (pendingSealedJson != null) {
        ImportPassphraseDialog(
            importing = importing,
            onDismiss = { if (!importing) pendingSealedJson = null },
            onConfirm = { passphrase, updateExisting ->
                val sealed = pendingSealedJson ?: return@ImportPassphraseDialog
                scope.launch {
                    importing = true
                    val res = viewModel.importEncryptedConfig(sealed, passphrase, updateExisting)
                    importing = false
                    res.onSuccess { report ->
                        pendingSealedJson = null
                        importReport = report
                        viewModel.emitSnackbar("导入完成：新增 ${report.added} 个，更新 ${report.updated} 个")
                    }.onFailure { err ->
                        viewModel.emitSnackbar("导入失败：${viewModel.friendlyError(err)}")
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QrScanImportTab(
    viewModel: MailDockViewModel,
    paused: Boolean,
    onDecodedSealedJson: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = MailDockThemeTokens.colors

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) permissionDeniedOnce = true
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val collector = remember { QrChunkCollector() }
    var progress by remember { mutableStateOf(collector.progress) }
    var scanHint by remember { mutableStateOf("对准电脑端 MailDock 显示的同步二维码（支持多片乱序扫描）") }
    var decoding by remember { mutableStateOf(false) }
    val bottomClearance = LocalFloatingNavBarClearance.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomClearance + 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!hasCameraPermission) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(1.dp, tokens.subtleBorder),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp),
                    )
                    Text("需要相机权限扫描二维码", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "相机仅用于在本地实时解码电脑端生成的加密同步二维码，不会拍照或上传任何画面。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("授予相机权限")
                        }
                        if (permissionDeniedOnce) {
                            OutlinedButton(onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}"),
                                        ),
                                    )
                                }
                            }) {
                                Text("打开系统设置")
                            }
                        }
                    }
                }
            }
            return@Column
        }

        // CameraX Preview Container
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            CameraXQrScannerView(
                enabled = !paused && !decoding && !progress.isComplete,
                onQrDecoded = { raw ->
                    when (val result = collector.accept(raw)) {
                        is QrAcceptResult.Accepted -> {
                            progress = result.progress
                            scanHint = if (result.progress.isComplete) {
                                "全部二维码已收集完成，正在组装…"
                            } else {
                                "已扫描 ${result.progress.scannedCount} / ${result.progress.totalCount} 张二维码"
                            }
                            if (result.progress.isComplete) {
                                decoding = true
                                scope.launch {
                                    val res = viewModel.decodeQrChunks(result.progress.chunks)
                                    decoding = false
                                    res.onSuccess { sealed ->
                                        onDecodedSealedJson(sealed)
                                        progress = collector.reset()
                                        scanHint = "已解码同步包，请输入口令解密导入"
                                    }.onFailure { err ->
                                        progress = collector.reset()
                                        scanHint = "组装失败，请重新扫描"
                                        viewModel.emitSnackbar("二维码解码失败：${viewModel.friendlyError(err)}")
                                    }
                                }
                            }
                        }
                        is QrAcceptResult.ResetAndAccepted -> {
                            progress = result.progress
                            scanHint = "检测到新的同步批次，已重新计片（${result.progress.scannedCount}/${result.progress.totalCount}）"
                            if (result.progress.isComplete) {
                                decoding = true
                                scope.launch {
                                    val res = viewModel.decodeQrChunks(result.progress.chunks)
                                    decoding = false
                                    res.onSuccess { sealed ->
                                        onDecodedSealedJson(sealed)
                                        progress = collector.reset()
                                    }.onFailure { err ->
                                        progress = collector.reset()
                                        viewModel.emitSnackbar("二维码解码失败：${viewModel.friendlyError(err)}")
                                    }
                                }
                            }
                        }
                        is QrAcceptResult.Duplicate -> Unit
                        is QrAcceptResult.Invalid -> {
                            scanHint = result.reason
                        }
                    }
                },
            )
            if (decoding) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("正在组装加密包…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Progress card & chunk pills
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
            border = BorderStroke(1.dp, tokens.subtleBorder),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (progress.totalCount > 0) {
                            "已扫描 ${progress.scannedCount} / ${progress.totalCount} 张二维码"
                        } else {
                            "等待扫描同步二维码"
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (progress.scannedCount > 0) {
                        TextButton(onClick = {
                            progress = collector.reset()
                            scanHint = "已重置，请重新对准二维码"
                        }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("重置")
                        }
                    }
                }

                if (progress.totalCount > 0) {
                    LinearProgressIndicator(
                        progress = { progress.scannedCount.toFloat() / progress.totalCount.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (idx in 1..progress.totalCount) {
                            val done = idx in progress.scannedIndices
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (done) tokens.otpContainer else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(
                                    1.dp,
                                    if (done) tokens.otpAccent else tokens.subtleBorder,
                                ),
                            ) {
                                Text(
                                    text = if (done) "#$idx ✓" else "#$idx",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (done) tokens.otpOnContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                Text(
                    text = scanHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CameraXQrScannerView(
    enabled: Boolean,
    onQrDecoded: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                ),
            )
        }
    }
    var currentEnabled by remember { mutableStateOf(enabled) }
    currentEnabled = enabled

    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cameraProvider?.unbindAll() }
            analysisExecutor.shutdown()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener(
                {
                    val provider = runCatching { providerFuture.get() }.getOrNull() ?: return@addListener
                    cameraProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        decodeQrFrame(imageProxy, reader, currentEnabled) { decoded ->
                            ContextCompat.getMainExecutor(ctx).execute {
                                onQrDecoded(decoded)
                            }
                        }
                    }
                    runCatching {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                    }
                },
                ContextCompat.getMainExecutor(ctx),
            )
            previewView
        },
    )
}

private fun decodeQrFrame(
    imageProxy: ImageProxy,
    reader: MultiFormatReader,
    enabled: Boolean,
    onDecoded: (String) -> Unit,
) {
    try {
        if (!enabled) return
        val yPlane = imageProxy.planes.firstOrNull() ?: return
        val width = imageProxy.width
        val height = imageProxy.height
        val rowStride = yPlane.rowStride
        val buffer = yPlane.buffer
        buffer.rewind()

        val yBytes = ByteArray(width * height)
        if (rowStride == width) {
            buffer.get(yBytes)
        } else {
            val row = ByteArray(rowStride)
            for (r in 0 until height) {
                val remaining = buffer.remaining()
                if (remaining < width) break
                val toRead = minOf(rowStride, remaining)
                buffer.get(row, 0, toRead)
                System.arraycopy(row, 0, yBytes, r * width, width)
            }
        }

        val source = PlanarYUVLuminanceSource(
            yBytes,
            width,
            height,
            0,
            0,
            width,
            height,
            false,
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val text = runCatching { reader.decodeWithState(bitmap).text }.getOrNull()
        reader.reset()
        if (!text.isNullOrBlank()) {
            onDecoded(text)
        }
    } finally {
        imageProxy.close()
    }
}

@Composable
private fun FileAndExportTab(
    viewModel: MailDockViewModel,
    onLoadedSealedJson: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = MailDockThemeTokens.colors
    val accounts by viewModel.accounts.collectAsState()

    var showPasteImport by remember { mutableStateOf(false) }
    var pastedSealedJson by remember { mutableStateOf("") }
    var pasteError by remember { mutableStateOf<String?>(null) }

    var knownAccountIds by remember { mutableStateOf(accounts.map { it.id }.toSet()) }
    var selectedAccountIds by remember { mutableStateOf(accounts.map { it.id }.toSet()) }

    LaunchedEffect(accounts) {
        val currentIds = accounts.map { it.id }.toSet()
        selectedAccountIds = reconcileSelectedAccountIds(
            currentAccountIds = currentIds,
            previousKnownIds = knownAccountIds,
            previousSelectedIds = selectedAccountIds,
        )
        knownAccountIds = currentIds
    }

    var includeProxy by remember { mutableStateOf(true) }
    var includePushPairing by remember { mutableStateOf(true) }
    var exportPassphrase by remember { mutableStateOf("") }
    var showExportPass by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    var exportedSealedJson by remember { mutableStateOf<String?>(null) }
    var exportedChunks by remember { mutableStateOf<List<String>>(emptyList()) }
    var currentChunkIdx by remember { mutableIntStateOf(0) }
    var autoCycle by remember { mutableStateOf(true) }

    val openDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val contentResult = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        require(bytes.size <= MAX_SEALED_JSON_BYTES) { "文件过大（超过 2MB）" }
                        bytes.decodeToString()
                    } ?: error("无法读取所选文件")
                }
            }
            contentResult.onSuccess { text ->
                onLoadedSealedJson(text)
            }.onFailure { err ->
                viewModel.emitSnackbar("读取文件失败：${err.message}")
            }
        }
    }

    val createDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val sealed = exportedSealedJson ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val writeResult = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(sealed.encodeToByteArray())
                        out.flush()
                    } ?: error("无法写入目标文件")
                }
            }
            writeResult.onSuccess {
                viewModel.emitSnackbar("已保存 .mdock 加密配置文件")
            }.onFailure { err ->
                viewModel.emitSnackbar("保存失败：${err.message}")
            }
        }
    }

    LaunchedEffect(exportedChunks, autoCycle) {
        if (exportedChunks.size > 1 && autoCycle) {
            while (true) {
                delay(1400)
                currentChunkIdx = (currentChunkIdx + 1) % exportedChunks.size
            }
        }
    }

    val allAccountsSelected = accounts.isNotEmpty() && selectedAccountIds.size == accounts.size
    val selectedVaultCount = accounts
        .filter { it.id in selectedAccountIds }
        .sumOf { it.vaultEntryCount.toInt() }
    val hasExportSelection = selectedAccountIds.isNotEmpty() || includeProxy || includePushPairing
    val bottomClearance = LocalFloatingNavBarClearance.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomClearance + 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Section 1: Import from .mdock file or pasted sealed JSON
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
            border = BorderStroke(1.dp, tokens.subtleBorder),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("从 .mdock 加密文件或文本导入", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "选择电脑端或其他手机导出的 .mdock 加密备份文件，或直接粘贴加密 JSON 文本；使用临时传输口令解密后，将自动恢复邮箱、各邮箱关联的加密账密库/记事本、全局代理及推送配对。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = { openDocLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("选择 .mdock 加密文件导入")
                }

                OutlinedButton(
                    onClick = { showPasteImport = !showPasteImport },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Outlined.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "粘贴加密 JSON 文本导入",
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (showPasteImport) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }

                AnimatedVisibility(visible = showPasteImport) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = pastedSealedJson,
                            onValueChange = {
                                pastedSealedJson = it
                                if (pasteError != null) pasteError = null
                            },
                            label = { Text("粘贴 .mdock 加密 JSON 内容") },
                            placeholder = { Text("{\"v\":1,\"kdf\":\"argon2id\",...}") },
                            minLines = 3,
                            maxLines = 6,
                            isError = pasteError != null,
                            supportingText = pasteError?.let { err -> { Text(err) } },
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pastedSealedJson = ""
                                    pasteError = null
                                },
                                enabled = pastedSealedJson.isNotEmpty(),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("清空")
                            }
                            Button(
                                onClick = {
                                    validatePastedSealedJson(pastedSealedJson)
                                        .onSuccess { trimmed ->
                                            pasteError = null
                                            pastedSealedJson = ""
                                            onLoadedSealedJson(trimmed)
                                        }
                                        .onFailure { err ->
                                            val message = err.message ?: "加密 JSON 格式无效"
                                            pasteError = message
                                            viewModel.emitSnackbar(message)
                                        }
                                },
                                enabled = pastedSealedJson.isNotBlank(),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("解析并导入")
                            }
                        }
                    }
                }
            }
        }

        // Section 2: Export this device
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
            border = BorderStroke(1.dp, tokens.subtleBorder),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("导出本机配置", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "使用 Argon2id + AES-256-GCM 离线加密所选邮箱凭据及各邮箱关联的加密账密库/记事本（Vault），可生成轮播二维码或保存为 .mdock 文件。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Per-account export selection panel
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, tokens.subtleBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "已选 ${selectedAccountIds.size} / ${accounts.size} 个邮箱",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            if (accounts.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        selectedAccountIds = if (allAccountsSelected) {
                                            emptySet()
                                        } else {
                                            accounts.map { it.id }.toSet()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(if (allAccountsSelected) "全不选" else "全选")
                                }
                            }
                        }

                        if (accounts.isEmpty()) {
                            Text(
                                text = "当前暂无已添加的邮箱，仍可勾选导出全局代理或推送配对配置。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        } else {
                            HorizontalDivider(color = tokens.subtleBorder)
                            accounts.forEach { account ->
                                val isSelected = account.id in selectedAccountIds
                                ExportAccountSelectionRow(
                                    account = account,
                                    checked = isSelected,
                                    onToggle = {
                                        selectedAccountIds = if (isSelected) {
                                            selectedAccountIds - account.id
                                        } else {
                                            selectedAccountIds + account.id
                                        }
                                    },
                                )
                            }
                        }

                        if (selectedVaultCount > 0) {
                            Text(
                                text = "已选邮箱含 $selectedVaultCount 条加密账密库/记事本，将随邮箱一并加密打包导出。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                            )
                        }
                    }
                }

                SettingSwitchRow(
                    title = "包含全局代理配置",
                    subtitle = "同步代理主机、端口与认证信息",
                    checked = includeProxy,
                    onCheckedChange = { includeProxy = it },
                )
                SettingSwitchRow(
                    title = "包含推送配对密钥",
                    subtitle = "同步端到端加密 (E2EE) 推送密钥",
                    checked = includePushPairing,
                    onCheckedChange = { includePushPairing = it },
                )
                OutlinedTextField(
                    value = exportPassphrase,
                    onValueChange = { exportPassphrase = it },
                    label = { Text("设置临时传输口令（至少 6 位）") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    visualTransformation = if (showExportPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showExportPass = !showExportPass }) {
                            Icon(
                                imageVector = if (showExportPass) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showExportPass) "隐藏口令" else "显示口令",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            exportPassphrase = generateTransferPassphrase()
                            showExportPass = true
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("随机生成")
                    }
                    OutlinedButton(
                        onClick = {
                            if (exportPassphrase.isNotEmpty()) {
                                copySensitiveTextToClipboard(
                                    context = context,
                                    label = "MailDock Transfer Passphrase",
                                    text = exportPassphrase,
                                )
                                viewModel.emitSnackbar("已复制传输口令")
                            }
                        },
                        enabled = exportPassphrase.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("复制口令")
                    }
                }
                if (!hasExportSelection) {
                    Text(
                        text = "请至少选择一个邮箱，或开启全局代理/推送配对开关后再导出。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = {
                        if (!hasExportSelection) {
                            viewModel.emitSnackbar("请至少选择一个邮箱账号，或勾选代理/推送配对配置")
                            return@Button
                        }
                        if (exportPassphrase.length < 6) {
                            viewModel.emitSnackbar("传输口令至少需要 6 位字符")
                            return@Button
                        }
                        val orderedSelectedIds = accounts
                            .filter { it.id in selectedAccountIds }
                            .map { it.id }
                        scope.launch {
                            exporting = true
                            val res = viewModel.exportEncryptedConfig(
                                accountIds = orderedSelectedIds,
                                includeProxy = includeProxy,
                                includePushPairing = includePushPairing,
                                passphrase = exportPassphrase,
                            )
                            exporting = false
                            res.onSuccess { (sealed, chunks) ->
                                exportedSealedJson = sealed
                                exportedChunks = chunks
                                currentChunkIdx = 0
                                viewModel.emitSnackbar("已生成加密同步包（共 ${chunks.size} 张二维码）")
                            }.onFailure { err ->
                                viewModel.emitSnackbar("导出失败：${viewModel.friendlyError(err)}")
                            }
                        }
                    },
                    enabled = !exporting && hasExportSelection,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    if (exporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在加密…")
                    } else {
                        Icon(Icons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("生成离线二维码与 .mdock 文件")
                    }
                }

                if (exportedChunks.isNotEmpty()) {
                    val activeText = exportedChunks[currentChunkIdx.coerceIn(0, exportedChunks.lastIndex)]
                    val qrBitmap = remember(activeText) { renderQrImageBitmap(activeText, 640) }

                    Spacer(Modifier.height(4.dp))
                    // Crisp white quiet zone even in Dark Mode
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, tokens.subtleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (qrBitmap != null) {
                                Image(
                                    bitmap = qrBitmap,
                                    contentDescription = "加密同步二维码",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                )
                            }
                            Text(
                                text = "第 ${currentChunkIdx + 1} / ${exportedChunks.size} 张",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color(0xFF18181B),
                            )
                        }
                    }

                    if (exportedChunks.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(onClick = {
                                autoCycle = false
                                currentChunkIdx =
                                    if (currentChunkIdx == 0) exportedChunks.lastIndex else currentChunkIdx - 1
                            }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("上一张")
                            }
                            FilterChip(
                                selected = autoCycle,
                                onClick = { autoCycle = !autoCycle },
                                label = { Text(if (autoCycle) "自动轮播中" else "手动切换") },
                            )
                            OutlinedButton(onClick = {
                                autoCycle = false
                                currentChunkIdx = (currentChunkIdx + 1) % exportedChunks.size
                            }) {
                                Text("下一张")
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = { createDocLauncher.launch("maildock-backup.mdock") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("保存 .mdock 文件")
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportAccountSelectionRow(
    account: FfiAccountSummary,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val dotColor = parseComposeColor(account.color, MaterialTheme.colorScheme.primary)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = { onToggle() },
            modifier = Modifier.size(24.dp),
        )
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = account.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (account.vaultEntryCount > 0u) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = tokens.linkContainer,
                    ) {
                        Text(
                            text = "${account.vaultEntryCount} 条账密/记事",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.linkContent,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = account.email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ImportPassphraseDialog(
    importing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (passphrase: String, updateExisting: Boolean) -> Unit,
) {
    var passphrase by remember { mutableStateOf("") }
    var showPass by remember { mutableStateOf(false) }
    var updateExisting by remember { mutableStateOf(true) }

    Dialog(onDismissRequest = onDismiss) {
        LiquidGlassDialogSurface(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("输入传输口令解密导入", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("临时传输口令") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(
                                imageVector = if (showPass) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "已有同名邮箱处理策略",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = updateExisting,
                            onClick = { updateExisting = true },
                            label = { Text("更新已有邮箱") },
                        )
                        FilterChip(
                            selected = !updateExisting,
                            onClick = { updateExisting = false },
                            label = { Text("跳过已有") },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !importing) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(passphrase, updateExisting) },
                        enabled = !importing && passphrase.isNotBlank(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (importing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("解密并导入")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportReportCard(
    report: FfiImportReport,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.otpContainer),
        border = BorderStroke(1.dp, tokens.otpAccent.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = tokens.otpAccent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "同步导入成功",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.otpOnContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) { Text("知道了") }
            }
            Text(
                text = "新增 ${report.added} 个，更新 ${report.updated} 个，跳过 ${report.skipped} 个",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.otpOnContainer,
            )
            Text(
                text = buildString {
                    append("全局代理：")
                    append(if (report.proxyImported) "已同步" else "未变更")
                    append(" · 推送配对：")
                    append(if (report.pushPairingImported) "已同步并重载通道" else "未变更")
                },
                style = MaterialTheme.typography.labelMedium,
                color = tokens.otpOnContainer,
            )
        }
    }
}

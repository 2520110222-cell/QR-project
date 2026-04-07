package com.qrsafescan.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.qrsafescan.android.BuildConfig
import com.qrsafescan.shared.model.AnalysisResponse
import com.qrsafescan.shared.network.ApiClientFactory
import com.qrsafescan.shared.repository.SecurityRepository
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

private val Context.dataStore by preferencesDataStore(name = "scan_history")
private val HISTORY_KEY = stringPreferencesKey("history_json")

private const val SAMPLE_URL = "http://example-login.com/verify"

class MainActivity : ComponentActivity() {
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        cameraPermissionGranted.value = granted
    }

    companion object {
        val cameraPermissionGranted = mutableStateOf(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        cameraPermissionGranted.value = hasCameraPermission(this)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KmpSafeScanApp(
                        requestCameraPermission = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                    )
                }
            }
        }
    }
}

private fun hasCameraPermission(context: Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED
}

private enum class HomeTab(val label: String) {
    Scan("스캔"),
    History("기록"),
    Settings("설정"),
}

@Composable
private fun KmpSafeScanApp(requestCameraPermission: () -> Unit) {
    val context = LocalContext.current
    val historyStore = remember { HistoryStore(context) }
    val history by historyStore.history.collectAsStateWithLifecycle(initialValue = emptyList())
    val repository = remember {
        SecurityRepository(
            client = ApiClientFactory.create(),
            baseUrl = BuildConfig.SERVER_BASE_URL,
        )
    }

    var selectedTab by rememberSaveable { mutableStateOf(HomeTab.Scan) }
    var currentResult by rememberSaveable(stateSaver = AnalysisResponseSaver) {
        mutableStateOf<AnalysisResponse?>(null)
    }
    var currentInput by rememberSaveable { mutableStateOf(SAMPLE_URL) }
    var isLoading by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun submitAnalysis(url: String) {
        val normalizedUrl = url.trim()
        currentInput = normalizedUrl
        scope.launch {
            isLoading = true
            error = null

            if (normalizedUrl.isBlank()) {
                currentResult = null
                error = "분석할 URL을 입력하세요"
                isLoading = false
                return@launch
            }

            try {
                val response = repository.analyzeUrl(normalizedUrl)
                currentResult = response
                error = null

                try {
                    historyStore.add(response)
                } catch (_: Exception) {
                    // 분석 결과 표시를 우선하고, 기록 저장 실패는 사용자에게 노출하지 않음
                }

                selectedTab = HomeTab.Scan
            } catch (e: HttpRequestTimeoutException) {
                currentResult = null
                error = "서버 시간 초과: ${BuildConfig.SERVER_BASE_URL} 확인 필요"
            } catch (e: Exception) {
                val message = e.message.orEmpty()
                if (currentResult != null && (
                        message.contains("unexpected end of stream", ignoreCase = true) ||
                        message.contains("failed to connect", ignoreCase = true) ||
                        message.contains("connection reset", ignoreCase = true)
                    )
                ) {
                    error = null
                } else {
                    currentResult = null
                    error = message.ifBlank { "서버 연결 실패" }
                }
            } finally {
                isLoading = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .background(Color(0xFFF6F8FB)),
        ) {
            when (selectedTab) {
                HomeTab.Scan -> ScanTab(
                    inputUrl = currentInput,
                    onInputUrlChange = {
                        currentInput = it
                        error = null
                    },
                    onAnalyzeClick = { submitAnalysis(currentInput) },
                    onSampleClick = {
                        currentInput = SAMPLE_URL
                        submitAnalysis(SAMPLE_URL)
                    },
                    onQrDetected = { submitAnalysis(it) },
                    requestCameraPermission = requestCameraPermission,
                    hasCameraPermission = MainActivity.cameraPermissionGranted.value,
                    result = currentResult,
                    isLoading = isLoading,
                    error = error,
                )
                HomeTab.History -> HistoryTab(
                    items = history,
                    onItemClick = {
                        currentInput = it.url
                        currentResult = it
                        selectedTab = HomeTab.Scan
                    },
                    onClearAll = {
                        scope.launch { historyStore.clear() }
                    },
                )
                HomeTab.Settings -> SettingsTab(baseUrl = BuildConfig.SERVER_BASE_URL)
            }
        }

        NavigationBar {
            HomeTab.entries.forEach { tab ->
                NavigationBarItem(
                    selected = selectedTab == tab,
                    onClick = { selectedTab = tab },
                    icon = { Text(tab.label.take(1)) },
                    label = { Text(tab.label) },
                )
            }
        }
    }
}

@Composable
private fun ScanTab(
    inputUrl: String,
    onInputUrlChange: (String) -> Unit,
    onAnalyzeClick: () -> Unit,
    onSampleClick: () -> Unit,
    onQrDetected: (String) -> Unit,
    requestCameraPermission: () -> Unit,
    hasCameraPermission: Boolean,
    result: AnalysisResponse?,
    isLoading: Boolean,
    error: String?,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        HeroCard()
        QrScannerSection(
            hasCameraPermission = hasCameraPermission,
            requestCameraPermission = requestCameraPermission,
            onQrDetected = onQrDetected,
        )
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("URL 직접 분석", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = onInputUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("분석할 URL") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onAnalyzeClick, modifier = Modifier.weight(1f)) {
                        Text("서버 분석")
                    }
                    OutlinedButton(onClick = onSampleClick, modifier = Modifier.weight(1f)) {
                        Text("샘플 테스트")
                    }
                }
                if (isLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("서버 분석 중...")
                    }
                }
                error?.let {
                    Text(text = "오류: $it", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        result?.let { ResultDashboard(it) }
    }
}

@Composable
private fun HeroCard() {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF101828)),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "KMP QR Safe Scan",
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "공통 로직(shared) + Android 우선 실행 + Ubuntu Flask 서버 연결",
                color = Color(0xFFD0D5DD),
            )
            Text(
                text = "현재 서버 주소: ${BuildConfig.SERVER_BASE_URL}",
                color = Color(0xFF98A2B3),
            )
        }
    }
}

@Composable
private fun QrScannerSection(
    hasCameraPermission: Boolean,
    requestCameraPermission: () -> Unit,
    onQrDetected: (String) -> Unit,
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("QR 스캔", style = MaterialTheme.typography.titleMedium)
            if (!hasCameraPermission) {
                Text("카메라 권한이 필요합니다. 권한 허용 후 QR 코드 스캔이 가능합니다.")
                Button(onClick = requestCameraPermission) {
                    Text("카메라 권한 요청")
                }
            } else {
                CameraPreview(onQrDetected = onQrDetected)
            }
        }
    }
}

@Composable
private fun CameraPreview(onQrDetected: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    var lastValue by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            cameraExecutor.shutdown()
        }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
            cameraProviderFuture.addListener(
                {
                    val cameraProvider = cameraProviderFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val scanner = BarcodeScanning.getClient()
                    val analysis = ImageAnalysis.Builder().build().also { imageAnalysis ->
                        imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                            val mediaImage = imageProxy.image
                            if (mediaImage != null) {
                                val image = InputImage.fromMediaImage(
                                    mediaImage,
                                    imageProxy.imageInfo.rotationDegrees,
                                )
                                scanner.process(image)
                                    .addOnSuccessListener { barcodes ->
                                        val value = barcodes.firstNotNullOfOrNull(Barcode::getRawValue)
                                        if (!value.isNullOrBlank() && value != lastValue) {
                                            lastValue = value
                                            onQrDetected(value)
                                        }
                                    }
                                    .addOnCompleteListener {
                                        imageProxy.close()
                                    }
                            } else {
                                imageProxy.close()
                            }
                        }
                    }
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                },
                ContextCompat.getMainExecutor(ctx),
            )
            previewView
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(280.dp),
    )
}

@Composable
private fun ResultDashboard(response: AnalysisResponse) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("분석 결과", style = MaterialTheme.typography.titleLarge)
                Text("URL: ${response.url}")
                Text("점수: ${response.score}")
                Text("판정: ${response.result}")
                Text("사유: ${response.reason}")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InsightCard(
                title = "위험도",
                value = response.result,
                modifier = Modifier.weight(1f),
            )
            InsightCard(
                title = "점수",
                value = response.score.toString(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun InsightCard(title: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, color = Color(0xFF667085))
            Spacer(modifier = Modifier.height(6.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HistoryTab(
    items: List<AnalysisResponse>,
    onItemClick: (AnalysisResponse) -> Unit,
    onClearAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("분석 기록", style = MaterialTheme.typography.headlineSmall)
            OutlinedButton(onClick = onClearAll) {
                Text("전체 삭제")
            }
        }
        if (items.isEmpty()) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
            ) {
                Text(
                    text = "아직 기록이 없습니다. 스캔 또는 URL 분석 후 여기에 저장됩니다.",
                    modifier = Modifier.padding(20.dp),
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(items) { item ->
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        modifier = Modifier.clickable { onItemClick(item) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(item.url, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("점수 ${item.score} · ${item.result}")
                            Text(item.reason, color = Color(0xFF667085))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(baseUrl: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("서버 설정", style = MaterialTheme.typography.headlineSmall)
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text("현재 앱 빌드에 포함된 서버 주소")
                Spacer(modifier = Modifier.height(8.dp))
                Text(baseUrl, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(12.dp))
                Text("서버 주소를 바꾸려면 androidApp/build.gradle.kts 의 SERVER_BASE_URL 값을 수정한 뒤 다시 빌드하면 됩니다.")
            }
        }
    }
}

private class HistoryStore(private val context: Context) {
    val history: Flow<List<AnalysisResponse>> = context.dataStore.data.map { prefs ->
        decodeHistory(prefs[HISTORY_KEY])
    }

    suspend fun add(item: AnalysisResponse) {
        context.dataStore.edit { prefs ->
            val current = decodeHistory(prefs[HISTORY_KEY]).toMutableList()
            current.removeAll { it.url == item.url }
            current.add(0, item)
            prefs[HISTORY_KEY] = encodeHistory(current.take(20))
        }
    }

    suspend fun clear() {
        context.dataStore.edit { prefs ->
            prefs.remove(HISTORY_KEY)
        }
    }
}

private fun encodeHistory(items: List<AnalysisResponse>): String {
    return items.joinToString(separator = "|||") { item ->
        listOf(
            item.url.escapeHistory(),
            item.score.toString(),
            item.result.escapeHistory(),
            item.reason.escapeHistory(),
            (item.serverSource ?: "").escapeHistory(),
        ).joinToString(separator = ":::")
    }
}

private fun decodeHistory(raw: String?): List<AnalysisResponse> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split("|||").mapNotNull { row ->
        val parts = row.split(":::")
        if (parts.size < 5) return@mapNotNull null
        AnalysisResponse(
            url = parts[0].unescapeHistory(),
            score = parts[1].toIntOrNull() ?: return@mapNotNull null,
            result = parts[2].unescapeHistory(),
            reason = parts[3].unescapeHistory(),
            serverSource = parts[4].unescapeHistory().ifBlank { null },
        )
    }
}

private fun String.escapeHistory(): String {
    return replace("%", "%25")
        .replace("|||", "%7C%7C%7C")
        .replace(":::", "%3A%3A%3A")
}

private fun String.unescapeHistory(): String {
    return replace("%3A%3A%3A", ":::")
        .replace("%7C%7C%7C", "|||")
        .replace("%25", "%")
}

private val AnalysisResponseSaver = androidx.compose.runtime.saveable.listSaver<AnalysisResponse?, Any?>(
    save = { item ->
        if (item == null) emptyList() else listOf(
            item.url,
            item.score,
            item.result,
            item.reason,
            item.serverSource,
        )
    },
    restore = { values ->
        if (values.isEmpty()) null else AnalysisResponse(
            url = values[0] as String,
            score = values[1] as Int,
            result = values[2] as String,
            reason = values[3] as String,
            serverSource = values[4] as String?,
        )
    },
)


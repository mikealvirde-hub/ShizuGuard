package com.mike.shizuguard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var shizukuVersionState = mutableIntStateOf(0)

    private val binderListener = Shizuku.OnBinderReceivedListener {
        shizukuVersionState.intValue++
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shizukuVersionState.intValue++
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == ShizukuBridge.SHIZUKU_PERMISSION_REQUEST_CODE &&
                grantResult == PackageManager.PERMISSION_GRANTED
            ) {
                shizukuVersionState.intValue++
            }
        }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        } catch (_: Throwable) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        ShizukuBridge.requestBinder(this)
        GuardForegroundService.start(this)

        setContent {
            ShizuGuardTheme {
                ShizuGuardApp(shizukuSignal = shizukuVersionState.intValue)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuBridge.requestBinder(this)
        shizukuVersionState.intValue++
    }

    override fun onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(binderListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}

@Composable
fun ShizuGuardApp(shizukuSignal: Int) {
    val context = LocalContext.current
    val prefs = remember { PrefsManager(context) }
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableIntStateOf(0) }
    var shizukuStatus by remember { mutableStateOf(ShizukuBridge.getStatus()) }
    var snapshot by remember { mutableStateOf<RamSnapshot?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    var userWhitelist by remember { mutableStateOf(prefs.getUserWhitelist()) }
    var cleanHistory by remember { mutableStateOf(prefs.getCleanHistory()) }
    var junkAnalysis by remember { mutableStateOf<JunkAnalysis?>(null) }
    var isCleaning by remember { mutableStateOf(false) }
    var countdownText by remember { mutableStateOf("05:00") }

    suspend fun refreshRam() {
        isRefreshing = true
        shizukuStatus = ShizukuBridge.getStatus()
        if (shizukuStatus == ShizukuMode.CONNECTED) {
            withContext(Dispatchers.IO) { ShizukuBridge.applySelfShield(context) }
        }
        val snap = withContext(Dispatchers.IO) {
            HybridEngine.getRamSnapshot(context, userWhitelist)
        }
        snapshot = snap
        isRefreshing = false
    }

    LaunchedEffect(shizukuSignal, userWhitelist) {
        ShizukuBridge.requestBinder(context)
        refreshRam()
    }

    LaunchedEffect(currentTab, userWhitelist) {
        while (currentTab == 0) {
            delay(5000L)
            if (!isRefreshing) {
                refreshRam()
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val next = prefs.nextSweepTimeMs
            val now = System.currentTimeMillis()
            val remSec = ((next - now) / 1000L).coerceAtLeast(0L)
            val m = remSec / 60L
            val s = remSec % 60L
            countdownText = String.format(Locale.US, "%02d:%02d", m, s)
            delay(1000L)
        }
    }

    Scaffold(
        containerColor = BgDark,
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xFF100B1D),
                tonalElevation = 0.dp
            ) {
                val items = listOf(
                    Triple("Monitor", Icons.Rounded.Memory, 0),
                    Triple("Limpieza", Icons.Rounded.CleaningServices, 1),
                    Triple("Exclusiones", Icons.Rounded.Shield, 2),
                    Triple("Ajustes", Icons.Rounded.Tune, 3)
                )
                items.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = currentTab == idx,
                        onClick = { currentTab = idx },
                        icon = { Icon(icon, contentDescription = label) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentViolet,
                            selectedTextColor = AccentViolet,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted,
                            indicatorColor = Color(0x289B6BFF)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF130B29), BgDark, BgDark)
                    )
                )
        ) {
            when (currentTab) {
                0 -> MonitorScreen(
                    snapshot = snapshot,
                    shizukuStatus = shizukuStatus,
                    countdownText = countdownText,
                    intervalMinutes = prefs.intervalMinutes,
                    isRefreshing = isRefreshing,
                    statusBanner = statusBanner,
                    onRefresh = { scope.launch { refreshRam() } },
                    onSoftCloseAll = {
                        scope.launch {
                            isRefreshing = true
                            val currentList = snapshot?.apps ?: emptyList()
                            val res = withContext(Dispatchers.IO) {
                                HybridEngine.performSoftCloseLive(
                                    context = context,
                                    userWhitelist = userWhitelist,
                                    targets = currentList
                                ) { app, idx, total ->
                                    scope.launch(Dispatchers.Main) {
                                        statusBanner = "Cerrando ($idx/$total): ${app.appName}..."
                                        snapshot = snapshot?.copy(
                                            apps = snapshot?.apps?.filterNot { it.packageName == app.packageName }
                                                ?: emptyList()
                                        )
                                    }
                                }
                            }
                            prefs.lastSweepTimeMs = res.timestampMs
                            prefs.lastSweepClosedCount = res.closedCount
                            statusBanner =
                                "Cierre real (${if (res.usedShizuku) "Shizuku" else "Respaldo"}): ${res.closedCount} apps cerradas • ${res.ramFreedMb} MB liberados"
                            refreshRam()
                        }
                    },
                    onSoftCloseSingle = { pkg ->
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                HybridEngine.performSoftClose(context, userWhitelist, pkg)
                            }
                            statusBanner = if (res.closedCount > 0) {
                                "Cerrada suavemente: $pkg"
                            } else {
                                "App protegida o inactiva"
                            }
                            refreshRam()
                        }
                    }
                )

                1 -> CleanScreen(
                    analysis = junkAnalysis,
                    history = cleanHistory,
                    isCleaning = isCleaning,
                    shizukuStatus = shizukuStatus,
                    prefs = prefs,
                    onAnalyze = {
                        scope.launch {
                            isCleaning = true
                            junkAnalysis = withContext(Dispatchers.IO) {
                                HybridEngine.analyzeJunk(context)
                            }
                            isCleaning = false
                        }
                    },
                    onCleanNow = {
                        scope.launch {
                            isCleaning = true
                            withContext(Dispatchers.IO) {
                                HybridEngine.performDeepClean(context, triggerLabel = "Manual")
                            }
                            cleanHistory = prefs.getCleanHistory()
                            junkAnalysis = withContext(Dispatchers.IO) {
                                HybridEngine.analyzeJunk(context)
                            }
                            isCleaning = false
                        }
                    }
                )

                2 -> ExclusionsScreen(
                    userWhitelist = userWhitelist,
                    onToggleWhitelist = { pkg, enabled ->
                        prefs.setWhitelisted(pkg, enabled)
                        userWhitelist = prefs.getUserWhitelist()
                    }
                )

                3 -> SettingsScreen(
                    shizukuStatus = shizukuStatus,
                    prefs = prefs,
                    onRefreshShizuku = {
                        scope.launch {
                            ShizukuBridge.requestBinder(context)
                            delay(350L)
                            shizukuStatus = ShizukuBridge.getStatus()
                            if (shizukuStatus == ShizukuMode.CONNECTED) {
                                withContext(Dispatchers.IO) { ShizukuBridge.applySelfShield(context) }
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun MonitorScreen(
    snapshot: RamSnapshot?,
    shizukuStatus: ShizukuMode,
    countdownText: String,
    intervalMinutes: Int,
    isRefreshing: Boolean,
    statusBanner: String?,
    onRefresh: () -> Unit,
    onSoftCloseAll: () -> Unit,
    onSoftCloseSingle: (String) -> Unit
) {
    var showSystemApps by remember { mutableStateOf(false) }

    val allApps = snapshot?.apps ?: emptyList()
    val filteredApps = remember(allApps, showSystemApps) {
        allApps.filter { it.isSystem == showSystemApps }
    }
    val maxRamInList = (filteredApps.maxOfOrNull { it.ramMb } ?: 1).coerceAtLeast(1)

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Apps en ejecución",
                        color = TextPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Supervisando ${allApps.size} procesos activos • Ciclo $countdownText",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }

                // Badge de motor real (Shizuku / Respaldo)
                val badgeColor = if (shizukuStatus == ShizukuMode.CONNECTED) AccentGreen else AccentAmber
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .border(1.dp, badgeColor.copy(alpha = 0.4f), RoundedCornerShape(50))
                        .clickable { onRefresh() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(badgeColor)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (shizukuStatus == ShizukuMode.CONNECTED) "Shizuku" else "Respaldo",
                        color = badgeColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Selector Aplicaciones / Apps del sistema (estilo captura)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(CardDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(50))
                    .padding(4.dp)
            ) {
                SegmentButton(
                    text = "Aplicaciones",
                    icon = Icons.Rounded.Apps,
                    selected = !showSystemApps,
                    modifier = Modifier.weight(1f),
                    onClick = { showSystemApps = false }
                )
                SegmentButton(
                    text = "Apps del sistema",
                    icon = Icons.Rounded.Android,
                    selected = showSystemApps,
                    modifier = Modifier.weight(1f),
                    onClick = { showSystemApps = true }
                )
            }

            Spacer(Modifier.height(12.dp))

            // 3 tarjetas superiores: Procesos, RAM GB, Anillo % RAM
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Memory,
                    value = "${filteredApps.size}",
                    label = "Procesos"
                )
                val usedGb = (snapshot?.usedRamMb ?: 0L) / 1024f
                StatCard(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Storage,
                    value = String.format(Locale.US, "%.1f GB", usedGb),
                    label = "En uso"
                )
                RamRingCard(
                    modifier = Modifier.weight(1f),
                    percent = snapshot?.usedPercent ?: 0
                )
            }

            if (statusBanner != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = statusBanner,
                    color = AccentCyan,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AccentCyan.copy(alpha = 0.1f))
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }

            Spacer(Modifier.height(10.dp))

            if (isRefreshing && snapshot == null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = AccentPurple)
                }
            } else if (filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (shizukuStatus != ShizukuMode.CONNECTED)
                            "Sin procesos visibles en esta vista.\nActiva Acceso de uso en Ajustes o vincula Shizuku."
                        else
                            "Sin procesos activos en esta categoría.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        ProcessAppRow(
                            app = app,
                            maxRamMb = maxRamInList,
                            onSoftClose = { onSoftCloseSingle(app.packageName) }
                        )
                    }
                }
            }
        }

        // Botón flotante "Cerrar todo" (am kill)
        Button(
            onClick = onSoftCloseAll,
            enabled = !isRefreshing,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 13.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 14.dp)
        ) {
            Icon(Icons.Rounded.Bolt, contentDescription = null, tint = Color.White)
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Cerrar todo (suave • ${intervalMinutes}m)",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun SegmentButton(
    text: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (selected) {
        Brush.horizontalGradient(listOf(AccentPurple, AccentViolet))
    } else {
        Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color.White else TextMuted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            color = if (selected) Color.White else TextMuted,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun StatCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    value: String,
    label: String
) {
    Column(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(icon, contentDescription = null, tint = AccentViolet, modifier = Modifier.size(18.dp))
        Column {
            Text(value, color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(label, color = TextMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun RamRingCard(modifier: Modifier = Modifier, percent: Int) {
    Box(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(64.dp)) {
            drawArc(
                color = Color(0xFF2B214A),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                brush = Brush.sweepGradient(listOf(AccentPurple, AccentCyan, AccentViolet)),
                startAngle = -90f,
                sweepAngle = (percent / 100f) * 360f,
                useCenter = false,
                style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$percent%", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("RAM", color = TextMuted, fontSize = 9.sp)
        }
    }
}

@Composable
private fun ProcessAppRow(
    app: RunningAppInfo,
    maxRamMb: Int,
    onSoftClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardDark)
            .border(
                1.dp,
                if (app.isProtected) AccentCyan.copy(alpha = 0.35f) else CardBorder,
                RoundedCornerShape(16.dp)
            )
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = app.appName,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (app.isProtected) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = app.protectionReason,
                            color = AccentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(AccentCyan.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = app.packageName,
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (app.ramMb > 0) "${app.ramMb} MB" else "Activo",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF231A3D))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
                if (!app.isProtected) {
                    IconButton(onClick = onSoftClose, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Cerrar suave",
                            tint = AccentViolet,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        if (app.ramMb > 0) {
            Spacer(Modifier.height(8.dp))
            val ratio = (app.ramMb.toFloat() / maxRamMb.toFloat()).coerceIn(0.05f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF251C3E))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(
                            Brush.horizontalGradient(
                                if (app.isProtected) listOf(AccentCyan, AccentPurple)
                                else listOf(AccentPurple, AccentViolet)
                            )
                        )
                )
            }
        }
    }
}

@Composable
fun CleanScreen(
    analysis: JunkAnalysis?,
    history: List<CleanRecord>,
    isCleaning: Boolean,
    shizukuStatus: ShizukuMode,
    prefs: PrefsManager,
    onAnalyze: () -> Unit,
    onCleanNow: () -> Unit
) {
    val context = LocalContext.current
    var scheduledEnabled by remember { mutableStateOf(prefs.scheduledCleanEnabled) }
    var selectedHour by remember { mutableIntStateOf(prefs.scheduledHour) }

    LaunchedEffect(Unit) {
        if (analysis == null) onAnalyze()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Text("Limpieza Real", color = TextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text(
                "Caché global, cadáveres de apps y archivos temporales sin simulaciones.",
                color = TextMuted,
                fontSize = 12.sp
            )
        }

        // Tarjeta de análisis real
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        val junkMb = (analysis?.totalFileBytes ?: 0L) / (1024f * 1024f)
                        Text(
                            text = String.format(Locale.US, "%.1f MB", junkMb),
                            color = AccentViolet,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${analysis?.totalItems ?: 0} elementos basura detectados",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    if (isCleaning) {
                        CircularProgressIndicator(color = AccentCyan, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            Icons.Rounded.CleaningServices,
                            contentDescription = null,
                            tint = AccentPurple,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "• Cadáveres (Android/data y obb): ${analysis?.corpsesCount ?: 0}",
                    color = TextPrimary,
                    fontSize = 12.sp
                )
                Text(
                    text = "• Temporales, logs y miniaturas: ${analysis?.tempFilesCount ?: 0}",
                    color = TextPrimary,
                    fontSize = 12.sp
                )
                Text(
                    text = "• Carpetas vacías: ${analysis?.emptyDirsCount ?: 0}",
                    color = TextPrimary,
                    fontSize = 12.sp
                )
                Text(
                    text = if (shizukuStatus == ShizukuMode.CONNECTED)
                        "• Caché global de todas las apps: Lista para purga real (pm trim-caches)"
                    else
                        "• Caché global: Requiere Shizuku (en respaldo no se simula)",
                    color = if (shizukuStatus == ShizukuMode.CONNECTED) AccentGreen else AccentAmber,
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onAnalyze,
                        enabled = !isCleaning,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Analizar", color = TextPrimary)
                    }
                    Button(
                        onClick = onCleanNow,
                        enabled = !isCleaning,
                        modifier = Modifier.weight(1.4f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
                    ) {
                        Text("Limpiar de raíz", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Tarjeta de Horario Silencioso (sin encender pantalla)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(CardDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Horario silencioso automático",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            "Limpia con pantalla apagada vía WakeLock parcial",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = scheduledEnabled,
                        onCheckedChange = {
                            scheduledEnabled = it
                            prefs.scheduledCleanEnabled = it
                            AlarmScheduler.scheduleDailyClean(context)
                        }
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(1, 2, 3, 4, 5).forEach { hour ->
                        val active = selectedHour == hour
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) AccentPurple else Color(0xFF1F1736))
                                .clickable {
                                    selectedHour = hour
                                    prefs.scheduledHour = hour
                                    prefs.scheduledMinute = 0
                                    AlarmScheduler.scheduleDailyClean(context)
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = String.format(Locale.US, "%02d:00", hour),
                                color = if (active) Color.White else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Recuadro sutil y minimalista de registro real
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0F0B1C))
                    .border(1.dp, Color(0xFF231A3D), RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Text(
                    "Registro de limpiezas reales",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                if (history.isEmpty()) {
                    Text(
                        "Aún no hay limpiezas registradas.",
                        color = TextMuted.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                } else {
                    val fmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }
                    history.take(8).forEach { rec ->
                        val dateStr = fmt.format(Date(rec.timestampMs))
                        val totalMb = rec.cacheFreedMb + rec.junkFreedMb
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "$dateStr • ${rec.triggerLabel} (${rec.modeLabel})",
                                    color = TextPrimary,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Caché: %.1f MB • Basura: %.1f MB • %d elem.",
                                        rec.cacheFreedMb,
                                        rec.junkFreedMb,
                                        rec.filesRemoved
                                    ),
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Text(
                                text = String.format(Locale.US, "%.1f MB", totalMb),
                                color = AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        HorizontalDivider(color = Color(0xFF1F1736))
                    }
                }
            }
        }
    }
}

@Composable
fun ExclusionsScreen(
    userWhitelist: Set<String>,
    onToggleWhitelist: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }

    LaunchedEffect(userWhitelist) {
        apps = withContext(Dispatchers.IO) {
            HybridEngine.getInstalledApps(context, userWhitelist)
        }
    }

    val filtered = remember(apps, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter {
            it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("Exclusiones y Blindaje", color = TextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text(
            "Bancos, WhatsApp, telefonía, red y ShizuGuard están blindados por defecto. Agrega aquí apps como PripNet.",
            color = TextMuted,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text("Buscar app (ej. PripNet)...", color = TextMuted, fontSize = 13.sp) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(10.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(filtered, key = { it.packageName }) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CardDark)
                        .border(
                            1.dp,
                            if (item.isDefaultProtected || item.isUserWhitelisted)
                                AccentCyan.copy(alpha = 0.35f)
                            else CardBorder,
                            RoundedCornerShape(14.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.appName,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.packageName,
                            color = TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (item.isDefaultProtected) {
                        Text(
                            text = item.defaultReason,
                            color = AccentGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(AccentGreen.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    } else {
                        Switch(
                            checked = item.isUserWhitelisted,
                            onCheckedChange = { onToggleWhitelist(item.packageName, it) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    shizukuStatus: ShizukuMode,
    prefs: PrefsManager,
    onRefreshShizuku: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var autoGuard by remember { mutableStateOf(prefs.autoGuardEnabled) }
    var autoBoot by remember { mutableStateOf(prefs.autoStartOnBoot) }
    var intervalMin by remember { mutableIntStateOf(prefs.intervalMinutes) }
    var shellTestMsg by remember { mutableStateOf<String?>(null) }

    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
    val usageGranted = HybridEngine.hasUsageStatsPermission(context)
    val storageGranted = HybridEngine.hasAllFilesPermission()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Text("Ajustes y Blindaje", color = TextPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text("Vínculo Shizuku Next, temporizador y protección de supervivencia.", color = TextMuted, fontSize = 12.sp)
        }

        // Tarjeta Shizuku Next
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                val statusLabel = when (shizukuStatus) {
                    ShizukuMode.CONNECTED -> "Shizuku Next vinculado y activo"
                    ShizukuMode.NO_PERMISSION -> "Shizuku detectado • Falta permiso"
                    ShizukuMode.NOT_RUNNING -> "Shizuku inactivo • Trabajando en Modo Respaldo"
                }
                val color = when (shizukuStatus) {
                    ShizukuMode.CONNECTED -> AccentGreen
                    ShizukuMode.NO_PERMISSION -> AccentAmber
                    ShizukuMode.NOT_RUNNING -> AccentCyan
                }
                Text(statusLabel, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (shizukuStatus == ShizukuMode.NO_PERMISSION) {
                                ShizukuBridge.requestPermission()
                            } else {
                                onRefreshShizuku()
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)
                    ) {
                        Text(
                            if (shizukuStatus == ShizukuMode.NO_PERMISSION) "Autorizar" else "Reconectar",
                            color = Color.White,
                            fontSize = 12.sp
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val (ok, out) = withContext(Dispatchers.IO) {
                                    ShizukuBridge.execShell("id", 5L)
                                }
                                                                shellTestMsg = if (ok) "Shell OK: ${out.trim()}" else ShizukuBridge.getDiagnosticInfo()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Probar shell", color = TextPrimary, fontSize = 12.sp)
                    }
                }
                if (shellTestMsg != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(shellTestMsg!!, color = TextMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        // Temporizador y Autoarranque
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Temporizador automático activo", color = TextPrimary, fontSize = 13.sp)
                    Switch(
                        checked = autoGuard,
                        onCheckedChange = {
                            autoGuard = it
                            prefs.autoGuardEnabled = it
                            if (it) GuardForegroundService.start(context, restartTimer = true)
                        }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Iniciar al reiniciar dispositivo", color = TextPrimary, fontSize = 13.sp)
                    Switch(
                        checked = autoBoot,
                        onCheckedChange = {
                            autoBoot = it
                            prefs.autoStartOnBoot = it
                        }
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text("Intervalo de cierre suave", color = TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(3, 5, 10, 15).forEach { min ->
                        val active = intervalMin == min
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) AccentPurple else Color(0xFF1F1736))
                                .clickable {
                                    intervalMin = min
                                    prefs.intervalMinutes = min
                                    GuardForegroundService.start(context, restartTimer = true)
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${min} min",
                                color = if (active) Color.White else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Permisos de Autoblindaje y Modo Respaldo
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CardDark)
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Capas de Blindaje y Respaldo", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)

                PermissionActionRow(
                    title = "Blindaje contra hibernación / batería",
                    granted = batteryIgnored,
                    onClick = {
                        try {
                            val i = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(i)
                        } catch (_: Exception) {
                        }
                    }
                )

                PermissionActionRow(
                    title = "Acceso de uso (Monitor sin Shizuku)",
                    granted = usageGranted,
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                )

                PermissionActionRow(
                    title = "Acceso a archivos (Limpieza real)",
                    granted = storageGranted,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            try {
                                val i = Intent(
                                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(i)
                            } catch (_: Exception) {
                                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }
                        }
                    }
                )
            }
        }

        item {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = "ShizuGuard v1.0 • Creador: Mike 🐻",
                    color = TextMuted.copy(alpha = 0.7f),
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun PermissionActionRow(title: String, granted: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            text = if (granted) "Activo" else "Activar",
            color = if (granted) AccentGreen else AccentAmber,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background((if (granted) AccentGreen else AccentAmber).copy(alpha = 0.14f))
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

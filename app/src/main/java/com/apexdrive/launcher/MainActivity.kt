package com.apexdrive.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: ImageBitmap
)

class MainActivity : ComponentActivity() {
    private val obdManager = ObdManager()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { obdManager.connectAndPoll(scope = lifecycleScope) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()
        requestBluetoothAndStart()

        val installedApps = loadInstalledApps()

        setContent {
            val data by obdManager.telemetry.collectAsState()
            ApexDriveProApp(
                data = data,
                apps = installedApps,
                pairedDevices = obdManager.getPairedDevices(),
                onConnectDevice = { address -> obdManager.connectAndPoll(address, lifecycleScope) },
                onToggleDemo = {
                    if (data.isDemo) {
                        obdManager.connectAndPoll(scope = lifecycleScope)
                    } else {
                        obdManager.startDemo(lifecycleScope)
                    }
                },
                onLaunchApp = { pkg -> launchPackage(pkg) },
                onOpenBluetooth = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                onOpenDialer = { startActivity(Intent(Intent.ACTION_DIAL)) }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    private fun requestBluetoothAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val perms = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
            if (perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
                obdManager.connectAndPoll(scope = lifecycleScope)
            } else {
                permissionLauncher.launch(perms)
            }
        } else {
            obdManager.connectAndPoll(scope = lifecycleScope)
        }
    }

    private fun loadInstalledApps(): List<AppEntry> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { info ->
                AppEntry(
                    label = info.loadLabel(pm).toString(),
                    packageName = info.activityInfo.packageName,
                    icon = drawableToImageBitmap(info.loadIcon(pm))
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }

    private fun launchPackage(pkg: String) {
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        obdManager.disconnect()
    }
}

@Composable
fun ApexDriveProApp(
    data: TelemetryData,
    apps: List<AppEntry>,
    pairedDevices: List<BluetoothDevice>,
    onConnectDevice: (String?) -> Unit,
    onToggleDemo: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onOpenBluetooth: () -> Unit,
    onOpenDialer: () -> Unit
) {
    val accents = listOf(
        Color(0xFF00D4FF), // Cyan
        Color(0xFFFF9F0A), // Amber
        Color(0xFFFF3B30), // Sport Red
        Color(0xFF30D158)  // Emerald
    )
    var accentIndex by remember { mutableIntStateOf(0) }
    val accent = accents[accentIndex]

    var showApps by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }

    val bgTop = Color(0xFF070B12)
    val bgBottom = Color(0xFF0E1520)
    val cardBg = Color(0xFF131B26)
    val borderCol = Color(0xFF212D3E)

    var clock by remember { mutableStateOf("") }
    var dateStr by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val tFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val dFmt = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())
        while (true) {
            val now = Date()
            clock = tFmt.format(now)
            dateStr = dFmt.format(now)
            delay(10_000)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // TOP HEADER BAR
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(clock, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    Text(dateStr, color = Color(0xFF94A3B8), fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Voltage Badge
                    TopPill(text = data.voltage, bg = cardBg, border = borderCol, dotColor = Color(0xFF38BDF8))

                    // Accent Theme Switcher
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(cardBg)
                            .border(1.dp, borderCol, CircleShape)
                            .clickable { accentIndex = (accentIndex + 1) % accents.size },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(accent))
                    }

                    // Demo Toggle Pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (data.isDemo) accent.copy(alpha = 0.22f) else cardBg)
                            .border(1.dp, if (data.isDemo) accent else borderCol, RoundedCornerShape(18.dp))
                            .clickable { onToggleDemo() }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = if (data.isDemo) "STOP DEMO" else "DEMO",
                            color = if (data.isDemo) accent else Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // OBD Status / Device Picker Pill
                    TopPill(
                        text = data.status,
                        bg = cardBg,
                        border = borderCol,
                        dotColor = if (data.isConnected) Color(0xFF30D158) else Color(0xFFFFAB00),
                        onClick = { showDevices = true }
                    )
                }
            }

            // MAIN COCKPIT CLUSTER
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // LEFT: SPEED ARC GAUGE
                Box(
                    modifier = Modifier
                        .weight(1.1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardBg)
                        .border(1.dp, borderCol, RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    ArcGauge(
                        value = data.speedKmh.toFloat(),
                        maxValue = 200f,
                        label = "${data.speedKmh}",
                        unit = "KM/H",
                        accent = accent
                    )
                }

                // CENTER: RPM ARC GAUGE + TRIP
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.55f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(cardBg)
                            .border(1.dp, borderCol, RoundedCornerShape(22.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val rpmColor = if (data.rpm >= 5200) Color(0xFFFF3B30) else accent
                        ArcGauge(
                            value = data.rpm.toFloat(),
                            maxValue = 7000f,
                            label = String.format(Locale.US, "%.1f", data.rpm / 1000f),
                            unit = "RPM x1000",
                            accent = rpmColor,
                            numberSize = 48
                        )
                    }

                    // Trip Summary Strip
                    Row(
                        modifier = Modifier
                            .weight(0.55f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardBg)
                            .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("TRIP", color = Color(0xFF64748B), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(String.format(Locale.US, "%.1f km", data.tripKm), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        val mins = data.driveSeconds / 60
                        val secs = data.driveSeconds % 60
                        Column(horizontalAlignment = Alignment.End) {
                            Text("DRIVE TIME", color = Color(0xFF64748B), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(String.format(Locale.US, "%02d:%02d", mins, secs), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // RIGHT: 3 LIVE TELEMETRY CARDS
                Column(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val tempColor = if (data.coolantTempC >= 102) Color(0xFFFF3B30) else Color(0xFF30D158)
                    TelemetryCard("COOLANT TEMP", "${data.coolantTempC}°C", (data.coolantTempC / 120f).coerceIn(0f, 1f), tempColor, cardBg, borderCol, Modifier.weight(1f))
                    TelemetryCard("ENGINE LOAD", "${data.engineLoadPct}%", (data.engineLoadPct / 100f).coerceIn(0f, 1f), Color(0xFFF59E0B), cardBg, borderCol, Modifier.weight(1f))
                    TelemetryCard("THROTTLE POS", "${data.throttlePct}%", (data.throttlePct / 100f).coerceIn(0f, 1f), Color(0xFF8B5CF6), cardBg, borderCol, Modifier.weight(1f))
                }
            }

            // BOTTOM QUICK DOCK
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DockButton("Navigation", cardBg, borderCol, accent, Modifier.weight(1f)) {
                    onLaunchApp("com.google.android.apps.maps")
                }
                DockButton("Music", cardBg, borderCol, accent, Modifier.weight(1f)) {
                    onLaunchApp("com.spotify.music")
                }
                DockButton("Phone", cardBg, borderCol, accent, Modifier.weight(1f)) {
                    onOpenDialer()
                }
                DockButton("Apps (${apps.size})", accent.copy(alpha = 0.2f), accent, Color.White, Modifier.weight(1f)) {
                    showApps = true
                }
                DockButton("Bluetooth", cardBg, borderCol, accent, Modifier.weight(1f)) {
                    onOpenBluetooth()
                }
            }
        }

        // ALL APPS DRAWER OVERLAY
        if (showApps) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xF0080C12))
                    .padding(24.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Installed Apps", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(cardBg)
                                .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                                .clickable { showApps = false }
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text("Close", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 110.dp),
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(apps) { app ->
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(cardBg)
                                    .border(1.dp, borderCol, RoundedCornerShape(16.dp))
                                    .clickable {
                                        showApps = false
                                        onLaunchApp(app.packageName)
                                    }
                                    .padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = app.label,
                                    modifier = Modifier.size(48.dp)
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = app.label,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }

        // PAIRED BLUETOOTH DEVICE PICKER OVERLAY
        if (showDevices) {
            DevicePickerDialog(
                devices = pairedDevices,
                cardBg = cardBg,
                borderCol = borderCol,
                accent = accent,
                onSelect = { addr ->
                    showDevices = false
                    onConnectDevice(addr)
                },
                onOpenSettings = {
                    showDevices = false
                    onOpenBluetooth()
                },
                onDismiss = { showDevices = false }
            )
        }
    }
}

@Composable
fun ArcGauge(
    value: Float,
    maxValue: Float,
    label: String,
    unit: String,
    accent: Color,
    numberSize: Int = 62
) {
    val ratio = (value / maxValue).coerceIn(0f, 1f)
    Box(modifier = Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = size.minDimension * 0.095f
            val diameter = size.minDimension - strokeWidth
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            val arcSize = Size(diameter, diameter)

            drawArc(
                color = Color(0xFF1F2A3A),
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
            drawArc(
                color = accent,
                startAngle = 135f,
                sweepAngle = 270f * ratio,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Color.White, fontSize = numberSize.sp, fontWeight = FontWeight.ExtraBold)
            Text(unit, color = Color(0xFF94A3B8), fontSize = 13.sp, letterSpacing = 1.5.sp)
        }
    }
}

@Composable
fun TelemetryCard(
    label: String,
    value: String,
    progress: Float,
    color: Color,
    cardBg: Color,
    borderCol: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cardBg)
            .border(1.dp, borderCol, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = color,
            trackColor = Color(0xFF1F2A3A)
        )
    }
}

@Composable
fun TopPill(
    text: String,
    bg: Color,
    border: Color,
    dotColor: Color,
    onClick: (() -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(7.dp))
        Text(text, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun DockButton(
    label: String,
    bg: Color,
    border: Color,
    textColor: Color,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@SuppressLint("MissingPermission")
@Composable
fun DevicePickerDialog(
    devices: List<BluetoothDevice>,
    cardBg: Color,
    borderCol: Color,
    accent: Color,
    onSelect: (String?) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xBB000000))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(cardBg)
                .border(1.dp, borderCol, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Select ELM327 Adapter", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (devices.isEmpty()) {
                Text("No paired Bluetooth devices found.", color = Color(0xFF94A3B8), fontSize = 14.sp)
            } else {
                devices.take(6).forEach { device ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1C2736))
                            .clickable { onSelect(device.address) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(device.name ?: "Unknown Device", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("Connect", color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DockButton("Bluetooth Settings", Color(0xFF1F2A3A), borderCol, Color.White, Modifier.weight(1f), onOpenSettings)
                DockButton("Close", Color(0xFF1F2A3A), borderCol, Color.White, Modifier.weight(1f), onDismiss)
            }
        }
    }
}

package com.apexdrive.launcher

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val obdManager = ObdManager()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { obdManager.connectAndPoll(scope = lifecycleScope) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestBluetoothAndStart()

        setContent {
            val data by obdManager.telemetry.collectAsState()
            CarDashboardScreen(
                data = data,
                onReconnect = { obdManager.connectAndPoll(scope = lifecycleScope) },
                onLaunchMaps = { launchPackageOrFallback("com.google.android.apps.maps") },
                onLaunchMusic = { launchPackageOrFallback("com.spotify.music") },
                onOpenSettings = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
            )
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

    private fun launchPackageOrFallback(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) startActivity(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        obdManager.disconnect()
    }
}

@Composable
fun CarDashboardScreen(
    data: TelemetryData,
    onReconnect: () -> Unit,
    onLaunchMaps: () -> Unit,
    onLaunchMusic: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var currentTime by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            currentTime = fmt.format(Date())
            delay(10_000)
        }
    }

    val bg = Color(0xFF0A0E14)
    val cardBg = Color(0xFF151B24)
    val accent = Color(0xFF00D4FF)
    val tempColor = if (data.coolantTempC >= 102) Color(0xFFFF4D4F) else Color(0xFF36D399)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = currentTime,
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(cardBg)
                    .clickable { onReconnect() }
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (data.isConnected) Color(0xFF36D399) else Color(0xFFFFAB00))
                )
                Spacer(Modifier.width(8.dp))
                Text(data.status, color = Color(0xFFCBD5E1), fontSize = 14.sp)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1.2f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(24.dp))
                    .background(cardBg),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "${data.speedKmh}",
                        color = accent,
                        fontSize = 96.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text("KM/H", color = Color(0xFF94A3B8), fontSize = 20.sp, letterSpacing = 3.sp)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                GaugeCard("COOLANT TEMP", "${data.coolantTempC}°C", (data.coolantTempC / 120f).coerceIn(0f, 1f), tempColor, cardBg, Modifier.weight(1f))
                GaugeCard("ENGINE LOAD", "${data.engineLoadPct}%", (data.engineLoadPct / 100f).coerceIn(0f, 1f), Color(0xFFF59E0B), cardBg, Modifier.weight(1f))
                GaugeCard("THROTTLE POS", "${data.throttlePct}%", (data.throttlePct / 100f).coerceIn(0f, 1f), Color(0xFF8B5CF6), cardBg, Modifier.weight(1f))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            DockButton("Navigation", cardBg, Modifier.weight(1f), onLaunchMaps)
            DockButton("Music", cardBg, Modifier.weight(1f), onLaunchMusic)
            DockButton("Bluetooth", cardBg, Modifier.weight(1f), onOpenSettings)
        }
    }
}

@Composable
fun GaugeCard(
    label: String,
    value: String,
    progress: Float,
    color: Color,
    cardBg: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cardBg)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color(0xFF94A3B8), fontSize = 13.sp, fontWeight = FontWeight.Medium)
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
            trackColor = Color(0xFF253041)
        )
    }
}

@Composable
fun DockButton(label: String, bg: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

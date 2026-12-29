package io.github.lantercx.gpssimulator.ui

import android.graphics.Color as AndroidColor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lantercx.gpssimulator.model.GpxTrack
import io.github.lantercx.gpssimulator.model.SimulationMode
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TrackScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val tracks by viewModel.tracks.collectAsState()
    val selectedTrackId by viewModel.selectedTrackId.collectAsState()
    val playback by viewModel.playbackFlow.collectAsState()
    val snapshot by viewModel.snapshotFlow.collectAsState()

    val selectedTrack = tracks.firstOrNull { it.id == selectedTrackId } ?: tracks.firstOrNull()
    val isTrackActive = snapshot.active && snapshot.mode == SimulationMode.TRACK_PLAYBACK.name

    var speedSetting by remember { mutableFloatStateOf(1.0f) }
    var loopSetting by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<GpxTrack?>(null) }
    var renameText by remember { mutableStateOf("") }

    val gpxPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importGpxUri(uri)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "GPX 轨迹管理",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            FilledTonalButton(
                onClick = {
                    gpxPicker.launch(arrayOf("application/gpx+xml", "text/xml", "application/xml", "*/*"))
                }
            ) {
                Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("导入 GPX")
            }
        }

        if (tracks.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Default.Route,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "尚未导入任何 GPX 轨迹",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "支持标准 GPX 1.0 / 1.1（trk / rte / wpt），自动忽略厂商扩展。点击上方“导入 GPX”从本地选择文件，或先加载内置示例体验回放。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = { viewModel.importSampleTrack() }) {
                        Text("体验示例轨迹")
                    }
                }
            }
        } else {
            // Map Preview for selected track
            if (selectedTrack != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        TrackPreviewMap(
                            track = selectedTrack,
                            currentPoint = if (isTrackActive && playback.trackId == selectedTrack.id) {
                                playback.currentPoint
                            } else null
                        )
                    }
                }

                // Playback Control Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedTrack.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("循环", style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.width(4.dp))
                                Switch(
                                    checked = if (isTrackActive) playback.loopEnabled else loopSetting,
                                    onCheckedChange = { checked ->
                                        loopSetting = checked
                                        if (isTrackActive) viewModel.setTrackLoop(checked)
                                    }
                                )
                            }
                        }

                        // Progress Slider
                        val currentProgress = if (isTrackActive && playback.trackId == selectedTrack.id) {
                            playback.progress
                        } else 0f
                        Slider(
                            value = currentProgress,
                            onValueChange = { frac ->
                                if (isTrackActive) viewModel.seekTrack(frac)
                            },
                            enabled = isTrackActive
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatDuration(if (isTrackActive) playback.elapsedMs else 0L),
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.1f km · %d 点 · %s",
                                    selectedTrack.totalDistanceMeters / 1000.0,
                                    selectedTrack.points.size,
                                    if (selectedTrack.hasTimestamps) "原时间轴" else "按距离推算"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatDuration(selectedTrack.durationMs),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }

                        // Speed Presets
                        val speeds = listOf(0.5f, 1.0f, 2.0f, 5.0f, 10.0f, 20.0f)
                        val activeSpeed = if (isTrackActive) playback.speedMultiplier else speedSetting
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(speeds) { spd ->
                                FilterChip(
                                    selected = activeSpeed == spd,
                                    onClick = {
                                        speedSetting = spd
                                        if (isTrackActive) viewModel.setTrackSpeed(spd)
                                    },
                                    label = { Text("${spd}x") }
                                )
                            }
                        }

                        // Play / Pause / Stop buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!isTrackActive || playback.trackId != selectedTrack.id) {
                                Button(
                                    onClick = {
                                        viewModel.startTrackPlayback(selectedTrack, speedSetting, loopSetting)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("开始回放")
                                }
                            } else {
                                Button(
                                    onClick = { viewModel.toggleTrackPause() },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        if (playback.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = null
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (playback.isPaused) "继续" else "暂停")
                                }
                                Button(
                                    onClick = { viewModel.stopSimulation() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error
                                    ),
                                    modifier = Modifier.weight(0.75f)
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("停止")
                                }
                            }
                        }
                    }
                }
            }

            // Track List
            Text(
                text = "已保存轨迹（${tracks.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(tracks, key = { it.id }) { track ->
                    val isSelected = track.id == selectedTrack?.id
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.selectTrack(track.id) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%.2f km · %s · %d 点 · %s",
                                        track.totalDistanceMeters / 1000.0,
                                        formatDuration(track.durationMs),
                                        track.points.size,
                                        formatDate(track.createdAtMs)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    renameTarget = track
                                    renameText = track.name
                                }
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "重命名", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.deleteTrack(track.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名轨迹") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("轨迹名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renameTarget?.let { viewModel.renameTrack(it.id, renameText) }
                        renameTarget = null
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun TrackPreviewMap(
    track: GpxTrack,
    currentPoint: io.github.lantercx.gpssimulator.model.GeoCoordinate?
) {
    val context = LocalContext.current
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(14.5)
        }
    }

    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDetach()
        }
    }

    AndroidView(
        factory = { mapView },
        update = { mv ->
            mv.overlays.clear()
            val geoPoints = track.points.map { GeoPoint(it.latitude, it.longitude) }
            if (geoPoints.isNotEmpty()) {
                val polyline = Polyline().apply {
                    setPoints(geoPoints)
                    outlinePaint.color = AndroidColor.parseColor("#1565C0")
                    outlinePaint.strokeWidth = 8f
                }
                mv.overlays.add(polyline)
                val center = currentPoint?.let { GeoPoint(it.latitude, it.longitude) }
                    ?: geoPoints[geoPoints.size / 2]
                mv.controller.setCenter(center)

                if (currentPoint != null) {
                    val m = Marker(mv).apply {
                        position = GeoPoint(currentPoint.latitude, currentPoint.longitude)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        title = "当前回放位置"
                    }
                    mv.overlays.add(m)
                }
            }
            mv.invalidate()
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

private fun formatDate(ms: Long): String {
    return SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(ms))
}

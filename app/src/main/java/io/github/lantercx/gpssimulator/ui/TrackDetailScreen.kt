package io.github.lantercx.gpssimulator.ui

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.GpxTrack
import io.github.lantercx.gpssimulator.model.SimulationMode
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

@Composable
fun TrackDetailScreen(
    trackId: String,
    viewModel: MainViewModel,
    onEditTrack: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tracks by viewModel.tracks.collectAsState()
    val playback by viewModel.playbackFlow.collectAsState()
    val snapshot by viewModel.snapshotFlow.collectAsState()

    val track = tracks.firstOrNull { it.id == trackId }
    if (track == null) {
        onBack()
        return
    }

    val isPlayingThis = snapshot.active &&
        snapshot.mode == SimulationMode.TRACK_PLAYBACK.name &&
        playback.trackId == track.id

    var speedSetting by remember { mutableFloatStateOf(1.0f) }
    var loopSetting by remember { mutableStateOf(false) }
    var mapViewRef by remember { mutableStateOf<MapView?>(null) }

    val activeSpeed = if (isPlayingThis) playback.speedMultiplier else speedSetting
    val activeLoop = if (isPlayingThis) playback.loopEnabled else loopSetting
    val activeProgress = if (isPlayingThis) playback.progress else 0f

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Full-screen route map
        OsmTrackDetailMap(
            track = track,
            currentPoint = if (isPlayingThis) playback.currentPoint else null,
            onMapReady = { mapViewRef = it }
        )

        // Subtle top gradient scrim for status-bar legibility
        val surfaceColor = MaterialTheme.colorScheme.surface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(108.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            surfaceColor.copy(alpha = 0.88f),
                            surfaceColor.copy(alpha = 0.42f),
                            Color.Transparent
                        )
                    )
                )
        )

        // 2. Floating Top Bar: Back + Track Name Pill + Edit + Recenter
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 6.dp,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 6.dp,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = track.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)
                )
            }

            Surface(
                onClick = { onEditTrack(track.id) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 6.dp,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = "编辑轨迹",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Surface(
                onClick = {
                    val target = playback.currentPoint?.let { GeoPoint(it.latitude, it.longitude) }
                        ?: track.points[track.points.size / 2].let { GeoPoint(it.latitude, it.longitude) }
                    mapViewRef?.controller?.animateTo(target)
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 6.dp,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Rounded.MyLocation,
                        contentDescription = "居中路线",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        // 3. Bottom Playback Control Card
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // OpenTracks-style compact 3-column metrics
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricBlock(
                        label = "距离",
                        value = String.format(Locale.US, "%.2f km", track.totalDistanceMeters / 1000.0)
                    )
                    MetricBlock(
                        label = "时长",
                        value = "${formatTrackDuration(if (isPlayingThis) playback.elapsedMs else 0L)} / ${formatTrackDuration(track.durationMs)}"
                    )
                    MetricBlock(
                        label = if (isPlayingThis) "速度" else "点数",
                        value = if (isPlayingThis) {
                            String.format(Locale.US, "%.1f m/s", playback.currentSpeedMps)
                        } else {
                            "${track.points.size} 点"
                        }
                    )
                }

                // Progress slider
                Slider(
                    value = activeProgress,
                    onValueChange = { frac ->
                        if (isPlayingThis) viewModel.seekTrack(frac)
                    },
                    enabled = isPlayingThis
                )

                // Balanced single-row speed pills (all 6 visible without clipping)
                val speeds = listOf(0.5f, 1.0f, 2.0f, 5.0f, 10.0f, 20.0f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    speeds.forEach { spd ->
                        val selected = activeSpeed == spd
                        val label = if (spd == spd.toInt().toFloat()) "${spd.toInt()}x" else "${spd}x"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                )
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    speedSetting = spd
                                    if (isPlayingThis) viewModel.setTrackSpeed(spd)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Primary playback CTA + Loop toggle button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            val next = !activeLoop
                            loopSetting = next
                            if (isPlayingThis) viewModel.setTrackLoop(next)
                        },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (activeLoop) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (activeLoop) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.Repeat, contentDescription = "循环回放")
                    }

                    if (!isPlayingThis) {
                        Button(
                            onClick = { viewModel.startTrackPlayback(track, speedSetting, loopSetting) },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("开始回放")
                        }
                    } else {
                        Button(
                            onClick = { viewModel.toggleTrackPause() },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(
                                if (playback.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (playback.isPaused) "继续" else "暂停")
                        }
                        FilledTonalIconButton(
                            onClick = { viewModel.stopSimulation() },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "停止")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricBlock(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun OsmTrackDetailMap(
    track: GpxTrack,
    currentPoint: GeoCoordinate?,
    onMapReady: (MapView) -> Unit
) {
    val context = LocalContext.current
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.2)
            val mid = track.points[track.points.size / 2]
            controller.setCenter(GeoPoint(mid.latitude, mid.longitude))
        }
    }

    DisposableEffect(mapView) {
        onMapReady(mapView)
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
                    outlinePaint.color = AndroidColor.parseColor("#1A73E8")
                    outlinePaint.strokeWidth = 10f
                }
                mv.overlays.add(polyline)

                mv.overlays.add(
                    Marker(mv).apply {
                        position = geoPoints.first()
                        icon = MapMarkerFactory.createEndpointBadge(mv.context, "起", "#1E8E3E")
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = "起点"
                    }
                )
                if (geoPoints.size > 1) {
                    mv.overlays.add(
                        Marker(mv).apply {
                            position = geoPoints.last()
                            icon = MapMarkerFactory.createEndpointBadge(mv.context, "终", "#D93025")
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            title = "终点"
                        }
                    )
                }

                if (currentPoint != null) {
                    val cur = GeoPoint(currentPoint.latitude, currentPoint.longitude)
                    mv.overlays.add(
                        Marker(mv).apply {
                            position = cur
                            icon = MapMarkerFactory.createActiveBlueDot(mv.context)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            title = "当前位置"
                        }
                    )
                }
            }
            mv.invalidate()
        },
        modifier = Modifier.fillMaxSize()
    )
}

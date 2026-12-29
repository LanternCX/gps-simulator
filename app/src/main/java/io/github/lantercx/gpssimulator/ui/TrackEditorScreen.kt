package io.github.lantercx.gpssimulator.ui

import android.graphics.Color as AndroidColor
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lantercx.gpssimulator.engine.RouteSpeedPreset
import io.github.lantercx.gpssimulator.engine.TrackEditorEngine
import io.github.lantercx.gpssimulator.model.GeoCoordinate
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TrackEditorScreen(
    editingTrackId: String?,
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tracks by viewModel.tracks.collectAsState()
    val existingTrack = remember(editingTrackId, tracks) {
        editingTrackId?.let { id -> tracks.firstOrNull { it.id == id } }
    }
    val initialCenter by viewModel.selectedCoordinate.collectAsState()

    val editor = remember(editingTrackId) {
        val initialPts = existingTrack?.let { TrackEditorEngine.sampleEditableWaypoints(it) } ?: emptyList()
        val initialSpeed = if (existingTrack != null && existingTrack.durationMs > 0L && existingTrack.totalDistanceMeters > 1.0) {
            existingTrack.totalDistanceMeters / (existingTrack.durationMs / 1000.0)
        } else {
            RouteSpeedPreset.BIKE.speedMps
        }
        TrackEditorEngine(initialPts, initialSpeed)
    }

    // State revision counter to trigger Compose recomposition on editor mutations
    var revision by remember { mutableIntStateOf(0) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var trackNameInput by remember(existingTrack) {
        mutableStateOf(
            existingTrack?.name ?: "自定义轨迹 ${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())}"
        )
    }

    // Read state via revision so UI always reflects latest edits
    val waypoints = remember(revision) { editor.waypoints }
    val selectedIdx = remember(revision) { editor.selectedIndex }
    val previewPath = remember(revision) { editor.previewPolylinePoints() }
    val distanceM = remember(revision) { editor.estimatedDistanceMeters() }
    val durationMs = remember(revision) { editor.estimatedDurationMs() }
    val speedMps = remember(revision) { editor.speedMps }
    val canUndo = remember(revision) { editor.canUndo }
    val canRedo = remember(revision) { editor.canRedo }
    val isDirty = remember(revision) { editor.isDirty }

    fun requestExit() {
        if (isDirty) showDiscardDialog = true else onBack()
    }

    BackHandler { requestExit() }

    Box(modifier = modifier.fillMaxSize()) {
        // Full-screen interactive map canvas
        OsmTrackEditorMap(
            initialCenter = existingTrack?.points?.firstOrNull()?.let {
                GeoCoordinate(it.latitude, it.longitude, it.elevation)
            } ?: initialCenter,
            waypoints = waypoints,
            previewPath = previewPath,
            selectedIndex = selectedIdx,
            onTapMap = { lat, lon ->
                editor.appendPoint(lat, lon)
                revision++
            },
            onSelectWaypoint = { idx ->
                editor.selectPoint(if (selectedIdx == idx) null else idx)
                revision++
            },
            onDragWaypoint = { idx, lat, lon ->
                editor.movePoint(idx, lat, lon)
                revision++
            }
        )

        // Subtle top gradient scrim for clean status-bar legibility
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

        // Floating Top Bar: Back + Title Pill + Undo/Redo
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { requestExit() },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (existingTrack != null) "编辑轨迹" else "新建轨迹",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp
                ) {
                    Row {
                        IconButton(
                            onClick = {
                                if (editor.undo()) revision++
                            },
                            enabled = canUndo
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "撤销")
                        }
                        IconButton(
                            onClick = {
                                if (editor.redo()) revision++
                            },
                            enabled = canRedo
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "重做")
                        }
                    }
                }
            }

            // Helpful lightweight guidance pill
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                shadowElevation = 3.dp
            ) {
                Text(
                    text = when {
                        waypoints.isEmpty() -> "点击地图添加起点，继续点击绘制路线"
                        waypoints.size == 1 -> "再点击地图添加下一个路径点（至少 2 点）"
                        selectedIdx != null -> "已选中第 ${selectedIdx + 1} 点 · 长按标记可拖动调整位置"
                        else -> "点击地图继续加点 · 点按或长按标记可编辑"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // Bottom Editor Control Card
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
                // Live route stats
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    EditorStat("里程", String.format(Locale.US, "%.2f km", distanceM / 1000.0))
                    EditorStat("预计时长", if (durationMs > 0L) formatTrackDuration(durationMs) else "--:--")
                    EditorStat("路径点", "${waypoints.size} 点")
                }

                // Contextual point-editing actions when a waypoint is selected
                if (selectedIdx != null && selectedIdx in waypoints.indices) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (selectedIdx < waypoints.lastIndex) {
                            AssistChip(
                                onClick = {
                                    if (editor.insertMidpointAfterSelected()) revision++
                                },
                                leadingIcon = {
                                    Icon(Icons.Rounded.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("后方插点") }
                            )
                        }
                        AssistChip(
                            onClick = {
                                editor.deletePoint(selectedIdx)
                                revision++
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("删除第 ${selectedIdx + 1} 点") }
                        )
                    }
                }

                // Balanced 4-column speed preset selector — all 4 options visible at a glance without clipping
                val presetSpecs = listOf(
                    Triple(RouteSpeedPreset.WALK, "步行", "5 km/h"),
                    Triple(RouteSpeedPreset.JOG, "慢跑", "10 km/h"),
                    Triple(RouteSpeedPreset.BIKE, "骑行", "18 km/h"),
                    Triple(RouteSpeedPreset.DRIVE, "驾车", "50 km/h")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presetSpecs.forEach { (preset, shortTitle, subLabel) ->
                        val selected = kotlin.math.abs(speedMps - preset.speedMps) < 0.25
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                )
                                .border(
                                    width = if (selected) 1.5.dp else 0.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    editor.setSpeedMps(preset.speedMps)
                                    revision++
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = shortTitle,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = subLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Bottom action row: Clear + Save
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            editor.clearAll()
                            revision++
                        },
                        enabled = waypoints.isNotEmpty(),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = "清空路径点",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { showSaveDialog = true },
                        enabled = waypoints.size >= 2,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("保存轨迹")
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("保存轨迹") },
            text = {
                OutlinedTextField(
                    value = trackNameInput,
                    onValueChange = { trackNameInput = it },
                    label = { Text("轨迹名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val built = editor.buildTrack(
                            name = trackNameInput,
                            existingTrackId = existingTrack?.id
                        )
                        val saved = viewModel.saveEditedTrack(built)
                        showSaveDialog = false
                        onSaved(saved.id)
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("取消") }
            }
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("放弃未保存的修改？") },
            text = { Text("当前路线尚未保存，退出后已绘制的路径点将丢失。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    }
                ) { Text("放弃") }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("继续编辑") }
            }
        )
    }
}

@Composable
private fun EditorStat(label: String, value: String) {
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
private fun OsmTrackEditorMap(
    initialCenter: GeoCoordinate,
    waypoints: List<GeoCoordinate>,
    previewPath: List<GeoCoordinate>,
    selectedIndex: Int?,
    onTapMap: (Double, Double) -> Unit,
    onSelectWaypoint: (Int) -> Unit,
    onDragWaypoint: (Int, Double, Double) -> Unit
) {
    val context = LocalContext.current
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.5)
            controller.setCenter(GeoPoint(initialCenter.latitude, initialCenter.longitude))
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
            mv.overlays.add(
                MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                        onTapMap(p.latitude, p.longitude)
                        return true
                    }

                    override fun longPressHelper(p: GeoPoint): Boolean {
                        onTapMap(p.latitude, p.longitude)
                        return true
                    }
                })
            )

            if (previewPath.size >= 2) {
                val polyline = Polyline().apply {
                    setPoints(previewPath.map { GeoPoint(it.latitude, it.longitude) })
                    outlinePaint.color = AndroidColor.parseColor("#1A73E8")
                    outlinePaint.strokeWidth = 10f
                }
                mv.overlays.add(polyline)
            }

            waypoints.forEachIndexed { idx, pt ->
                val marker = Marker(mv).apply {
                    position = GeoPoint(pt.latitude, pt.longitude)
                    icon = MapMarkerFactory.createWaypointBadge(
                        context = mv.context,
                        number = idx + 1,
                        isSelected = selectedIndex == idx,
                        isStart = idx == 0,
                        isEnd = waypoints.size > 1 && idx == waypoints.lastIndex
                    )
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    isDraggable = true
                    title = when (idx) {
                        0 -> "起点 (#1)"
                        waypoints.lastIndex -> "终点 (#${idx + 1})"
                        else -> "路径点 #${idx + 1}"
                    }
                    setOnMarkerClickListener { _, _ ->
                        onSelectWaypoint(idx)
                        true
                    }
                    setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                        override fun onMarkerDrag(m: Marker?) {}
                        override fun onMarkerDragStart(m: Marker?) {}
                        override fun onMarkerDragEnd(m: Marker?) {
                            val pos = m?.position ?: return
                            onDragWaypoint(idx, pos.latitude, pos.longitude)
                        }
                    })
                }
                mv.overlays.add(marker)
            }
            mv.invalidate()
        },
        modifier = Modifier.fillMaxSize()
    )
}

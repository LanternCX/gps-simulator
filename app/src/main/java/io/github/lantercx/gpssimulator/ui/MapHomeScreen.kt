package io.github.lantercx.gpssimulator.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lantercx.gpssimulator.engine.GpxParser
import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.SimulationMode
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.util.Locale

@Composable
fun MapHomeScreen(
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit,
    onOpenTrackDetail: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedCoord by viewModel.selectedCoordinate.collectAsState()
    val snapshot by viewModel.snapshotFlow.collectAsState()
    val playback by viewModel.playbackFlow.collectAsState()
    val savedPlaces by viewModel.savedPlaces.collectAsState()
    val tracks by viewModel.tracks.collectAsState()
    val heartbeat by viewModel.heartbeatFlow.collectAsState()
    val clipboard = LocalClipboardManager.current

    var mapViewRef by remember { mutableStateOf<MapView?>(null) }
    var sheetExpanded by remember { mutableStateOf(false) }
    var showCoordinateSheet by remember { mutableStateOf(false) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var placeNameInput by remember { mutableStateOf("") }

    val isActive = snapshot.active
    val isFixedActive = isActive && snapshot.mode == SimulationMode.FIXED_POINT.name
    val isTrackActive = isActive && snapshot.mode == SimulationMode.TRACK_PLAYBACK.name
    val sysAlive = heartbeat.isSystemServerAlive(SystemClock.elapsedRealtime())

    val matchedPlace = remember(selectedCoord, savedPlaces) {
        savedPlaces.firstOrNull {
            GpxParser.haversineMeters(
                it.latitude, it.longitude,
                selectedCoord.latitude, selectedCoord.longitude
            ) < 15.0
        }
    }

    val selectedMovedFromActive = remember(isFixedActive, selectedCoord, snapshot) {
        if (!isFixedActive) false
        else GpxParser.haversineMeters(
            selectedCoord.latitude, selectedCoord.longitude,
            snapshot.latitude, snapshot.longitude
        ) > 5.0
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Full-screen Map Canvas
        OsmFullScreenMap(
            selectedCoord = selectedCoord,
            activeSnapshot = if (isActive) GeoCoordinate(snapshot.latitude, snapshot.longitude) else null,
            onTapPoint = { lat, lon ->
                viewModel.selectCoordinate(selectedCoord.copy(latitude = lat, longitude = lon))
            },
            onMapReady = { mapViewRef = it }
        )

        // Subtle top gradient scrim so status bar clock/battery stay crisp over map labels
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

        // 2. Floating Top Search Pill + Circular Settings Button
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .clickable { showCoordinateSheet = true },
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = matchedPlace?.name
                                ?: String.format(
                                    Locale.US,
                                    "%.5f, %.5f",
                                    selectedCoord.latitude,
                                    selectedCoord.longitude
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val clip = clipboard.getText()?.text.orEmpty()
                                val parsed = viewModel.pasteCoordinates(clip)
                                if (parsed != null) {
                                    mapViewRef?.controller?.animateTo(
                                        GeoPoint(parsed.latitude, parsed.longitude)
                                    )
                                }
                            }
                        ) {
                            Icon(
                                Icons.Rounded.ContentPaste,
                                contentDescription = "粘贴坐标",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Circular Settings Entry
                Surface(
                    onClick = onOpenSettings,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = "设置",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        if (sysAlive) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.tertiary)
                            )
                        }
                    }
                }
            }

            // Compact active status pill (non-intrusive)
            if (isActive) {
                Surface(
                    onClick = {
                        if (isTrackActive && playback.trackId != null) {
                            onOpenTrackDetail(playback.trackId!!)
                        } else {
                            mapViewRef?.controller?.animateTo(
                                GeoPoint(snapshot.latitude, snapshot.longitude)
                            )
                        }
                    },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shadowElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiary)
                        )
                        Text(
                            text = if (isTrackActive) {
                                "轨迹模拟中 · ${(playback.progress * 100).toInt()}%"
                            } else {
                                "正在模拟 · 定点"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 3. Bottom Area: Floating Recenter FAB + Draggable Expandable Bottom Sheet
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            // Right-side lightweight Recenter FAB floating cleanly above the sheet
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 16.dp, bottom = 12.dp)
            ) {
                Surface(
                    onClick = {
                        val target = if (isActive) {
                            GeoPoint(snapshot.latitude, snapshot.longitude)
                        } else {
                            GeoPoint(selectedCoord.latitude, selectedCoord.longitude)
                        }
                        mapViewRef?.controller?.animateTo(target)
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.MyLocation,
                            contentDescription = "回到当前点",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Draggable Bottom Sheet Surface
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Drag handle (tap or drag up/down to expand/collapse)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures { _, dragAmount ->
                                    if (dragAmount < -12f) sheetExpanded = true
                                    else if (dragAmount > 12f) sheetExpanded = false
                                }
                            }
                            .clickable { sheetExpanded = !sheetExpanded }
                            .padding(top = 10.dp, bottom = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outline)
                        )
                    }

                    // Collapsed peek header: title + coordinates + quick icons
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { sheetExpanded = !sheetExpanded },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    matchedPlace != null -> matchedPlace.name
                                    isFixedActive && !selectedMovedFromActive -> "当前模拟位置"
                                    isTrackActive -> "轨迹回放中"
                                    else -> "已选位置"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.5f, %.5f · 海拔 %.0fm",
                                    selectedCoord.latitude,
                                    selectedCoord.longitude,
                                    selectedCoord.altitude
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { showCoordinateSheet = true }) {
                            Icon(
                                Icons.Rounded.EditLocationAlt,
                                contentDescription = "输入坐标",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                placeNameInput = ""
                                showSaveDialog = true
                            }
                        ) {
                            Icon(
                                Icons.Rounded.BookmarkAdd,
                                contentDescription = "收藏此点",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Primary CTA row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when {
                            isFixedActive && !selectedMovedFromActive -> {
                                Button(
                                    onClick = { viewModel.stopSimulation() },
                                    shape = RoundedCornerShape(24.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("停止模拟")
                                }
                            }

                            isFixedActive && selectedMovedFromActive -> {
                                Button(
                                    onClick = { viewModel.startOrUpdateFixedSimulation() },
                                    shape = RoundedCornerShape(24.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("更新到此位置")
                                }
                                FilledTonalIconButton(
                                    onClick = { viewModel.stopSimulation() },
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                                    ),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "停止模拟")
                                }
                            }

                            else -> {
                                Button(
                                    onClick = { viewModel.startOrUpdateFixedSimulation() },
                                    shape = RoundedCornerShape(24.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("开始模拟")
                                }
                            }
                        }
                    }

                    // Expanded section: quick actions + saved places + recent track
                    AnimatedVisibility(visible = sheetExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AssistChip(
                                    onClick = { showCoordinateSheet = true },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.EditLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text("手动坐标") }
                                )
                                AssistChip(
                                    onClick = {
                                        val clip = clipboard.getText()?.text.orEmpty()
                                        val parsed = viewModel.pasteCoordinates(clip)
                                        if (parsed != null) {
                                            mapViewRef?.controller?.animateTo(
                                                GeoPoint(parsed.latitude, parsed.longitude)
                                            )
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text("粘贴") }
                                )
                                AssistChip(
                                    onClick = {
                                        placeNameInput = ""
                                        showSaveDialog = true
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.BookmarkBorder, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text("收藏") }
                                )
                            }

                            Text(
                                text = "常用位置",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (savedPlaces.isEmpty()) {
                                Text(
                                    text = "暂无收藏点，点击上方“收藏”即可保存常用地点。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    savedPlaces.forEach { place ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .clickable {
                                                    viewModel.applyPlace(place)
                                                    mapViewRef?.controller?.animateTo(
                                                        GeoPoint(place.latitude, place.longitude)
                                                    )
                                                    sheetExpanded = false
                                                }
                                                .padding(vertical = 8.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Place,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = place.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = String.format(
                                                        Locale.US,
                                                        "%.5f, %.5f",
                                                        place.latitude,
                                                        place.longitude
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(onClick = { viewModel.deletePlace(place.id) }) {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = "删除收藏",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            val recentTrack = tracks.firstOrNull()
                            if (recentTrack != null) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onOpenTrackDetail(recentTrack.id) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.secondaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.Route,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "最近轨迹 · ${recentTrack.name}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%.2f km · %d 点",
                                                recentTrack.totalDistanceMeters / 1000.0,
                                                recentTrack.points.size
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCoordinateSheet) {
        CoordinateInputSheet(
            initialCoordinate = selectedCoord,
            onDismiss = { showCoordinateSheet = false },
            onPasteRaw = { raw -> viewModel.pasteCoordinates(raw) },
            onApplyCoordinate = { lat, lon, alt, acc ->
                val ok = viewModel.applyManualInput(lat, lon, alt, acc)
                if (ok) {
                    val c = viewModel.selectedCoordinate.value
                    mapViewRef?.controller?.animateTo(GeoPoint(c.latitude, c.longitude))
                }
                ok
            },
            onRequestSave = { lat, lon, alt, acc ->
                if (viewModel.applyManualInput(lat, lon, alt, acc)) {
                    showCoordinateSheet = false
                    placeNameInput = ""
                    showSaveDialog = true
                }
            }
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("收藏位置") },
            text = {
                OutlinedTextField(
                    value = placeNameInput,
                    onValueChange = { placeNameInput = it },
                    label = { Text("名称") },
                    placeholder = { Text("例如：公司 / 公园") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.saveCurrentPlace(placeNameInput)
                        showSaveDialog = false
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun OsmFullScreenMap(
    selectedCoord: GeoCoordinate,
    activeSnapshot: GeoCoordinate?,
    onTapPoint: (Double, Double) -> Unit,
    onMapReady: (MapView) -> Unit
) {
    val context = LocalContext.current
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.5)
            controller.setCenter(GeoPoint(selectedCoord.latitude, selectedCoord.longitude))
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
            mv.overlays.add(
                MapEventsOverlay(object : MapEventsReceiver {
                    override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                        onTapPoint(p.latitude, p.longitude)
                        return true
                    }

                    override fun longPressHelper(p: GeoPoint): Boolean {
                        onTapPoint(p.latitude, p.longitude)
                        return true
                    }
                })
            )

            val selectedIcon = MapMarkerFactory.createSelectedPin(mv.context)
            val activeDotIcon = MapMarkerFactory.createActiveBlueDot(mv.context)

            if (activeSnapshot != null) {
                val activeMarker = Marker(mv).apply {
                    position = GeoPoint(activeSnapshot.latitude, activeSnapshot.longitude)
                    icon = activeDotIcon
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = "当前模拟位置"
                }
                mv.overlays.add(activeMarker)

                val movedAway = GpxParser.haversineMeters(
                    selectedCoord.latitude, selectedCoord.longitude,
                    activeSnapshot.latitude, activeSnapshot.longitude
                ) > 5.0
                if (movedAway) {
                    val selectedMarker = Marker(mv).apply {
                        position = GeoPoint(selectedCoord.latitude, selectedCoord.longitude)
                        icon = selectedIcon
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        title = "已选位置"
                    }
                    mv.overlays.add(selectedMarker)
                }
            } else {
                val selectedMarker = Marker(mv).apply {
                    position = GeoPoint(selectedCoord.latitude, selectedCoord.longitude)
                    icon = selectedIcon
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = "已选位置"
                }
                mv.overlays.add(selectedMarker)
            }
            mv.invalidate()
        },
        modifier = Modifier.fillMaxSize()
    )
}

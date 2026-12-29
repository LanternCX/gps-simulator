package io.github.lantercx.gpssimulator.ui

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.SimulationMode
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.util.Locale

@Composable
fun LocationScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val selectedCoord by viewModel.selectedCoordinate.collectAsState()
    val snapshot by viewModel.snapshotFlow.collectAsState()
    val savedPlaces by viewModel.savedPlaces.collectAsState()
    val clipboard = LocalClipboardManager.current

    var latText by remember { mutableStateOf(String.format(Locale.US, "%.6f", selectedCoord.latitude)) }
    var lonText by remember { mutableStateOf(String.format(Locale.US, "%.6f", selectedCoord.longitude)) }
    var altText by remember { mutableStateOf(String.format(Locale.US, "%.1f", selectedCoord.altitude)) }
    var accText by remember { mutableStateOf(String.format(Locale.US, "%.1f", selectedCoord.accuracy)) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var placeNameInput by remember { mutableStateOf("") }
    var mapViewRef by remember { mutableStateOf<MapView?>(null) }

    LaunchedEffect(selectedCoord) {
        latText = String.format(Locale.US, "%.6f", selectedCoord.latitude)
        lonText = String.format(Locale.US, "%.6f", selectedCoord.longitude)
        altText = String.format(Locale.US, "%.1f", selectedCoord.altitude)
        accText = String.format(Locale.US, "%.1f", selectedCoord.accuracy)
    }

    val isActive = snapshot.active
    val isFixedActive = isActive && snapshot.mode == SimulationMode.FIXED_POINT.name

    Column(modifier = modifier.fillMaxSize()) {
        // Map Area
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.05f)
        ) {
            OsmLocationMap(
                selectedCoord = selectedCoord,
                activeSnapshot = if (isActive) GeoCoordinate(snapshot.latitude, snapshot.longitude) else null,
                onTapPoint = { lat, lon ->
                    viewModel.selectCoordinate(
                        selectedCoord.copy(latitude = lat, longitude = lon)
                    )
                },
                onMapReady = { mapViewRef = it }
            )

            // Status Pill
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp),
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 4.dp,
                color = if (isActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
                }
            ) {
                Text(
                    text = if (isActive) {
                        String.format(
                            Locale.US,
                            "模拟运行中 · %.5f, %.5f",
                            snapshot.latitude, snapshot.longitude
                        )
                    } else {
                        "未模拟 · 点击地图或输入 WGS-84 坐标"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }

            // Recenter Button
            FilledTonalIconButton(
                onClick = {
                    val target = if (isActive) {
                        GeoPoint(snapshot.latitude, snapshot.longitude)
                    } else {
                        GeoPoint(selectedCoord.latitude, selectedCoord.longitude)
                    }
                    mapViewRef?.controller?.animateTo(target)
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
            ) {
                Icon(Icons.Default.MyLocation, contentDescription = "回到当前点")
            }
        }

        // Control Panel
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1.0f),
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = latText,
                        onValueChange = { latText = it },
                        label = { Text("纬度 (WGS-84)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = lonText,
                        onValueChange = { lonText = it },
                        label = { Text("经度 (WGS-84)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = altText,
                        onValueChange = { altText = it },
                        label = { Text("海拔 (m)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = accText,
                        onValueChange = { accText = it },
                        label = { Text("精度 (m)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val clip = clipboard.getText()?.text.orEmpty()
                            val parsed = viewModel.pasteCoordinates(clip)
                            if (parsed != null) {
                                mapViewRef?.controller?.animateTo(GeoPoint(parsed.latitude, parsed.longitude))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("粘贴坐标")
                    }
                    FilledTonalButton(
                        onClick = {
                            if (viewModel.applyManualInput(latText, lonText, altText, accText)) {
                                placeNameInput = ""
                                showSaveDialog = true
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("收藏此点")
                    }
                }

                // Primary Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (viewModel.applyManualInput(latText, lonText, altText, accText)) {
                                viewModel.startOrUpdateFixedSimulation()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (isFixedActive) "更新模拟点" else "开始模拟")
                    }
                    if (isActive) {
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

                // Saved Places
                Text(
                    text = "常用位置（${savedPlaces.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )

                if (savedPlaces.isEmpty()) {
                    Text(
                        text = "暂无收藏点，可在选点后点击“收藏此点”保存到本地。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(savedPlaces, key = { it.id }) { place ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                ),
                                modifier = Modifier.clickable {
                                    viewModel.applyPlace(place)
                                    mapViewRef?.controller?.animateTo(
                                        GeoPoint(place.latitude, place.longitude)
                                    )
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = place.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%.4f, %.4f",
                                                place.latitude, place.longitude
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.deletePlace(place.id) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "删除收藏",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("收藏常用位置") },
            text = {
                OutlinedTextField(
                    value = placeNameInput,
                    onValueChange = { placeNameInput = it },
                    label = { Text("位置名称") },
                    placeholder = { Text("例如：公司 / 测试点 A") },
                    singleLine = true,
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
private fun OsmLocationMap(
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
            controller.setZoom(15.0)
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

            val selectedMarker = Marker(mv).apply {
                position = GeoPoint(selectedCoord.latitude, selectedCoord.longitude)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = "已选坐标"
            }
            mv.overlays.add(selectedMarker)

            if (activeSnapshot != null) {
                val activeMarker = Marker(mv).apply {
                    position = GeoPoint(activeSnapshot.latitude, activeSnapshot.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = "当前模拟点"
                }
                mv.overlays.add(activeMarker)
            }
            mv.invalidate()
        },
        modifier = Modifier.fillMaxSize()
    )
}

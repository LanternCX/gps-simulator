package io.github.lantercx.gpssimulator.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.lantercx.gpssimulator.data.AppStorage
import io.github.lantercx.gpssimulator.data.ModuleHeartbeat
import io.github.lantercx.gpssimulator.data.SnapshotStore
import io.github.lantercx.gpssimulator.engine.CoordinateValidator
import io.github.lantercx.gpssimulator.engine.GpxParser
import io.github.lantercx.gpssimulator.engine.ValidationResult
import io.github.lantercx.gpssimulator.ipc.WakeSignal
import io.github.lantercx.gpssimulator.model.GeoCoordinate
import io.github.lantercx.gpssimulator.model.GpxTrack
import io.github.lantercx.gpssimulator.model.InstalledAppItem
import io.github.lantercx.gpssimulator.model.PlaybackUiState
import io.github.lantercx.gpssimulator.model.SavedPlace
import io.github.lantercx.gpssimulator.model.SelfCheckItem
import io.github.lantercx.gpssimulator.model.SimulationMode
import io.github.lantercx.gpssimulator.model.SimulationSnapshot
import io.github.lantercx.gpssimulator.model.TargetUidFilter
import io.github.lantercx.gpssimulator.selfcheck.SelfCheckRunner
import io.github.lantercx.gpssimulator.service.SimulationForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val storage = AppStorage(File(application.filesDir, "gps_simulator_store"))
    private val selfCheckRunner = SelfCheckRunner(application)

    val snapshotFlow: StateFlow<SimulationSnapshot> = SnapshotStore.snapshotFlow
    val playbackFlow: StateFlow<PlaybackUiState> = SnapshotStore.playbackFlow
    val heartbeatFlow: StateFlow<ModuleHeartbeat> = SnapshotStore.heartbeatFlow

    // Default Beijing Tiananmen WGS-84 coordinate for initial map view
    private val _selectedCoordinate = MutableStateFlow(GeoCoordinate(39.904200, 116.407400, 43.5, 5.0f))
    val selectedCoordinate: StateFlow<GeoCoordinate> = _selectedCoordinate.asStateFlow()

    private val _savedPlaces = MutableStateFlow<List<SavedPlace>>(emptyList())
    val savedPlaces: StateFlow<List<SavedPlace>> = _savedPlaces.asStateFlow()

    private val _tracks = MutableStateFlow<List<GpxTrack>>(emptyList())
    val tracks: StateFlow<List<GpxTrack>> = _tracks.asStateFlow()

    private val _selectedTrackId = MutableStateFlow<String?>(null)
    val selectedTrackId: StateFlow<String?> = _selectedTrackId.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppItem>> = _installedApps.asStateFlow()

    private val _selectedTargetPackages = MutableStateFlow<Set<String>>(emptySet())
    val selectedTargetPackages: StateFlow<Set<String>> = _selectedTargetPackages.asStateFlow()

    private val _selfCheckResults = MutableStateFlow<List<SelfCheckItem>>(emptyList())
    val selfCheckResults: StateFlow<List<SelfCheckItem>> = _selfCheckResults.asStateFlow()

    private val _isRunningSelfCheck = MutableStateFlow(false)
    val isRunningSelfCheck: StateFlow<Boolean> = _isRunningSelfCheck.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    init {
        loadInitialData()
    }

    private fun loadInitialData() {
        viewModelScope.launch(Dispatchers.IO) {
            val places = storage.loadPlaces()
            val tracks = storage.loadTracks()
            val targetPkgs = storage.loadTargetPackages()
            val apps = querySelectableApps()

            _savedPlaces.value = places
            _tracks.value = tracks
            _selectedTrackId.value = tracks.firstOrNull()?.id
            _installedApps.value = apps
            _selectedTargetPackages.value = targetPkgs
            syncTargetUidsToStore(targetPkgs, apps)
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showMessage(msg: String) {
        _toastMessage.value = msg
    }

    fun selectCoordinate(coord: GeoCoordinate) {
        _selectedCoordinate.value = coord
    }

    fun applyManualInput(lat: String, lon: String, alt: String, acc: String): Boolean {
        return when (val res = CoordinateValidator.validate(lat, lon, alt, acc)) {
            is ValidationResult.Valid -> {
                _selectedCoordinate.value = res.coordinate
                true
            }

            is ValidationResult.Invalid -> {
                showMessage(res.reason)
                false
            }
        }
    }

    fun pasteCoordinates(raw: String): GeoCoordinate? {
        return when (val res = CoordinateValidator.parsePastedCoordinates(raw)) {
            is ValidationResult.Valid -> {
                _selectedCoordinate.value = res.coordinate
                showMessage("已解析并定位到粘贴坐标")
                res.coordinate
            }

            is ValidationResult.Invalid -> {
                showMessage(res.reason)
                null
            }
        }
    }

    fun saveCurrentPlace(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            showMessage("请输入收藏名称")
            return
        }
        val c = _selectedCoordinate.value
        val place = SavedPlace(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            latitude = c.latitude,
            longitude = c.longitude,
            altitude = c.altitude,
            accuracy = c.accuracy
        )
        val updated = listOf(place) + _savedPlaces.value
        _savedPlaces.value = updated
        viewModelScope.launch(Dispatchers.IO) { storage.savePlaces(updated) }
        showMessage("已收藏：$trimmed")
    }

    fun deletePlace(placeId: String) {
        val updated = _savedPlaces.value.filterNot { it.id == placeId }
        _savedPlaces.value = updated
        viewModelScope.launch(Dispatchers.IO) { storage.savePlaces(updated) }
    }

    fun applyPlace(place: SavedPlace) {
        _selectedCoordinate.value = GeoCoordinate(
            latitude = place.latitude,
            longitude = place.longitude,
            altitude = place.altitude,
            accuracy = place.accuracy
        )
        showMessage("已选中收藏点：${place.name}")
    }

    fun hasLocationPermission(): Boolean {
        val app = getApplication<Application>()
        return ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun startOrUpdateFixedSimulation() {
        if (!hasLocationPermission()) {
            showMessage("请先授予定位权限后再启动模拟")
            return
        }
        val coord = _selectedCoordinate.value
        SnapshotStore.activeFixedPoint = coord
        if (SnapshotStore.activeMode == SimulationMode.FIXED_POINT && snapshotFlow.value.active) {
            SimulationForegroundService.updateFixed(getApplication())
            showMessage("已更新模拟坐标")
        } else {
            SimulationForegroundService.startFixed(getApplication())
            showMessage("已启动定点模拟服务")
        }
    }

    fun stopSimulation() {
        SimulationForegroundService.stop(getApplication())
        showMessage("已停止模拟，恢复真实定位")
    }

    // -------------------------------------------------------------------------
    // GPX Track Management & Playback
    // -------------------------------------------------------------------------
    fun importGpxUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val resolver = getApplication<Application>().contentResolver
                val fallbackName = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".gpx")
                    ?: "导入轨迹"
                val track = resolver.openInputStream(uri)?.use { input ->
                    GpxParser.parse(input, fallbackName)
                } ?: throw IllegalArgumentException("无法读取所选文件")

                val updated = listOf(track) + _tracks.value
                _tracks.value = updated
                _selectedTrackId.value = track.id
                storage.saveTracks(updated)
                withContext(Dispatchers.Main) {
                    showMessage("已导入轨迹：${track.name}（${track.points.size} 点）")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    showMessage("GPX 导入失败：${e.message}")
                }
            }
        }
    }

    fun importSampleTrack() {
        viewModelScope.launch(Dispatchers.IO) {
            val track = GpxParser.parse(GpxParser.createSampleGpxXml(), "示例轨迹")
            val updated = listOf(track) + _tracks.value
            _tracks.value = updated
            _selectedTrackId.value = track.id
            storage.saveTracks(updated)
            withContext(Dispatchers.Main) {
                showMessage("已加载示例轨迹：${track.name}")
            }
        }
    }

    fun selectTrack(trackId: String) {
        _selectedTrackId.value = trackId
    }

    fun saveEditedTrack(track: GpxTrack): GpxTrack {
        val current = _tracks.value
        val exists = current.any { it.id == track.id }
        val updated = if (exists) {
            current.map { if (it.id == track.id) track else it }
        } else {
            listOf(track) + current
        }
        _tracks.value = updated
        _selectedTrackId.value = track.id
        viewModelScope.launch(Dispatchers.IO) { storage.saveTracks(updated) }
        showMessage(if (exists) "已更新轨迹：${track.name}" else "已保存轨迹：${track.name}")
        return track
    }

    fun renameTrack(trackId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val updated = _tracks.value.map { if (it.id == trackId) it.copy(name = trimmed) else it }
        _tracks.value = updated
        viewModelScope.launch(Dispatchers.IO) { storage.saveTracks(updated) }
    }

    fun deleteTrack(trackId: String) {
        if (playbackFlow.value.trackId == trackId && snapshotFlow.value.active) {
            stopSimulation()
        }
        val updated = _tracks.value.filterNot { it.id == trackId }
        _tracks.value = updated
        if (_selectedTrackId.value == trackId) {
            _selectedTrackId.value = updated.firstOrNull()?.id
        }
        viewModelScope.launch(Dispatchers.IO) { storage.saveTracks(updated) }
    }

    fun startTrackPlayback(track: GpxTrack, speed: Float, loop: Boolean) {
        if (!hasLocationPermission()) {
            showMessage("请先授予定位权限后再启动轨迹回放")
            return
        }
        SnapshotStore.activeTrack = track
        SimulationForegroundService.startTrack(getApplication(), speed, loop)
        showMessage("开始回放轨迹：${track.name}")
    }

    fun toggleTrackPause() {
        SimulationForegroundService.sendCommand(
            getApplication(),
            SimulationForegroundService.ACTION_TOGGLE_PAUSE
        )
    }

    fun setTrackSpeed(speed: Float) {
        SimulationForegroundService.sendCommand(
            getApplication(),
            SimulationForegroundService.ACTION_SET_SPEED
        ) {
            putExtra(SimulationForegroundService.EXTRA_SPEED, speed)
        }
    }

    fun setTrackLoop(loop: Boolean) {
        SimulationForegroundService.sendCommand(
            getApplication(),
            SimulationForegroundService.ACTION_SET_LOOP
        ) {
            putExtra(SimulationForegroundService.EXTRA_LOOP, loop)
        }
    }

    fun seekTrack(fraction: Float) {
        SimulationForegroundService.sendCommand(
            getApplication(),
            SimulationForegroundService.ACTION_SEEK
        ) {
            putExtra(SimulationForegroundService.EXTRA_SEEK_FRACTION, fraction)
        }
    }

    // -------------------------------------------------------------------------
    // Target Fusion Filter Apps (UID >= 10000 only)
    // -------------------------------------------------------------------------
    fun toggleTargetPackage(packageName: String) {
        val current = _selectedTargetPackages.value
        val updated = if (packageName in current) current - packageName else current + packageName
        _selectedTargetPackages.value = updated
        syncTargetUidsToStore(updated, _installedApps.value)
        viewModelScope.launch(Dispatchers.IO) { storage.saveTargetPackages(updated) }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val apps = querySelectableApps()
            _installedApps.value = apps
            syncTargetUidsToStore(_selectedTargetPackages.value, apps)
        }
    }

    private fun querySelectableApps(): List<InstalledAppItem> {
        val pm = getApplication<Application>().packageManager
        val ownPkg = getApplication<Application>().packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }
        val byPackage = LinkedHashMap<String, InstalledAppItem>()
        resolved.forEach { ri ->
            val info = ri.activityInfo?.applicationInfo ?: return@forEach
            if (!TargetUidFilter.isSelectableAppUid(info.uid) || info.packageName == ownPkg) return@forEach
            byPackage.putIfAbsent(
                info.packageName,
                InstalledAppItem(
                    packageName = info.packageName,
                    label = runCatching { pm.getApplicationLabel(info).toString() }
                        .getOrDefault(info.packageName),
                    uid = info.uid
                )
            )
        }
        // Also include common fused location system packages declared in <queries> (no launcher icon)
        val knownFusedPackages = listOf(
            "com.google.android.gms",
            "com.xiaomi.metoknlp",
            "com.xiaomi.location.fused",
            "com.qualcomm.location"
        )
        knownFusedPackages.forEach { pkg ->
            if (pkg in byPackage || pkg == ownPkg) return@forEach
            val info = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
            }.getOrNull() ?: return@forEach
            if (!TargetUidFilter.isSelectableAppUid(info.uid)) return@forEach
            byPackage[pkg] = InstalledAppItem(
                packageName = pkg,
                label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg),
                uid = info.uid
            )
        }
        return byPackage.values.sortedBy { it.label.lowercase() }
    }

    private fun syncTargetUidsToStore(pkgs: Set<String>, apps: List<InstalledAppItem>) {
        val uidMap = apps.associate { it.packageName to it.uid }
        SnapshotStore.activeTargetUids = pkgs.mapNotNull { uidMap[it] }
            .filter { TargetUidFilter.isSelectableAppUid(it) }
            .toSet()
    }

    // -------------------------------------------------------------------------
    // Module Heartbeat Ping & Self-Check
    // -------------------------------------------------------------------------
    fun pingModuleHeartbeat() {
        WakeSignal.send(getApplication())
    }

    fun runSelfCheck() {
        if (_isRunningSelfCheck.value) return
        viewModelScope.launch {
            _isRunningSelfCheck.value = true
            try {
                _selfCheckResults.value = selfCheckRunner.runFullCheck()
            } finally {
                _isRunningSelfCheck.value = false
            }
        }
    }
}

package io.github.lantercx.gpssimulator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.lantercx.gpssimulator.model.SelfCheckItem
import io.github.lantercx.gpssimulator.model.SelfCheckStatus
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfCheckScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val results by viewModel.selfCheckResults.collectAsState()
    val isRunning by viewModel.isRunningSelfCheck.collectAsState()

    // Ping module heartbeat ONLY while Self-Check screen is visible
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.pingModuleHeartbeat()
            delay(1_000L)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("诊断与自检", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = { viewModel.runSelfCheck() },
                        enabled = !isRunning,
                        shape = RoundedCornerShape(20.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Text(if (isRunning) "检测中" else if (results.isEmpty()) "开始检测" else "重新检测")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isRunning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (results.isEmpty() && !isRunning) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Rounded.FactCheck,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = "检查定位与系统状态",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "验证模块心跳、系统定位通道、标志位、卫星状态、NMEA 校验与时钟连续性。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { viewModel.runSelfCheck() },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("开始检测")
                        }
                    }
                }
            } else if (results.isNotEmpty()) {
                val moduleItems = results.filter {
                    it.title.contains("心跳") || it.title.contains("权限") || it.title.contains("AppOp") || it.title.contains("会话")
                }
                val locationItems = results.filter {
                    it.title.contains("Provider") || it.title.contains("Location") || it.title.contains("GMS")
                }
                val gnssItems = results.filter {
                    it.title.contains("Gnss") || it.title.contains("NMEA")
                }
                val accounted = (moduleItems + locationItems + gnssItems).toSet()
                val remaining = results.filterNot { it in accounted }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (moduleItems.isNotEmpty()) {
                        SelfCheckGroup("模块与环境", moduleItems)
                    }
                    if (locationItems.isNotEmpty()) {
                        SelfCheckGroup("定位通道与连续性", locationItems)
                    }
                    if (gnssItems.isNotEmpty()) {
                        SelfCheckGroup("卫星与 NMEA", gnssItems)
                    }
                    if (remaining.isNotEmpty()) {
                        SelfCheckGroup("其他检查", remaining)
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun SelfCheckGroup(title: String, items: List<SelfCheckItem>) {
    SettingsSection(title = title) {
        items.forEachIndexed { idx, item ->
            val (icon, tint) = when (item.status) {
                SelfCheckStatus.PASS -> Icons.Rounded.CheckCircle to MaterialTheme.colorScheme.tertiary
                SelfCheckStatus.WARN -> Icons.Rounded.Warning to MaterialTheme.colorScheme.primary
                SelfCheckStatus.FAIL -> Icons.Rounded.Error to MaterialTheme.colorScheme.error
                SelfCheckStatus.INFO -> Icons.Rounded.Info to MaterialTheme.colorScheme.onSurfaceVariant
            }
            ListItem(
                headlineContent = {
                    Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                },
                supportingContent = {
                    Text(item.detail, style = MaterialTheme.typography.bodySmall)
                },
                leadingContent = {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface)
            )
            if (idx < items.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 54.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }
}

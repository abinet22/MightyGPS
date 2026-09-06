package com.example.ui.screens.tabs

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ComparisonSortField
import com.example.data.model.Device
import com.example.data.model.PeriodType
import com.example.data.model.VehicleComparisonRow
import com.example.ui.theme.MC
import com.example.ui.viewmodel.TraccarViewModel
import com.example.util.FleetComparisonManager
import com.example.util.UnitFormatter
import com.example.util.generateFleetComparisonPdf
import com.example.util.sharePdfReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun FleetComparisonTab(
    viewModel: TraccarViewModel,
    devices: List<Device>,
    modifier: Modifier = Modifier
) {
    com.example.ui.screens.FleetComparisonScreen(
        viewModel = viewModel,
        devices = devices,
        modifier = modifier
    )
}


@Composable
private fun LeaderCard(title: String, deviceName: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Card(colors = CardDefaults.cardColors(containerColor = MC.Surface1), shape = RoundedCornerShape(10.dp), modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(title, color = MC.TextSecondary, style = MaterialTheme.typography.labelSmall)
            Text(deviceName, color = MC.TextPrimary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = color, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun ComparisonRowCard(row: VehicleComparisonRow, isMetric: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = MC.Surface1), shape = RoundedCornerShape(10.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(row.deviceName, color = MC.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (row.failed) {
                    Text("Failed to load", color = MC.StatusOffline, style = MaterialTheme.typography.labelSmall)
                } else if (row.speedingViolations > 0) {
                    Text("${row.speedingViolations} violations", color = MC.StatusOffline, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
            if (!row.failed) {
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(UnitFormatter.distance(row.totalDistanceKm, isMetric), color = MC.AccentPrimary, style = MaterialTheme.typography.bodySmall)
                    Text(UnitFormatter.speed(row.avgSpeedKmh, isMetric) + " avg", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    Text(UnitFormatter.speed(row.maxSpeedKmh, isMetric) + " max", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    Text("${row.stopCount} stops", color = MC.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

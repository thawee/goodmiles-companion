package io.github.thawee.goodmiles.companion

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CampInsightsCard(night: NightWatch?) {
    val context = LocalContext.current
    val report by remember { CampWatch.get(context).report }.collectAsState()
    report?.let { r ->
        Text(if (night != null) "Tonight’s battery report" else "Last overnight battery report", fontWeight = FontWeight.Bold)
        Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(r.startedAtMs)), fontSize = 12.sp)
        if (night == null && r.endedAtMs == null) Text("Watch interrupted · showing the last saved samples", fontSize = 12.sp)
        if (r.batteries.isEmpty()) Text("Waiting for a fresh battery percentage. Unknown readings are excluded.", fontSize = 12.sp)
        r.batteries.forEach { b ->
            val change = if (b.usedPercent >= 0) "${b.usedPercent} percentage points used" else "${-b.usedPercent} percentage points gained"
            Text("${b.name}: ${b.firstPercent}% → ${b.lastPercent}% · $change · ${String.format(Locale.US, "%.1f h sampled", b.hours)}", fontSize = 12.sp)
        }
        Text("Based on first and last fresh samples; charging and missing intervals affect the change.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun WaterDaysText(litres: Double?) {
    val context = LocalContext.current
    val store = remember { CampInsightsStore(context) }
    var dailyUse by remember { mutableStateOf(store.dailyWaterLitres) }
    var editing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    val days = waterDaysLeft(litres, dailyUse)
    val estimate = days?.let { String.format(Locale.US, "About %.1f days", it) } ?: "Days estimate unavailable"
    TextButton(onClick = { input = dailyUse.toString(); editing = true }) {
        Text("$estimate · $dailyUse L/day · Edit", fontSize = 12.sp)
    }
    if (editing) {
        val value = input.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Daily fresh-water use") },
            text = {
                Column {
                    Text("Set the whole van’s typical daily use. Estimate = litres remaining ÷ litres per day.")
                    OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text("Litres per day") }, isError = value == null, singleLine = true)
                }
            },
            confirmButton = { TextButton(enabled = value != null, onClick = { value?.let { dailyUse = it; store.dailyWaterLitres = it }; editing = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
}

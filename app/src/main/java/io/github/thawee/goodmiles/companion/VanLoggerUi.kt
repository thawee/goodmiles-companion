package io.github.thawee.goodmiles.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

private val LogOkGreen = Color(0xFF0D9488)
private val LogWarnAmber = Color(0xFFF59E0B)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VanLoggerAndExpensesSection(
    summary: GoodmilesVehicleSummary?,
    logbook: PhoneVanLogbook,
    dieselPriceThb: Double,
    connected: Boolean,
    pushingEntries: Boolean,
    paired: Boolean = connected,
    onAddFillUp: (PhoneFillUpEntry, Boolean) -> Unit,
    onAddService: (PhoneServiceEntry, Boolean) -> Unit,
    onAddExpense: (TripExpenseEntry) -> Unit,
    onRemoveExpense: (Long) -> Unit,
    onClearExpenses: () -> Unit,
    onTripDistanceChange: (Int?) -> Unit,
    onPushPendingToVan: () -> Unit,
) {
    // Mode: 0 = Pump Fill-Up, 1 = Workshop Service, 2 = Trip Expense
    var activeTab by remember { mutableIntStateOf(0) }

    // Fill-up fields
    var fillKm by remember(summary?.odometerKm) { mutableStateOf(summary?.odometerKm?.toString().orEmpty()) }
    var fillCostThb by remember { mutableStateOf("") }
    var fillPricePerL by remember(dieselPriceThb) { mutableStateOf(dieselPriceThb.toFloat().toString()) }
    var fillLitres by remember { mutableStateOf("") }
    var fillFullTank by remember { mutableStateOf(true) }
    var addToTripExpenses by remember { mutableStateOf(true) }

    val computedLitres = remember(fillCostThb, fillPricePerL, fillLitres) {
        VanLoggerCodec.resolveLitres(fillCostThb, fillPricePerL, fillLitres)
    }

    // Service fields
    val knownItems = remember(summary?.services) {
        summary?.services?.map { it.name }?.takeIf { it.isNotEmpty() }
            ?: listOf("Engine oil & filter", "ATF fluid", "Fuel filter", "Air filter", "Brake pads")
    }
    var serviceItem by remember(knownItems) { mutableStateOf(knownItems.first()) }
    var serviceKm by remember(summary?.odometerKm) { mutableStateOf(summary?.odometerKm?.toString().orEmpty()) }
    var serviceCostThb by remember { mutableStateOf("") }
    var serviceWorkshop by remember { mutableStateOf("") }
    var serviceNotes by remember { mutableStateOf("") }

    // Expense fields
    var expenseCategory by remember { mutableStateOf(ExpenseCategory.CAMPSITE) }
    var expenseTitle by remember { mutableStateOf("") }
    var expenseAmount by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Fuel, service and expenses",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val pending = logbook.pendingSyncCount
                val syncStatus = vanSyncStatus(connected, paired, pending, pushingEntries)
                Text(
                    syncStatus.label,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = when (syncStatus.tone) {
                        StatusTone.NORMAL -> LogOkGreen
                        StatusTone.CAUTION -> LogWarnAmber
                        StatusTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(8.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "Fuel", 1 to "Service", 2 to "Expenses").forEach { (idx, label) ->
                    val sel = activeTab == idx
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier =
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { activeTab = idx }
                                .padding(vertical = 8.dp, horizontal = 10.dp),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            when (activeTab) {
                0 -> {
                    Text(
                        "Save fuel on this phone. Records sync when Cabin connects.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = fillKm,
                        onValueChange = { fillKm = it.filter(Char::isDigit) },
                        label = { Text("Dashboard odometer (km)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = fillCostThb,
                            onValueChange = { fillCostThb = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Paid (THB)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = fillPricePerL,
                            onValueChange = { fillPricePerL = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("THB / Litre") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = fillLitres,
                        onValueChange = { fillLitres = it.filter { c -> c.isDigit() || c == '.' } },
                        label = {
                            Text(
                                if (computedLitres != null && fillLitres.isBlank()) {
                                    "Litres (auto: ${String.format(Locale.US, "%.2f", computedLitres)} L)"
                                } else {
                                    "Or enter exact Litres from pump"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = fillFullTank, onCheckedChange = { fillFullTank = it })
                        Text("Full tank", fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Checkbox(checked = addToTripExpenses, onCheckedChange = { addToTripExpenses = it })
                        Text("Log trip cost", fontSize = 13.sp)
                    }
                    val kmVal = fillKm.toIntOrNull()
                    Button(
                        onClick = {
                            val km = kmVal ?: return@Button
                            val litres = computedLitres ?: return@Button
                            val today = LocalDate.now()
                            val costInt = fillCostThb.toDoubleOrNull()?.roundToInt()?.takeIf { it > 0 }
                            onAddFillUp(
                                PhoneFillUpEntry(
                                    id = System.currentTimeMillis(),
                                    date = today.toString(),
                                    epochDay = today.toEpochDay(),
                                    odometerKm = km,
                                    litres = litres,
                                    costThb = costInt,
                                    fullTank = fillFullTank,
                                ),
                                addToTripExpenses && costInt != null,
                            )
                            fillCostThb = ""
                            fillLitres = ""
                        },
                        enabled = kmVal != null && kmVal > 0 && computedLitres != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val lText = computedLitres?.let { " (${String.format(Locale.US, "%.1f", it)} L)" }.orEmpty()
                        Text("Save Fill-Up$lText")
                    }
                }

                1 -> {
                    Text("Quick-pick a scheduled service or enter any workshop job:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        knownItems.take(6).forEach { item ->
                            val selected = serviceItem.equals(item, ignoreCase = true)
                            Text(
                                text = item,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { serviceItem = item }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = serviceItem,
                        onValueChange = { serviceItem = it },
                        label = { Text("Service item") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = serviceKm,
                            onValueChange = { serviceKm = it.filter(Char::isDigit) },
                            label = { Text("Odometer (km)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = serviceCostThb,
                            onValueChange = { serviceCostThb = it.filter(Char::isDigit) },
                            label = { Text("Cost (THB)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = serviceWorkshop,
                        onValueChange = { serviceWorkshop = it },
                        label = { Text("Workshop / notes (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    val sKm = serviceKm.toIntOrNull()
                    Button(
                        onClick = {
                            val km = sKm ?: return@Button
                            val today = LocalDate.now()
                            val cost = serviceCostThb.toIntOrNull()?.takeIf { it > 0 }
                            onAddService(
                                PhoneServiceEntry(
                                    id = System.currentTimeMillis(),
                                    date = today.toString(),
                                    epochDay = today.toEpochDay(),
                                    itemName = serviceItem.trim(),
                                    odometerKm = km,
                                    costThb = cost,
                                    workshop = serviceWorkshop.trim().ifEmpty { null },
                                    notes = serviceNotes.trim().ifEmpty { null },
                                ),
                                cost != null,
                            )
                            serviceCostThb = ""
                            serviceWorkshop = ""
                            serviceNotes = ""
                        },
                        enabled = serviceItem.isNotBlank() && sKm != null && sKm > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Save Service Record")
                    }
                }

                2 -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Total Trip Spend", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("฿%,d".format(Locale.US, logbook.totalExpensesThb), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = LogOkGreen)
                    }
                    OutlinedTextField(
                        value = logbook.tripDistanceKm?.toString().orEmpty(),
                        onValueChange = { raw ->
                            if (raw.isEmpty() || raw.toIntOrNull() in 1..999999) onTripDistanceChange(raw.toIntOrNull())
                        },
                        label = { Text("Trip meter distance (km)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    logbook.costPerKm?.let { cost ->
                        Text("฿%.2f/km · all expenses since last clear".format(Locale.US, cost), fontWeight = FontWeight.Bold)
                    }
                    val breakdown = logbook.expensesByCategory()
                    if (breakdown.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            breakdown.forEach { (cat, sum) ->
                                Text("${cat.label}: ฿%,d".format(Locale.US, sum), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExpenseCategory.entries.forEach { cat ->
                            val sel = expenseCategory == cat
                            Text(
                                text = cat.label,
                                fontSize = 12.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { expenseCategory = cat }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = expenseTitle,
                            onValueChange = { expenseTitle = it },
                            label = { Text("Description (e.g. National Park fee)") },
                            singleLine = true,
                            modifier = Modifier.weight(1.3f),
                        )
                        OutlinedTextField(
                            value = expenseAmount,
                            onValueChange = { expenseAmount = it.filter(Char::isDigit) },
                            label = { Text("THB") },
                            singleLine = true,
                            modifier = Modifier.weight(0.7f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    val amt = expenseAmount.toIntOrNull()
                    Button(
                        onClick = {
                            val thb = amt ?: return@Button
                            onAddExpense(
                                TripExpenseEntry(
                                    id = System.currentTimeMillis(),
                                    date = LocalDate.now().toString(),
                                    category = expenseCategory,
                                    title = expenseTitle.trim().ifEmpty { expenseCategory.label },
                                    amountThb = thb,
                                ),
                            )
                            expenseTitle = ""
                            expenseAmount = ""
                        },
                        enabled = amt != null && amt > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Add Trip Expense")
                    }

                    if (logbook.expenses.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        logbook.expenses.asReversed().take(8).forEach { exp ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(exp.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("${exp.date} · ${exp.category.label}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("฿%,d".format(Locale.US, exp.amountThb), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                TextButton(onClick = { onRemoveExpense(exp.id) }) { Text("×") }
                            }
                        }
                        TextButton(onClick = onClearExpenses, modifier = Modifier.align(Alignment.End)) {
                            Text("Reset Trip Expenses", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            if (logbook.pendingSyncCount > 0) {
                logbook.pendingFillUps.forEach { Text("Queued · ${it.date} · ${it.odometerKm} km · ${it.litres} L", fontSize = 12.sp) }
                logbook.pendingServices.forEach { Text("Queued · ${it.date} · ${it.odometerKm} km · ${it.itemName}", fontSize = 12.sp) }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onPushPendingToVan,
                    enabled = connected && !pushingEntries,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        when {
                            pushingEntries -> "Syncing records…"
                            connected -> "Sync " + countLabel(logbook.pendingSyncCount, "record")
                            else -> "Connect to Cabin to sync"
                        },
                    )
                }
            }
        }
    }
}

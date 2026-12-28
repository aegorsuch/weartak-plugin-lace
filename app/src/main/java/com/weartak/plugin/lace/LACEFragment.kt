package com.weartak.plugin.lace

import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.input.RemoteInputIntentHelper
import com.weartak.plugin.lace.host.LacePluginRuntime
import com.weartak.plugin.lace.host.LaceHostGateway
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

private const val INPUT_KEY = "lace_input"

private val Muted = Color(0xFFAAAAAA)
private val Panel = Color(0xFF202124)

private fun LaceStatus.color(): Color = when (this) {
    LaceStatus.GREEN -> Color(0xFF2E7D32)
    LaceStatus.YELLOW -> Color(0xFFF9A825)
    LaceStatus.RED -> Color(0xFFC62828)
    LaceStatus.BLACK -> Color(0xFF000000)
}

private val LIQUID_LABELS = mapOf(
    LaceStatus.GREEN to ">75%", LaceStatus.YELLOW to "25-75%", LaceStatus.RED to "<25%", LaceStatus.BLACK to "Out",
)
private val AMMO_LABELS = LIQUID_LABELS
private val CASUALTY_LABELS = mapOf(
    LaceStatus.GREEN to "0 WIA / KIA", LaceStatus.YELLOW to "Minor WIA", LaceStatus.RED to "Urgent WIA", LaceStatus.BLACK to "KIA",
)
private val EQUIPMENT_LABELS = mapOf(
    LaceStatus.GREEN to "100% Ready", LaceStatus.YELLOW to "Degraded", LaceStatus.RED to "Critical Gear Down", LaceStatus.BLACK to "Mission Failure",
)

/** Edits remain local until Save; WearTAK owns the persistent self-marker contribution. */
@Composable
fun LACEFragment() {
    val scope = rememberCoroutineScope()
    val editor = remember { LaceEditor(LaceHostGateway) }
    val state by editor.state.collectAsState()
    val report = state.draft
    val connection by LacePluginRuntime.laceConnections.collectAsState()
    var confirmReset by remember { mutableStateOf(false) }

    LaunchedEffect(connection) {
        editor.state.first { !it.busy }
        editor.load()
    }

    var inputCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val input = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(INPUT_KEY)?.toString()
        if (text != null) inputCallback?.invoke(text)
        inputCallback = null
    }
    val edit: (String, (String) -> Unit) -> Unit = { prompt, cb ->
        inputCallback = cb
        try {
            val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
            RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(RemoteInput.Builder(INPUT_KEY).setLabel(prompt).build()))
            input.launch(intent)
        } catch (_: ActivityNotFoundException) {
            inputCallback = null
            editor.showError("Text input unavailable. Enable a watch keyboard and try again.")
        }
    }

    fun update(r: LaceReport) {
        editor.edit(r)
        confirmReset = false
    }

    val listState = rememberScalingLazyListState(initialCenterItemIndex = 0)
    Scaffold(positionIndicator = { PositionIndicator(scalingLazyListState = listState) }) {
        ScalingLazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().background(Color.Black),
            autoCentering = null,
            contentPadding = PaddingValues(start = 10.dp, top = 4.dp, end = 10.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { WearTakHomeButton() }
            item {
                Text("LACE REPORT", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            item {
                val status = when {
                    !state.ready -> "Reload saved LACE before saving."
                    state.saved?.report == null -> "Not set. Save to include in self-marker remarks."
                    state.saved?.active != true -> if (state.dirty) "Remarks off. Unsaved edits remain local."
                        else "Remarks off. Saved report retained."
                    state.dirty -> "Unsaved edits. Only the saved report is enabled."
                    state.saved?.contributing == true -> "Saved in self-marker remarks."
                    else -> "Saved. Remarks paused by WearTAK."
                }
                Text(status, fontSize = 12.sp, color = Muted, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
            }
            item { SectionHeader("L", "Liquid", report.liquid, LIQUID_LABELS) }
            item { StatusSelector(report.liquid) { update(report.copy(liquid = it)) } }
            item {
                FieldChip("Needs", report.liquidNeeds.ifBlank { "e.g. Water 2L" }, placeholder = report.liquidNeeds.isBlank()) {
                    edit("Liquid needs") { update(report.copy(liquidNeeds = it)) }
                }
            }

            item { SectionHeader("A", "Ammunition", report.ammo, AMMO_LABELS) }
            item { StatusSelector(report.ammo) { update(report.copy(ammo = it)) } }
            item {
                FieldChip("Type / count", report.ammoDetails.ifBlank { "e.g. 5.56 - 4 mags" }, placeholder = report.ammoDetails.isBlank()) {
                    edit("Ammo type / count") { update(report.copy(ammoDetails = it)) }
                }
            }

            item { SectionHeader("C", "Casualty", report.casualty, CASUALTY_LABELS) }
            item { StatusSelector(report.casualty) { update(report.copy(casualty = it)) } }
            item { Stepper("Urgent WIA", report.urgentWia) { update(report.copy(urgentWia = it)) } }
            item { Stepper("Priority WIA", report.priorityWia) { update(report.copy(priorityWia = it)) } }
            item { Stepper("Routine WIA", report.routineWia) { update(report.copy(routineWia = it)) } }
            item { Stepper("KIA", report.kia) { update(report.copy(kia = it)) } }

            item { SectionHeader("E", "Equipment", report.equipment, EQUIPMENT_LABELS) }
            item { StatusSelector(report.equipment) { update(report.copy(equipment = it)) } }
            item {
                FieldChip("Remarks", report.equipmentNotes.ifBlank { "Add notes" }, placeholder = report.equipmentNotes.isBlank()) {
                    edit("Equipment remarks") { update(report.copy(equipmentNotes = it)) }
                }
            }

            item {
                Chip(
                    onClick = {
                        confirmReset = false
                        scope.launch { editor.save() }
                    },
                    enabled = state.ready && !state.busy,
                    label = {
                        Text(if (state.busy) "WORKING..." else "SAVE",
                            fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                    },
                    colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF1565C0), contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(56.dp).padding(top = 6.dp),
                )
            }
            if (state.message.isNotBlank()) {
                item {
                    Text(state.message, fontSize = 12.sp, textAlign = TextAlign.Center,
                        color = if (!state.error) Color(0xFF81C784) else Color(0xFFEF9A9A), modifier = Modifier.fillMaxWidth())
                }
            }
            item {
                Chip(
                    onClick = {
                        confirmReset = false
                        scope.launch { editor.setActive(state.saved?.active != true) }
                    },
                    enabled = state.ready && !state.busy && state.saved?.report != null,
                    label = { Text(if (state.saved?.active == true) "TURN REMARKS OFF" else "USE SAVED REPORT") },
                    secondaryLabel = { Text("Keeps edits unsaved", fontSize = 11.sp) },
                    colors = ChipDefaults.chipColors(backgroundColor = Panel),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                CompactChip(
                    onClick = { scope.launch { editor.load() } },
                    enabled = !state.busy,
                    label = { Text("RELOAD SAVED STATE") },
                    colors = ChipDefaults.chipColors(backgroundColor = Panel),
                )
            }
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CompactChip(
                        onClick = {
                            if (confirmReset) {
                                confirmReset = false
                                scope.launch { editor.reset() }
                            } else {
                                confirmReset = true
                            }
                        },
                        enabled = state.ready && !state.busy,
                        label = { Text(if (confirmReset) "Tap again to reset" else "RESET") },
                        colors = ChipDefaults.chipColors(
                            backgroundColor = if (confirmReset) Color(0xFF8E2A2A) else Color(0xFF33363B),
                            contentColor = Color.White,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(letter: String, name: String, status: LaceStatus, labels: Map<LaceStatus, String>) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$letter · ${name.uppercase()}", fontSize = 12.sp, color = Muted, fontWeight = FontWeight.Bold)
        Text("  ${labels.getValue(status)}", fontSize = 12.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatusSelector(selected: LaceStatus, onSelect: (LaceStatus) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LaceStatus.entries.chunked(2).forEach { statuses ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                statuses.forEach { s ->
                    val isSel = s == selected
                    val shape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .background(s.color())
                            .border(if (isSel) 3.dp else 1.dp, if (isSel) Color.White else Color(0xFF5F6368), shape)
                            .clickable { onSelect(s) }
                            .semantics { contentDescription = s.label; this.selected = isSel }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(s.label, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            color = if (s == LaceStatus.YELLOW) Color.Black else Color.White,
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(Panel).padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepButton("−", enabled = value > 0) { onChange((value - 1).coerceAtLeast(0)) }
        Text(label, fontSize = 13.sp, color = Color.White, modifier = Modifier.weight(1f).padding(start = 6.dp))
        Text("$value", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White,
            textAlign = TextAlign.Center, modifier = Modifier.width(28.dp))
        StepButton("+", enabled = value < 99) { onChange((value + 1).coerceAtMost(99)) }
    }
}

@Composable
private fun StepButton(text: String, enabled: Boolean, onClick: () -> Unit) = Button(
    onClick = onClick,
    enabled = enabled,
    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF3C4043)),
    modifier = Modifier.size(32.dp),
) { Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold) }

@Composable
private fun FieldChip(label: String, value: String, placeholder: Boolean = false, onClick: () -> Unit) = Chip(
    onClick = onClick,
    label = { Text(label, fontSize = 11.sp, color = Muted) },
    secondaryLabel = {
        Text(value, fontSize = 14.sp, color = if (placeholder) Color(0xFF777777) else Color.White,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    },
    colors = ChipDefaults.chipColors(backgroundColor = Panel),
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun WearTakHomeButton() {
    val ctx = LocalContext.current
    val hostPackageName by HostTarget.hostPackageNames.collectAsState(initial = HostTarget.hostPackageName)
    val host = remember(ctx, hostPackageName) {
        HostTarget.launchCandidates(hostPackageName)
            .firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null }
    } ?: return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Button(
            onClick = {
                ctx.packageManager.getLaunchIntentForPackage(host)?.let {
                    ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                }
            },
            colors = ButtonDefaults.buttonColors(backgroundColor = Color.Transparent),
            modifier = Modifier.size(48.dp),
        ) {
            Icon(painterResource(R.drawable.lace_back), contentDescription = "Back to WearTAK", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

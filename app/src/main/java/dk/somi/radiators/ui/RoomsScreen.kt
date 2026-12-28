package dk.somi.radiators.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.somi.radiators.R
import dk.somi.radiators.data.ActivePreset
import dk.somi.radiators.data.AppState
import dk.somi.radiators.data.ChangeLasts
import dk.somi.radiators.data.PresetKind
import dk.somi.radiators.data.Target
import dk.somi.radiators.data.Zone
import dk.somi.radiators.data.ZoneState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

fun presetIcon(kind: PresetKind) = when (kind) {
    PresetKind.NORMAL -> R.drawable.ic_week
    PresetKind.HOME -> R.drawable.ic_home
    PresetKind.AWAY -> R.drawable.ic_away
    PresetKind.TEMPERATURES -> R.drawable.ic_star
}

@Composable
fun RoomsScreen(vm: MainViewModel, state: AppState, busy: Boolean, onEditPresets: () -> Unit) {
    val pending by vm.pending.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp, 0.dp, 10.dp, 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { Presets(vm, state, busy) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChangeLastsRow(vm, state)
                Box(Modifier.weight(1f))
                Text(
                    "Edit presets",
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onEditPresets).padding(4.dp, 6.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        items(state.radiators, key = { it.id }) { zone ->
            RoomCard(vm, state, zone, state.rooms[zone.id] ?: ZoneState(), pending[zone.id])
        }
        item {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ vm.act { backToSchedule(radiatorIds()) } }, Modifier.weight(1f), !busy) { Text("All to schedule") }
                OutlinedButton({ vm.act { allOff() } }, Modifier.weight(1f), !busy) { Text("All off") }
            }
        }
    }
}

private fun dk.somi.radiators.data.Repository.radiatorIds() = state.value.radiators.map { it.id }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Presets(vm: MainViewModel, state: AppState, busy: Boolean) {
    var confirmHome by remember { mutableStateOf(false) }
    Column {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) { FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.presets.forEach { preset ->
                FilterChip(
                    selected = state.active.id == preset.id && state.unfinished == null,
                    enabled = !busy,
                    onClick = {
                        if (preset.kind == PresetKind.HOME && !state.homeDayReady) confirmHome = true
                        else vm.act { apply(preset.id) }
                    },
                    label = { Text(preset.name) },
                    leadingIcon = { AppIcon(presetIcon(preset.kind), null, Modifier.size(18.dp)) },
                )
            }
        } }
        val unfinished = state.unfinished
        if (unfinished != null && !busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${state.preset(unfinished.id).name} was only partly applied.",
                    Modifier.weight(1f), color = MaterialTheme.colorScheme.error,
                )
                TextButton({ vm.act { apply(unfinished.id, unfinished.until) } }) { Text("Finish") }
            }
        } else if (state.active.id != "normal" && unfinished == null) {
            PresetEnd(state.preset(state.active.id).name, state.active) { until -> vm.act { setPresetEnd(until) } }
        }
    }
    if (confirmHome) HomeDayDialog({ confirmHome = false }) { vm.act { apply("home") } }
}

/** Shown before the app writes to a schedule for the first time. */
@Composable
fun HomeDayDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Set up the Home schedule?") },
    text = {
        Text(
            "Every room gets a second schedule for days at home, starting as a copy of its Saturday. " +
                "You can change it under Schedules.\n\n" +
                "It goes into a schedule slot that tado has for each room and that isn't in use now. Anything stored " +
                "there is replaced; the app keeps a copy, which you can put back under Setup.\n\n" +
                "Do this while your rooms follow their normal schedule."
        )
    },
    confirmButton = { Button({ onDismiss(); onConfirm() }) { Text("Set up") } },
    dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetEnd(name: String, active: ActivePreset, onPick: (Long?) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var calendar by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    Box {
            InlineChoice("${name} lasts ", active.until?.let { "until ${endText(it)}" } ?: "until I change it") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                fun choose(until: Long?) { menu = false; onPick(until) }
                DropdownMenuItem({ Text("I change it") }, { choose(null) })
                DropdownMenuItem({ Text("The end of today") }, { choose(endOf(today)) })
                DropdownMenuItem({ Text("The end of tomorrow") }, { choose(endOf(today.plusDays(1))) })
                DropdownMenuItem({ Text("Another day") }, { menu = false; calendar = true })
            }
    }
    if (calendar) {
        val todayUtc = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = todayUtc,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayUtc
            },
        )
        DatePickerDialog(
            onDismissRequest = { calendar = false },
            confirmButton = {
                TextButton({
                    calendar = false
                    picker.selectedDateMillis?.let {
                        onPick(endOf(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()))
                    }
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ calendar = false }) { Text("Cancel") } },
        ) { DatePicker(picker, title = { Text("Last day", Modifier.padding(24.dp, 16.dp, 0.dp, 0.dp)) }) }
    }
}

@Composable
private fun ChangeLastsRow(vm: MainViewModel, state: AppState) {
    var menu by remember { mutableStateOf(false) }
    Box {
        InlineChoice("Slider changes last ", state.changeLasts.label) { menu = true }
        DropdownMenu(menu, { menu = false }) {
            ChangeLasts.entries.forEach { option ->
                DropdownMenuItem({ Text(option.label) }, { menu = false; vm.act { setChangeLasts(option) } })
            }
        }
    }
}

/** One line of text whose second half can be tapped to choose something else. */
@Composable
private fun InlineChoice(lead: String, value: String, onClick: () -> Unit) = Row(
    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(4.dp, 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(lead, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    AppIcon(R.drawable.ic_expand, "Change", Modifier.padding(start = 2.dp).size(16.dp), MaterialTheme.colorScheme.primary)
}

/** Two tight lines, so ten rooms fit on one screen. */
@Composable
private fun RoomCard(vm: MainViewModel, state: AppState, zone: Zone, room: ZoneState, pending: Target?) {
    val target = pending ?: Target(room.setting?.celsius)
    val windowOpen = room.openWindow != null || zone.id in state.windowOffUntil
    val offline = room.link?.state == "OFFLINE"
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(12.dp, 4.dp, 4.dp, 0.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(zone.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    roomStatus(state, zone, room), Modifier.weight(1f).padding(horizontal = 8.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = if (offline || windowOpen) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if ((room.activityDataPoints?.heatingPower?.percentage ?: 0.0) > 0)
                    AppIcon(R.drawable.ic_flame, "Heating", Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
                room.sensorDataPoints?.insideTemperature?.let {
                    Text(
                        degrees(it.celsius), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    degrees(target.celsius), Modifier.widthIn(min = 60.dp).padding(end = 10.dp), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TemperatureSlider(
                    "${zone.name} target temperature", target, { vm.drag(zone.id, it) },
                    Modifier.weight(1f).height(36.dp), onDone = { vm.release(zone.id) },
                )
                AppIconButton(
                    R.drawable.ic_window,
                    if (windowOpen) "${zone.name}: window closed, resume heating" else "${zone.name}: window open, pause heating",
                    Modifier.padding(start = 4.dp).height(36.dp),
                    tint = if (windowOpen) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                ) { vm.act { toggleWindow(zone.id) } }
                AppIconButton(
                    R.drawable.ic_undo, "${zone.name}: back to schedule", Modifier.height(36.dp), enabled = room.overlay != null,
                    tint = MaterialTheme.colorScheme.primary,
                ) { vm.act { backToSchedule(listOf(zone.id)) } }
            }
        }
    }
}

private fun roomStatus(state: AppState, zone: Zone, room: ZoneState): String {
    if (room.link?.state == "OFFLINE") return "Valve offline"
    room.openWindow?.let { window ->
        val until = parseTime(window.expiry) ?: window.remainingTimeInSeconds?.let { state.roomsAt + it * 1000L }
        return "Window open" + (until?.let { ", off until ${timeText(it)}" } ?: "")
    }
    state.windowOffUntil[zone.id]?.let { return "Window open, off until ${timeText(it)}" }
    room.overlay?.let { overlay ->
        if (overlay.termination?.typeSkillBasedApp == "MANUAL") {
            return if (state.preset(state.active.id).kind == PresetKind.TEMPERATURES) "Set by preset or slider" else "Set until undone"
        }
        val end = parseTime(overlay.termination?.expiry ?: overlay.termination?.projectedExpiry)
        return "Set until " + (end?.let(::whenText) ?: "the next change")
    }
    if (state.away) return "Away"
    val next = room.nextScheduleChange ?: return "Following its schedule"
    val at = parseTime(next.start) ?: return "Following its schedule"
    return "${degrees(next.setting?.celsius)} from ${whenText(at)}"
}

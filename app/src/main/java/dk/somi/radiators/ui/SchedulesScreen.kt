package dk.somi.radiators.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dk.somi.radiators.R
import dk.somi.radiators.data.AppState
import dk.somi.radiators.data.DAY_MINUTES
import dk.somi.radiators.data.Day
import dk.somi.radiators.data.Step
import dk.somi.radiators.data.Target
import dk.somi.radiators.data.Timetable
import dk.somi.radiators.data.Zone
import dk.somi.radiators.data.clock
import dk.somi.radiators.data.dayTypeLabel
import dk.somi.radiators.data.normalised
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulesScreen(vm: MainViewModel, state: AppState, busy: Boolean) {
    var homeDay by rememberSaveable { mutableStateOf(false) }
    var weekday by rememberSaveable { mutableIntStateOf(LocalDate.now().dayOfWeek.value) }
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmHome by remember { mutableStateOf(false) }
    val day = DayOfWeek.of(weekday)

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Normal" to false, "Home" to true).forEachIndexed { i, (label, value) ->
                    SegmentedButton(homeDay == value, { homeDay = value; open = null }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
        }
        if (!state.schedulesLoaded) {
            item {
                Notice("The app hasn't read your schedules yet. That takes ${state.radiators.size * 2} requests, once.", "Read schedules", busy) {
                    vm.act { loadSchedules() }
                }
            }
            return@LazyColumn
        }
        if (homeDay && !state.homeDayReady) {
            item {
                Notice("Home is the schedule for holidays and other days at home.", "Set up", busy) { confirmHome = true }
            }
            return@LazyColumn
        }
        if (!homeDay) item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                DayOfWeek.entries.forEachIndexed { i, d ->
                    SegmentedButton(
                        d == day, { weekday = d.value }, SegmentedButtonDefaults.itemShape(i, 7), icon = {},
                    ) { Text(d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).take(2), style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
        items(state.radiators, key = { it.id }) { zone ->
            val pattern = state.slots.getValue(zone.id).normal
            val dayType = pattern.dayTypeFor(day)
            val saved = if (homeDay) state.homeDays.getValue(zone.id) else state.normalWeeks.getValue(zone.id)[dayType].orEmpty().normalised()
            RoomSchedule(
                vm, state, zone, saved, if (homeDay) null else dayType, pattern,
                showNow = homeDay || day == LocalDate.now().dayOfWeek, busy = busy,
                expanded = open == zone.id, onToggle = { open = if (open == zone.id) null else zone.id },
            )
        }
    }
    if (confirmHome) HomeDayDialog({ confirmHome = false }) { vm.act { setUpHomeDays() } }
}

@Composable
private fun Notice(text: String, button: String, busy: Boolean, onClick: () -> Unit) =
    Column(Modifier.padding(8.dp, 24.dp), Arrangement.spacedBy(12.dp)) {
        Text(text)
        Button(onClick, enabled = !busy) { Text(button) }
    }

/** [dayType] is null for the home day. */
@Composable
private fun RoomSchedule(
    vm: MainViewModel, state: AppState, zone: Zone, saved: Day, dayType: String?, pattern: Timetable,
    showNow: Boolean, busy: Boolean, expanded: Boolean, onToggle: () -> Unit,
) {
    val draft = "${zone.id} ${dayType ?: "home"}"
    val steps = vm.drafts[draft] ?: saved
    fun edit(day: Day) { if (day == saved) vm.drafts.remove(draft) else vm.drafts[draft] = day }
    var editTime by remember { mutableStateOf<Int?>(null) }
    var copying by remember { mutableStateOf(false) }
    val changed = steps != saved

    fun save(alsoRooms: Collection<Int> = emptyList(), alsoDays: Collection<String> = emptyList()) {
        val day = steps
        vm.act("Saved") {
            if (dayType == null) saveHomeDay(listOf(zone.id) + alsoRooms, day)
            else saveNormalDay(zone.id, dayType, day, alsoRooms, alsoDays)
            vm.drafts.remove(draft)
        }
    }

    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(14.dp, 8.dp)) {
            Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(zone.name, style = MaterialTheme.typography.titleMedium)
                    if (dayType != null) Text(
                        "Applies ${dayTypeLabel(dayType)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (changed) Text("Not saved", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                AppIcon(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand, if (expanded) "Close" else "Edit", Modifier.padding(start = 8.dp))
            }
            DayBar(steps, showNow, Modifier.padding(top = 6.dp), if (expanded) { i, minute ->
                edit(steps.mapIndexed { n, s -> if (n == i) s.copy(minute = minute) else s })
            } else null)

            if (expanded) {
                steps.forEachIndexed { i, step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ editTime = i }, enabled = i > 0, contentPadding = PaddingValues(4.dp)) {
                            Text(clock(step.minute), style = MaterialTheme.typography.titleSmall)
                        }
                        TemperatureSlider(
                            "Temperature from ${clock(step.minute)}", Target(step.celsius),
                            { t -> edit(steps.mapIndexed { n, s -> if (n == i) s.copy(celsius = t.celsius) else s }) },
                            Modifier.weight(1f).padding(horizontal = 4.dp),
                        )
                        Text(
                            degrees(step.celsius), Modifier.widthIn(min = 52.dp), textAlign = TextAlign.End,
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        )
                        AppIconButton(R.drawable.ic_delete, "Remove ${clock(step.minute)}", enabled = i > 0) {
                            edit(steps.filterIndexed { n, _ -> n != i })
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    TextButton({ edit(steps.withExtraStep()) }) { Text("Add time") }
                    TextButton({ copying = true }, enabled = !busy) { Text("Copy to…") }
                    Box(Modifier.weight(1f))
                    if (changed) TextButton({ edit(saved) }) { Text("Undo") }
                    Button({ save() }, enabled = changed && !busy) { Text("Save") }
                }
                if (dayType != null) PatternPicker(pattern, busy || changed) { vm.act("Saved") { changePattern(zone.id, it) } }
            }
        }
    }

    editTime?.let { i ->
        TimeDialog(steps[i].minute, { editTime = null }) { minute ->
            edit(steps.mapIndexed { n, s -> if (n == i) s.copy(minute = minute) else s }.normalised())
        }
    }
    if (copying) CopyDialog(
        rooms = state.radiators.filter { it.id != zone.id },
        days = if (dayType == null) emptyList() else pattern.days.filter { it != dayType },
        onDismiss = { copying = false },
    ) { rooms, days -> save(rooms, days) }
}

/** Splits the longest stretch of the day in two. */
private fun Day.withExtraStep(): Day {
    val i = indices.maxBy { (getOrNull(it + 1)?.minute ?: DAY_MINUTES) - this[it].minute }
    val end = getOrNull(i + 1)?.minute ?: DAY_MINUTES
    val middle = ((this[i].minute + end) / 2 / 30) * 30
    if (middle <= this[i].minute) return this
    return (this + this[i].copy(minute = middle)).normalised()
}

/** The day as a coloured strip. With [onMove], the borders between stretches can be dragged in quarter hours. */
@Composable
private fun DayBar(steps: Day, showNow: Boolean, modifier: Modifier = Modifier, onMove: ((Int, Int) -> Unit)? = null) {
    val latest by rememberUpdatedState(steps)
    val move by rememberUpdatedState(onMove)
    val lineColor = MaterialTheme.colorScheme.onSurface
    val gap = MaterialTheme.colorScheme.surfaceContainerLow
    val now = LocalTime.now().let { it.hour * 60 + it.minute }
    val drag = if (onMove == null) Modifier else Modifier.pointerInput(Unit) {
        var held = -1
        fun minuteAt(x: Float) = x / size.width * DAY_MINUTES
        detectHorizontalDragGestures(
            onDragStart = { start ->
                val reach = 28.dp.toPx() / size.width * DAY_MINUTES
                held = latest.indices.drop(1).minByOrNull { abs(latest[it].minute - minuteAt(start.x)) }
                    ?.takeIf { abs(latest[it].minute - minuteAt(start.x)) <= reach } ?: -1
            },
        ) { change, _ ->
            if (held < 1) return@detectHorizontalDragGestures
            val low = latest[held - 1].minute + 15
            val high = (latest.getOrNull(held + 1)?.minute ?: DAY_MINUTES) - 15
            val minute = (minuteAt(change.position.x) / 15).roundToInt() * 15
            if (low <= high) move?.invoke(held, minute.coerceIn(low, high))
        }
    }
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(if (onMove == null) 22.dp else 40.dp).clip(RoundedCornerShape(6.dp)).then(drag)) {
            fun x(minute: Int) = size.width * minute / DAY_MINUTES
            steps.forEachIndexed { i, step ->
                val left = x(step.minute)
                val right = x(steps.getOrNull(i + 1)?.minute ?: DAY_MINUTES)
                drawRect(heatColor(step.celsius), Offset(left, 0f), Size(right - left, size.height))
                if (i > 0) drawLine(gap, Offset(left, 0f), Offset(left, size.height), 2.dp.toPx())
                if (i > 0 && onMove != null) {
                    drawLine(gap, Offset(left, size.height * 0.25f), Offset(left, size.height * 0.75f), 6.dp.toPx())
                }
            }
            if (showNow) drawLine(lineColor, Offset(x(now), 0f), Offset(x(now), size.height), 1.5.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            listOf("00", "06", "12", "18", "24").forEach {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PatternPicker(pattern: Timetable, disabled: Boolean, onPick: (Timetable) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("This room's week", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            TextButton({ menu = true }, enabled = !disabled) {
                Text(pattern.label)
                AppIcon(R.drawable.ic_expand, null)
            }
            DropdownMenu(menu, { menu = false }) {
                Timetable.entries.forEach { option ->
                    DropdownMenuItem({ Text(option.label) }, { menu = false; if (option != pattern) onPick(option) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(minute: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val picker = rememberTimePickerState(minute / 60, minute % 60, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            // tado works in steps of 5 minutes, and midnight is always the first step.
            TextButton({ onDismiss(); onPick(((picker.hour * 60 + picker.minute) / 5 * 5).coerceAtLeast(5)) }) { Text("OK") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
        text = { TimePicker(picker) },
    )
}

@Composable
private fun CopyDialog(
    rooms: List<Zone>, days: List<String>, onDismiss: () -> Unit, onCopy: (List<Int>, List<String>) -> Unit,
) {
    var pickedRooms by remember { mutableStateOf(emptyList<Int>()) }
    var pickedDays by remember { mutableStateOf(emptyList<String>()) }
    @Composable
    fun Line(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onChange)
        Text(label)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save and copy to") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                days.forEach { day ->
                    Line("This room, ${dayTypeLabel(day)}", day in pickedDays) { pickedDays = if (it) pickedDays + day else pickedDays - day }
                }
                if (rooms.size > 1) Line("All other rooms", pickedRooms.size == rooms.size) { on ->
                    pickedRooms = if (on) rooms.map { it.id } else emptyList()
                }
                rooms.forEach { room ->
                    Line(room.name, room.id in pickedRooms) { pickedRooms = if (it) pickedRooms + room.id else pickedRooms - room.id }
                }
            }
        },
        confirmButton = {
            Button({ onDismiss(); onCopy(pickedRooms, pickedDays) }, enabled = pickedRooms.isNotEmpty() || pickedDays.isNotEmpty()) { Text("Copy") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

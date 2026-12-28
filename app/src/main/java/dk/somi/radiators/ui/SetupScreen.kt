package dk.somi.radiators.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dk.somi.radiators.R
import dk.somi.radiators.background.WindowNotificationListener
import dk.somi.radiators.data.AppJson
import dk.somi.radiators.data.AppState
import dk.somi.radiators.data.Preset
import dk.somi.radiators.data.PresetKind
import dk.somi.radiators.data.Setting
import dk.somi.radiators.data.Target
import dk.somi.radiators.data.WindowReaction
import dk.somi.radiators.data.Zone
import kotlinx.serialization.json.decodeFromJsonElement
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun SetupScreen(vm: MainViewModel, state: AppState, busy: Boolean) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp, 4.dp, 12.dp, 24.dp),
    Arrangement.spacedBy(8.dp),
) {
    PresetSection(vm, state, busy)
    WindowSection(vm, state, busy)
    TadoSection(vm, state, busy)
    if (state.log.isNotEmpty()) Section("What the app did") {
        state.log.take(20).forEach {
            Text("${whenText(it.at)}  ${it.text}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(top = 12.dp, start = 4.dp), style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---- Presets -----------------------------------------------------------------------------------

@Composable
private fun PresetSection(vm: MainViewModel, state: AppState, busy: Boolean) = Section("Presets") {
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    Fold("Away", R.drawable.ic_away, open == "away", {
        open = if (open == "away") null else "away"
        if (open != null && !state.awayLoaded) vm.act { loadAwayTemperatures() }
    }) {
        if (!state.awayLoaded) {
            Hint(if (busy) "Reading the away temperatures" else "The away temperatures couldn't be read. Close and open this to try again.")
        } else state.radiators.forEach { zone ->
            val saved = Target(state.awayConfigs[zone.id]?.get("setting")?.let { AppJson.decodeFromJsonElement<Setting>(it).celsius })
            var target by remember(saved) { mutableStateOf(saved) }
            RoomSlider(zone, target, { target = it }) { if (target != saved) vm.act { setAwayTemperature(zone.id, target) } }
        }
    }
    state.customPresets.forEach { preset ->
        HorizontalDivider()
        Fold(preset.name, R.drawable.ic_star, open == preset.id, { open = if (open == preset.id) null else preset.id }) {
            PresetEditor(vm, state, preset)
        }
    }
    HorizontalDivider()
    TextButton({
        // Starts from what the rooms are set to now.
        val temps = state.radiators.associate { it.id to Target(state.rooms[it.id]?.setting?.celsius) }
        val preset = Preset(UUID.randomUUID().toString(), "New preset", PresetKind.TEMPERATURES, temps)
        vm.act { savePreset(preset) }
        open = preset.id
    }) {
        AppIcon(R.drawable.ic_add, null)
        Text("Add preset", Modifier.padding(start = 8.dp))
    }
    Hint("Normal and Home are schedules. Edit them on the Schedules tab.")
}

private val AppState.awayLoaded get() = radiators.all { it.id in awayConfigs }

@Composable
private fun Fold(title: String, icon: Int, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(icon, null)
        Text(title, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
        AppIcon(if (open) R.drawable.ic_collapse else R.drawable.ic_expand, if (open) "Close" else "Edit")
    }
    if (open) content()
}

@Composable
private fun RoomSlider(zone: Zone, target: Target, onChange: (Target) -> Unit, onDone: () -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(zone.name, Modifier.weight(0.42f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
        TemperatureSlider("${zone.name} temperature", target, onChange, Modifier.weight(0.58f), onDone = onDone)
        Text(degrees(target.celsius), Modifier.widthIn(min = 52.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.titleSmall)
    }

@Composable
private fun PresetEditor(vm: MainViewModel, state: AppState, preset: Preset) {
    var name by remember(preset.id) { mutableStateOf(preset.name) }
    var temps by remember(preset.id) { mutableStateOf(preset.temps) }
    fun save() {
        val edited = preset.copy(name = name.trim().ifEmpty { preset.name }, temps = temps)
        vm.act { savePreset(edited) }
    }
    OutlinedTextField(
        name, { name = it; save() }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
    )
    Hint("Rooms that are switched off here keep following their schedule.")
    state.radiators.forEach { zone ->
        val target = temps[zone.id]
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(target != null, {
                temps = if (it) temps + (zone.id to Target(state.rooms[zone.id]?.setting?.celsius ?: 20.0)) else temps - zone.id
                save()
            }, Modifier.padding(end = 8.dp).semantics { contentDescription = "${zone.name} has a fixed temperature" })
            if (target != null) RoomSlider(zone, target, { temps = temps + (zone.id to it) }, ::save)
            else Text("${zone.name}: schedule", Modifier.height(40.dp).padding(top = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    TextButton({ vm.act { deletePreset(preset.id) } }) { Text("Delete preset", color = MaterialTheme.colorScheme.error) }
}

// ---- Open window -------------------------------------------------------------------------------

@Composable
private fun WindowSection(vm: MainViewModel, state: AppState, busy: Boolean) = Section("Open window") {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(WindowNotificationListener.isAllowed(context)) }
    var unrestricted by remember { mutableStateOf(isUnrestricted(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = WindowNotificationListener.isAllowed(context)
        unrestricted = isUnrestricted(context)
        onPauseOrDispose { }
    }

    Text("When tado notices an open window")
    Choice("Do nothing", null, state.windowReaction == WindowReaction.NONE) {
        vm.act { setWindowReaction(WindowReaction.NONE) }
    }
    Choice(
        "Pause heating when the tado app notifies this phone",
        "Reacts right away. The tado app must stay installed, logged in and allowed to send notifications.",
        state.windowReaction == WindowReaction.ON_TADO_NOTIFICATION,
    ) { vm.act { setWindowReaction(WindowReaction.ON_TADO_NOTIFICATION) } }
    if (state.windowReaction == WindowReaction.ON_TADO_NOTIFICATION) {
        if (!allowed) {
            Text("This app isn't allowed to read notifications yet, so it can't react.", color = MaterialTheme.colorScheme.error)
            Hint(
                "If Android says the setting is restricted: open this app's info page, tap the three dots, choose " +
                    "\"Allow restricted settings\", then try again."
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ context.openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Allow") }
                OutlinedButton({
                    context.openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }) { Text("App info") }
            }
        }
        if (!unrestricted) {
            Hint("Android may delay the reaction while the phone sleeps. Exempt this app from battery optimisation to avoid that.")
            OutlinedButton({ context.openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Battery settings") }
        }
    }
    Choice(
        "Ask tado every 15 minutes",
        "Works without the tado app, but uses about 96 requests a day" +
            (state.quota?.limit?.let { " of your $it" } ?: "") + " and can react 15 minutes late.",
        state.windowReaction == WindowReaction.CHECK_REGULARLY,
    ) { vm.act { setWindowReaction(WindowReaction.CHECK_REGULARLY) } }

    HorizontalDivider()
    Text("Detection and pause per room")
    state.radiators.filter { it.openWindowDetection?.supported == true }.forEach { zone ->
        val setting = zone.openWindowDetection!!
        var minutes by remember(setting) { mutableFloatStateOf(setting.timeoutInSeconds / 60f) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(zone.name, Modifier.weight(0.4f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
            Slider(
                minutes, { minutes = (it / 5).roundToInt() * 5f }, Modifier.weight(0.4f).height(40.dp).semantics {
                    contentDescription = "${zone.name}: pause in minutes"
                },
                enabled = setting.enabled && !busy, valueRange = 5f..60f,
                onValueChangeFinished = {
                    if (minutes.roundToInt() * 60 != setting.timeoutInSeconds)
                        vm.act { setWindowDetection(zone.id, true, minutes.roundToInt()) }
                },
            )
            Text("${minutes.roundToInt()} min", Modifier.widthIn(min = 56.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
            Switch(
                setting.enabled, { on -> vm.act { setWindowDetection(zone.id, on, minutes.roundToInt()) } },
                Modifier.padding(start = 8.dp).semantics { contentDescription = "${zone.name}: detect open window" }, enabled = !busy,
            )
        }
    }
}

private fun isUnrestricted(context: Context) =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

private fun Context.openSettings(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
private fun Choice(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column {
            Text(title)
            if (detail != null) Hint(detail)
        }
    }

// ---- tado --------------------------------------------------------------------------------------

@Composable
private fun TadoSection(vm: MainViewModel, state: AppState, busy: Boolean) = Section("tado") {
    var confirmRestore by remember { mutableStateOf(false) }
    state.quota?.let { quota ->
        Text("${quota.remaining ?: "?"} of ${quota.limit ?: "?"} requests left today")
        quota.resetAt?.let { Hint("Full again ${whenText(it)}") }
    }
    if (state.homes.size > 1) state.homes.forEach { home ->
        Choice(home.name, null, home.id == state.homeId) { if (home.id != state.homeId) vm.act { switchHome(home.id) } }
    }
    OutlinedButton({ vm.act("Rooms read again") { refresh(reloadRooms = true) } }, enabled = !busy) { Text("Read rooms again") }
    if (state.schedulesLoaded) {
        OutlinedButton({ vm.act("Schedules read again") { rereadSchedules() } }, enabled = !busy) { Text("Read schedules again") }
        Hint("Use this after changing a schedule in the tado app.")
        OutlinedButton({ confirmRestore = true }, enabled = !busy) { Text("Put original schedules back") }
    }
    OutlinedButton({ vm.logOut() }) { Text("Log out") }

    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        title = { Text("Put the original schedules back?") },
        text = {
            Text(
                "All rooms get the schedules they had when this app first read them. The Home schedule and every schedule change made " +
                    "since then are lost."
            )
        },
        confirmButton = {
            Button({ confirmRestore = false; vm.act("Original schedules are back") { restoreOriginalSchedules() } }) { Text("Put back") }
        },
        dismissButton = { TextButton({ confirmRestore = false }) { Text("Cancel") } },
    )
}

package dk.somi.radiators.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.somi.radiators.R
import dk.somi.radiators.data.AppState

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RadiatorsTheme { Root(vm) } }
    }
}

@Composable
private fun Root(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LifecycleResumeEffect(Unit) {
        vm.onOpened()
        onPauseOrDispose { }
    }

    BackHandler(loggedIn && tab != 0) { tab = 0 }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (loggedIn) Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(14.dp, 4.dp, 8.dp, 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.homes.find { it.id == state.homeId }?.name ?: "Radiators",
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        statusLine(state), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    )
                }
                AppIconButton(R.drawable.ic_refresh, "Refresh", enabled = busy == 0) { vm.act { refresh() } }
            }
        },
        bottomBar = {
            if (loggedIn) TabBar(tab) { tab = it }
        },
    ) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            when {
                !loggedIn -> LoginScreen(vm)
                state.radiators.isEmpty() -> EmptyHome(busy > 0) { vm.act { refresh(reloadRooms = true) } }
                tab == 0 -> RoomsScreen(vm, state, busy > 0) { tab = 2 }
                tab == 1 -> SchedulesScreen(vm, state, busy > 0)
                else -> SetupScreen(vm, state, busy > 0)
            }
            if (busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        }
    }
}

/** Half the height of the standard bar, to leave room for the rooms. */
@Composable
private fun TabBar(selected: Int, onSelect: (Int) -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup()) {
        listOf("Rooms" to R.drawable.ic_radiator, "Schedules" to R.drawable.ic_week, "Setup" to R.drawable.ic_settings)
            .forEachIndexed { i, (label, icon) ->
                val color = if (i == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Row(
                    Modifier.weight(1f).height(48.dp).selectable(i == selected, role = Role.Tab) { onSelect(i) },
                    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    AppIcon(icon, null, tint = color)
                    Text(label, color = color, style = MaterialTheme.typography.labelLarge)
                }
            }
    }
}

private fun statusLine(state: AppState): String {
    val updated = if (state.roomsAt == 0L) "Loading" else "Updated ${timeText(state.roomsAt)}"
    val remaining = state.quota?.remaining ?: return updated
    return "$updated · $remaining" + (state.quota.limit?.let { " of $it" } ?: "") + " requests left"
}

@Composable
private fun EmptyHome(busy: Boolean, onRetry: () -> Unit) = Centered {
    if (busy) CircularProgressIndicator()
    else {
        Text("No radiators found in this home yet.")
        Button(onRetry) { Text("Try again") }
    }
}

@Composable
private fun LoginScreen(vm: MainViewModel) {
    val login by vm.login.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun open(url: String) = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        // No browser: the code on screen can be entered on another device.
    }
    Centered {
        AppIcon(R.drawable.ic_radiator, null, Modifier.size(64.dp), MaterialTheme.colorScheme.primary)
        val device = login
        if (device == null) {
            Text("Connect to your tado home", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                "You log in on tado's own page. This app never sees your password.",
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button({ vm.startLogin(::open) }) { Text("Log in at tado") }
        } else {
            Text("Finish logging in on tado's page", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text("Check that it shows this code", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(device.userCode, style = MaterialTheme.typography.displaySmall)
            CircularProgressIndicator()
            Button({ open(device.url) }) { Text("Open the page again") }
            TextButton({ vm.cancelLogin() }) { Text("Cancel") }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().padding(32.dp),
    Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) { content() }

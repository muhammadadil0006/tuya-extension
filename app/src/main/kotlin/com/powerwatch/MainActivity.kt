package com.powerwatch

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.powerwatch.service.PollerService
import com.powerwatch.ui.AddDeviceScreen
import com.powerwatch.ui.AppViewModel
import com.powerwatch.ui.DeviceScreen
import com.powerwatch.ui.EventsScreen
import com.powerwatch.ui.HistoryScreen
import com.powerwatch.ui.HomeScreen
import com.powerwatch.ui.MeterScreen
import com.powerwatch.ui.PowerWatchTheme
import com.powerwatch.ui.SettingsScreen
import com.powerwatch.ui.ShareScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // If the user left monitoring on but the process was killed, bring the service back.
        if ((application as PowerWatchApp).settings.pollerEnabled.value) runCatching { PollerService.start(this) }
        setContent {
            PowerWatchTheme {
                Surface(Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    NotificationPermission()
                    AppRoot(vm)
                }
            }
        }
    }
}

@Composable
private fun NotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

private sealed interface Route {
    data object Home : Route
    data object Add : Route
    data object Settings : Route
    data object Events : Route
    data class Device(val id: String) : Route
    data class Meter(val id: String, val no: Int) : Route
    data class History(val id: String) : Route
    data class Share(val id: String) : Route
}

@Composable
private fun AppRoot(vm: AppViewModel) {
    var stack by rememberSaveable(stateSaver = RouteStackSaver) { mutableStateOf(listOf<Route>(Route.Home)) }
    val route = stack.last()
    fun push(r: Route) { stack = stack + r }
    fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
    BackHandler(enabled = stack.size > 1) { pop() }

    when (route) {
        Route.Home -> HomeScreen(vm, onAdd = { push(Route.Add) }, onOpen = { push(Route.Device(it)) }, onSettings = { push(Route.Settings) }, onEvents = { push(Route.Events) })
        Route.Add -> AddDeviceScreen(vm, onDone = { pop() }, onBack = { pop() })
        Route.Settings -> SettingsScreen(vm, onBack = { pop() })
        Route.Events -> EventsScreen(vm, onBack = { pop() })
        is Route.Device -> DeviceScreen(vm, route.id, onMeter = { push(Route.Meter(route.id, it)) }, onHistory = { push(Route.History(route.id)) }, onShare = { push(Route.Share(route.id)) }, onBack = { pop() })
        is Route.Meter -> MeterScreen(vm, route.id, route.no, onBack = { pop() })
        is Route.History -> HistoryScreen(vm, route.id, onBack = { pop() })
        is Route.Share -> ShareScreen(vm, route.id, onBack = { pop() })
    }
}

/** Survives rotation / process death: routes are encoded as "kind:arg" strings. */
private val RouteStackSaver = androidx.compose.runtime.saveable.listSaver<List<Route>, String>(
    save = { list ->
        list.map {
            when (it) {
                Route.Home -> "home"; Route.Add -> "add"; Route.Settings -> "settings"; Route.Events -> "events"
                is Route.Device -> "device:${it.id}"; is Route.Meter -> "meter:${it.no}:${it.id}"; is Route.History -> "history:${it.id}"; is Route.Share -> "share:${it.id}"
            }
        }
    },
    restore = { saved ->
        saved.map {
            when {
                it == "add" -> Route.Add
                it == "settings" -> Route.Settings
                it == "events" -> Route.Events
                it.startsWith("device:") -> Route.Device(it.removePrefix("device:"))
                it.startsWith("meter:") -> it.split(":", limit = 3).let { p -> Route.Meter(p[2], p[1].toInt()) }
                it.startsWith("share:") -> Route.Share(it.removePrefix("share:"))
                it.startsWith("history:") -> Route.History(it.removePrefix("history:"))
                else -> Route.Home
            }
        }
    },
)

package com.powerwatch.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.powerwatch.cloud.CloudConfig
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.powerwatch.data.Settings as AppSettings

@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val interval by vm.settings.intervalSec.collectAsState()
    val alerts by vm.settings.alertsEnabled.collectAsState()
    val sleep by vm.settings.sleepWhenScreenOff.collectAsState()
    val voiceOn by vm.settings.voiceEnabled.collectAsState()
    val voiceOffline by vm.settings.voiceOffline.collectAsState()
    val voiceRepeats by vm.settings.voiceRepeats.collectAsState()
    val voiceGap by vm.settings.voiceGapSec.collectAsState()
    var slider by remember(interval) { mutableFloatStateOf(interval.toFloat()) }
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    var exempt by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Settings", onBack)

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp)) {
                Text("Polling interval", fontWeight = FontWeight.SemiBold)
                Text("${slider.toInt()} seconds", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Slider(
                    value = slider,
                    onValueChange = { slider = it },
                    onValueChangeFinished = { vm.setInterval(((slider / 5).toInt() * 5)) },
                    valueRange = AppSettings.MIN_INTERVAL_SEC.toFloat()..AppSettings.MAX_INTERVAL_SEC.toFloat(),
                )
                Text(
                    "Shorter = smoother graph and fresher notification, slightly more battery. 30 s is a good balance. Takes effect on the next cycle.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Alert notifications", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Pop up when a device goes offline or comes back, or its breaker is switched on/off. Always listed under the bell on the home screen.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = alerts, onCheckedChange = { vm.settings.setAlertsEnabled(it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Voice announcement", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Speaks aloud when the power goes (\"light chali gayi hai\", with a reminder to switch off the geyser, heater and pump) and when it returns (\"light aa gayi hai\"). Uses the phone's Urdu voice if installed, else reads it in English letters.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = voiceOn, onCheckedChange = { vm.settings.setVoiceEnabled(it) })
                }
                if (voiceOn) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Also speak when the breaker stops responding", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Most power cuts look like this. Stays silent if the phone's Wi-Fi drops or the router stops answering. If only the breaker loses Wi-Fi, it still speaks.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = voiceOffline, onCheckedChange = { vm.settings.setVoiceOffline(it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    NumberField("Repeat (times)", voiceRepeats, 1, 10, Modifier.weight(1f)) { vm.settings.setVoiceRepeats(it) }
                    NumberField("Gap (seconds)", voiceGap, 1, 60, Modifier.weight(1f)) { vm.settings.setVoiceGapSec(it) }
                }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val announcer = androidx.compose.runtime.remember { com.powerwatch.service.VoiceAnnouncer(ctx) }
                androidx.compose.runtime.DisposableEffect(Unit) { onDispose { announcer.shutdown() } }
                var voiceNote by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
                androidx.compose.material3.OutlinedButton(onClick = {
                    voiceNote = if (announcer.test()) {
                        if (announcer.usingUrdu) "Playing in Urdu voice." else "Urdu voice not installed. Playing in English letters. Install Urdu in the phone's text-to-speech settings."
                    } else "Voice engine still starting. Tap again."
                }) { Text("Test voice") }
                voiceNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Sleep when screen is off", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Saves battery by pausing live reading while the screen is off; resumes when it turns on. While asleep nothing is recorded live and offline alerts are paused, so leave this off if you want alerts. Gaps are estimated from the meter's energy counter.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = sleep, onCheckedChange = { vm.settings.setSleepWhenScreenOff(it) })
                }
            }
        }

        EmailCard(vm)

        CloudCard(vm)

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Keep monitoring alive", fontWeight = FontWeight.SemiBold)
                Text(
                    if (exempt) "Battery optimisation is off for PowerWatch. 👍"
                    else "Phone makers (Realme/ColorOS especially) stop background apps to save battery. Exempt PowerWatch so recording doesn't stop.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!exempt) {
                    Button(onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                        )
                        exempt = pm.isIgnoringBatteryOptimizations(context.packageName)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Allow background activity") }
                }
                Text(
                    "Also: Settings → Apps → PowerWatch → Battery → set to \"Allow background activity\" / \"Unrestricted\", and lock the app in the recent-apps screen.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("About", fontWeight = FontWeight.SemiBold)
                Text(
                    "All data stays on this phone. Devices are read over your local Wi-Fi using Tuya's LAN protocol. Unit alarms are emailed if you set an address above. The Tuya cloud is contacted only when you tap Sync on a device, and only if you added cloud keys above.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmailCard(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    val saved by vm.settings.alertEmail.collectAsState()
    var to by remember(saved) { mutableStateOf(saved) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = com.powerwatch.service.Mailer.configured
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Email alerts", fontWeight = FontWeight.SemiBold)
            Text(
                if (ready) "Sends an email when a meter reaches its soft alarm, alarm or unit limit. Leave empty to switch off."
                else "This build has no mail server. Add the SMTP settings to the .env file and build again.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ready) {
                OutlinedTextField(
                    to, { to = it }, label = { Text("Send alerts to") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                )
                Button(enabled = !busy, onClick = { busy = true; scope.launch { msg = vm.saveAlertEmail(to); busy = false } }) {
                    Text(if (busy) "Sending…" else if (to.isBlank()) "Save" else "Save & send test")
                }
            }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            if (ready) DailyReportSetting(vm, hasAddress = saved.isNotBlank())
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DailyReportSetting(vm: AppViewModel, hasAddress: Boolean) {
    val scope = rememberCoroutineScope()
    val on by vm.settings.reportEnabled.collectAsState()
    val minute by vm.settings.reportMinute.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    androidx.compose.material3.HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Daily report", fontWeight = FontWeight.SemiBold)
            Text(
                "Emails today's units, the meter in use, and each meter's units for the month and bill cycle. Android may delay it, by up to an hour when the phone is idle.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = on, enabled = hasAddress || on, onCheckedChange = { vm.setReport(it, minute) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { picking = true }) { Text("Time: ${com.powerwatch.util.Format.time(minute)}") }
        OutlinedButton(enabled = hasAddress && !busy, onClick = { busy = true; scope.launch { msg = vm.sendReportNow(); busy = false } }) { Text(if (busy) "Sending…" else "Send now") }
    }
    msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    if (picking) {
        TimeDialog("Send the report at", minute, onSave = { vm.setReport(on, it); picking = false }, onDismiss = { picking = false })
    }
}

@Composable
private fun CloudCard(vm: AppViewModel) {
    val scope = rememberCoroutineScope()
    var id by remember { mutableStateOf(vm.cloud.savedAccessId()) }
    var secret by remember { mutableStateOf("") }
    var host by remember { mutableStateOf(vm.cloud.savedHost()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val saved = vm.cloud.load() != null
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Tuya cloud history (optional)", fontWeight = FontWeight.SemiBold)
            Text(
                "Lets the Sync button on a device fill in hours the app missed (up to the last 7 days, until yesterday) using Tuya's free device logs. Paste the Access ID and Access Secret from your Tuya cloud project. The secret is stored encrypted on this phone only.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(id, { id = it }, label = { Text("Access ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                secret, { secret = it }, label = { Text(if (saved) "Access Secret (saved – type to replace)" else "Access Secret") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(host, { host = it }, label = { Text("API host (Central Europe: openapi.tuyaeu.com)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy && id.isNotBlank() && secret.isNotBlank(),
                    onClick = { busy = true; scope.launch { msg = vm.saveCloud(CloudConfig(id, secret, host)); if (msg?.startsWith("Connected") == true) secret = ""; busy = false } },
                ) { Text(if (busy) "Checking…" else "Save & test") }
                if (saved) OutlinedButton(onClick = { vm.cloud.clear(); id = ""; secret = ""; msg = "Cloud keys removed." }) { Text("Remove keys") }
            }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

/** Whole-number field: keeps what is typed while editing, saves the clamped value, and snaps back on focus loss. */
@Composable
private fun NumberField(label: String, value: Int, min: Int, max: Int, modifier: Modifier = Modifier, onSave: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            val digits = t.filter { it.isDigit() }.take(2)
            text = digits
            digits.toIntOrNull()?.let { if (it in min..max) onSave(it) }
        },
        label = { Text(label) },
        supportingText = { Text("$min to $max") },
        isError = text.toIntOrNull()?.let { it !in min..max } ?: true,
        singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        modifier = modifier,
    )
}

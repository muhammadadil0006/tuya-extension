package com.powerwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.powerwatch.tuya.DiscoveredDevice
import com.powerwatch.tuya.TuyaVersion
import com.powerwatch.util.Format
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.powerwatch.share.ShareCodec
import com.powerwatch.share.ShareException

@Composable
fun AddDeviceScreen(vm: AppViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var deviceId by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var version by remember { mutableStateOf(TuyaVersion.V35) }
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<DiscoveredDevice>?>(null) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TestResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val ctx = LocalContext.current
    var joinCode by remember { mutableStateOf<String?>(null) }
    var joinPassword by remember { mutableStateOf("") }
    var joinError by remember { mutableStateOf<String?>(null) }
    var fetching by remember { mutableStateOf(false) }
    var fetchMsg by remember { mutableStateOf<String?>(null) }
    val hasCloud = remember { vm.cloud.load() != null }
    var scanError by remember { mutableStateOf<String?>(null) }

    joinCode?.let { code ->
        AlertDialog(
            onDismissRequest = { joinCode = null; joinPassword = ""; joinError = null },
            title = { Text("Join shared device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(code, { joinCode = it; joinError = null }, label = { Text("Share code") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        joinPassword, { joinPassword = it; joinError = null }, label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), isError = joinError != null, modifier = Modifier.fillMaxWidth(),
                        supportingText = { joinError?.let { Text(it) } },
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = joinPassword.isNotEmpty() && code.isNotBlank(), onClick = {
                    try {
                        val d = ShareCodec.decode(code, joinPassword)
                        name = d.name; deviceId = d.id; ip = d.ip; key = d.localKey
                        runCatching { TuyaVersion.parse(d.version) }.getOrNull()?.let { version = it }
                        result = null; error = null
                        joinCode = null; joinPassword = ""; joinError = null
                    } catch (e: ShareException) { joinError = e.message }
                }) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { joinCode = null; joinPassword = ""; joinError = null }) { Text("Cancel") } },
        )
    }

    var ipLocked by remember { mutableStateOf(false) }
    var keyLocked by remember { mutableStateOf(false) }
    var findingIp by remember { mutableStateOf(false) }
    var ipMsg by remember { mutableStateOf<String?>(null) }
    fun findIp() {
        if (deviceId.isBlank() || key.length != 16) return
        findingIp = true; ipMsg = "Looking for the meter on this Wi-Fi…"
        scope.launch {
            val found = vm.findMeterIp(deviceId, key, version)
            if (found != null) { ip = found; ipLocked = true; result = null; ipMsg = "Found the meter at $found on this Wi-Fi." }
            else ipMsg = "Could not find the meter on this Wi-Fi. Make sure the phone is on the same network, or type the IP by hand."
            findingIp = false
        }
    }

    fun fetchKey() {
        fetching = true; fetchMsg = null
        scope.launch {
            vm.fetchLocalKey(deviceId)
                .onSuccess { info -> key = info.localKey; keyLocked = true; if (name.isBlank()) info.name?.let { name = it }; result = null; fetchMsg = "Local key filled from the Tuya cloud."
                    if (ip.isBlank() || !com.powerwatch.tuya.SubnetScanner.isPrivateIp(ip)) findIp() }
                .onFailure { fetchMsg = it.message }
            fetching = false
        }
    }

    val keyOk = key.length == 16
    val canTest = deviceId.isNotBlank() && ip.isNotBlank() && keyOk && !testing

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Add device", onBack)

        Text(
            "Devices are read directly over your Wi-Fi. You need the device's Tuya \"local key\" – it is obtained once from the Tuya developer console (see docs/getting-the-local-key.md).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Button(
            onClick = {
                scanError = null
                val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                GmsBarcodeScanning.getClient(ctx, opts).startScan()
                    .addOnSuccessListener { b -> joinCode = b.rawValue ?: "" }
                    .addOnFailureListener { scanError = "Could not open the scanner (${it.message ?: "unavailable"}). Use \"Paste share code\" instead." }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Join from QR code") }
        TextButton(onClick = { joinCode = "" }, modifier = Modifier.fillMaxWidth()) { Text("Paste share code instead") }
        scanError?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodySmall) }

        OutlinedButton(
            onClick = {
                scanning = true; error = null
                scope.launch { found = vm.discover(); scanning = false }
            },
            enabled = !scanning, modifier = Modifier.fillMaxWidth(),
        ) { Text(if (scanning) "Listening on Wi-Fi… (about 7 s)" else "Find devices on my Wi-Fi") }

        found?.let { list ->
            if (list.isEmpty()) {
                Text("No Tuya devices announced themselves. Make sure the phone is on the same Wi-Fi, or enter the details by hand.", style = MaterialTheme.typography.bodySmall)
            }
            list.forEach { d ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.ip, fontWeight = FontWeight.SemiBold)
                            Text("${d.deviceId} · v${d.version ?: "?"}", style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = {
                            ip = d.ip; deviceId = d.deviceId
                            d.version?.let { v -> runCatching { TuyaVersion.parse(v) }.getOrNull()?.let { version = it } }
                            result = null
                            if (hasCloud) { deviceId = d.deviceId; fetchKey() }
                        }) { Text("Use") }
                    }
                }
            }
        }

        OutlinedTextField(name, { name = it }, label = { Text("Name (e.g. Main breaker)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(deviceId, { deviceId = it.trim(); result = null; ipLocked = false; keyLocked = false }, label = { Text("Device ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(ip, { ip = it.trim(); result = null }, label = { Text("IP address") }, singleLine = true, enabled = !ipLocked,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            key, { key = it; result = null }, label = { Text("Local key (16 characters)") }, singleLine = true, enabled = !keyLocked,
            visualTransformation = if (keyLocked) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            isError = key.isNotEmpty() && !keyOk,
            supportingText = { if (key.isNotEmpty() && !keyOk) Text("${key.length}/16 characters") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (ipLocked || keyLocked) {
            TextButton(onClick = { ipLocked = false; keyLocked = false }, modifier = Modifier.fillMaxWidth()) { Text("Filled automatically. Tap to edit by hand") }
        }
        OutlinedButton(
            onClick = { fetchKey() }, enabled = hasCloud && deviceId.isNotBlank() && !fetching, modifier = Modifier.fillMaxWidth(),
        ) { Text(if (fetching) "Asking the Tuya cloud…" else "Fill local key from Tuya cloud") }
        if (!hasCloud) Text("Needs your Tuya Access ID and Secret: Settings → Tuya cloud history.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        fetchMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Local key filled")) MaterialTheme.colorScheme.primary else Warn) }
        OutlinedButton(
            onClick = { findIp() }, enabled = deviceId.isNotBlank() && keyOk && !findingIp, modifier = Modifier.fillMaxWidth(),
        ) { Text(if (findingIp) "Scanning this Wi-Fi…" else "Find IP on this Wi-Fi") }
        ipMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Found")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("Protocol version", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TuyaVersion.entries.forEach { v ->
                FilterChip(selected = version == v, onClick = { version = v; result = null }, label = { Text(v.text) })
            }
        }

        Button(
            onClick = {
                testing = true; error = null; result = null
                scope.launch {
                    vm.test(ip, deviceId, key, version)
                        .onSuccess { result = it }
                        .onFailure { error = it.message }
                    testing = false
                }
            },
            enabled = canTest, modifier = Modifier.fillMaxWidth(),
        ) { Text(if (testing) "Connecting…" else "Test connection") }

        error?.let { Text(it, color = Warn, style = MaterialTheme.typography.bodyMedium) }

        result?.let { r ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Connected ✓", fontWeight = FontWeight.Bold)
                    if (r.sample.powerW != null) {
                        Text("Power ${Format.power(r.sample.powerW)} · ${Format.amps(r.sample.currentA)} · ${Format.volts(r.sample.voltageV)}")
                    } else {
                        Text("Connected, but no power reading was recognised. You can still save it; the raw data points will be shown on the device page so the mapping can be fixed.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Energy counter ${Format.kwh(r.sample.energyKwh)}")
                    Text("Raw: " + r.dps.entries.joinToString { "${it.key}=${it.value}" }, style = MaterialTheme.typography.labelSmall)
                }
            }
            Button(
                onClick = { vm.save(name.ifBlank { "Device" }, deviceId, ip, key, version, r.profile, onDone) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save device") }
        }
        Spacer(Modifier.height(32.dp))
    }
}

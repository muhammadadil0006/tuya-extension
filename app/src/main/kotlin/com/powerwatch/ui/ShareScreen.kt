package com.powerwatch.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.powerwatch.share.ShareCodec
import com.powerwatch.share.SharedDevice

/** Draws [text] as a QR code (dark modules on a white card so scanners can read it in dark mode too). */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2))
    }
    Canvas(modifier.aspectRatio(1f).background(Color.White)) {
        val n = matrix.width
        val cell = size.width / n
        for (y in 0 until n) for (x in 0 until n) {
            if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/** Show an encrypted QR for one device. Needs the phone's screen lock first, then a password for this share. */
@Composable
fun ShareScreen(vm: AppViewModel, id: String, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val device by vm.repo.device(id).collectAsStateWithLifecycle(null)
    val km = remember { ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager }
    val secure = km.isDeviceSecure
    var unlocked by remember { mutableStateOf(!secure) }
    val saved = remember { vm.cloud.sharePassword() }
    var password by remember { mutableStateOf(saved ?: "") }
    var keepPw by remember { mutableStateOf(saved != null) }
    var code by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }

    val unlock = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) unlocked = true else onBack()
    }
    LaunchedEffect(Unit) {
        if (secure) {
            @Suppress("DEPRECATION")
            km.createConfirmDeviceCredentialIntent("Share device", "Confirm it's you to show the share code")?.let { unlock.launch(it) }
        }
    }
    // Keep the QR out of screenshots and the recent-apps preview.
    DisposableEffect(code != null) {
        val w = (ctx as? Activity)?.window
        if (code != null) w?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Share device", onBack)
        val d = device
        if (d == null || !unlocked) {
            Text("Waiting for your screen lock…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        if (!secure) Text("This phone has no screen lock, so anyone holding it can open this page. Set one in Android settings for better protection.", color = Warn, style = MaterialTheme.typography.bodySmall)
        Text(
            "Another phone on your Wi-Fi can read ${d.name} live. The code is encrypted with the password you choose. Tell that person the password separately, in person or by call.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "The code carries the breaker's local key. It never contains your Tuya cloud keys. Share it only with people you trust.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (code == null) {
            OutlinedTextField(
                password, { password = it }, label = { Text("Password for this share (6+ characters)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = password.isNotEmpty() && password.length < ShareCodec.MIN_PASSWORD, modifier = Modifier.fillMaxWidth(),
            )
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked = keepPw, onCheckedChange = { keepPw = it })
                Text("Remember this password on this phone (stored encrypted)", style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = { vm.cloud.setSharePassword(if (keepPw) password else null); code = ShareCodec.encode(SharedDevice(d.id, d.name, d.ip, d.localKey, d.version, d.profileJson), password) },
                enabled = password.length >= ShareCodec.MIN_PASSWORD, modifier = Modifier.fillMaxWidth(),
            ) { Text("Show QR code") }
        } else {
            Box(Modifier.fillMaxWidth().padding(8.dp)) { QrCode(code!!, Modifier.fillMaxWidth()) }
            Text("On the other phone: open PowerWatch → Add device → Join from QR code, scan this, then enter the password.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("PowerWatch share code", code))
                copied = true
            }, modifier = Modifier.fillMaxWidth()) { Text(if (copied) "Copied" else "Copy code as text (if scanning fails)") }
            OutlinedButton(onClick = { code = null; if (!keepPw) password = ""; copied = false }, modifier = Modifier.fillMaxWidth()) { Text("Hide code") }
        }
    }
}

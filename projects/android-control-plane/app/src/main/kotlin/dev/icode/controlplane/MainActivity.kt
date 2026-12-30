package dev.icode.controlplane

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startService(Intent(this, ControlPlaneForegroundService::class.java))
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    ControlPlaneScreen()
                }
            }
        }
    }
}

/** Real Termux TerminalSession bound to TerminalView (remote PTY feed point). */
private class AppTerminalSessionClient : TerminalSessionClient {
    override fun onTextChanged(session: TerminalSession) = Unit
    override fun onTitleChanged(session: TerminalSession) = Unit
    override fun onSessionFinished(session: TerminalSession) = Unit
    override fun onCopyTextToClipboard(session: TerminalSession, text: String) = Unit
    override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
    override fun onBell(session: TerminalSession) = Unit
    override fun onColorsChanged(session: TerminalSession) = Unit
    override fun onTerminalCursorStateChange(blinking: Boolean) = Unit
    override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit
    override fun getTerminalCursorStyle(): Int = 0
    override fun logError(tag: String, msg: String) = Unit
    override fun logWarn(tag: String, msg: String) = Unit
    override fun logInfo(tag: String, msg: String) = Unit
    override fun logDebug(tag: String, msg: String) = Unit
    override fun logVerbose(tag: String, msg: String) = Unit
    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) = Unit
    override fun logStackTrace(tag: String, e: Exception) = Unit
}

@Composable
fun TermuxTerminal(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val handler = remember { Handler(Looper.getMainLooper()) }
    // Dummy long-lived session so TerminalView has an emulator to render; remote bytes feed it.
    val session = remember {
        AppTerminalSessionClient().let { client ->
            TerminalSession("sleep", arrayOf("3600"), emptyArray(), emptyArray(), 1000, client).also { s ->
                s.initializeEmulator(80, 24, 0, 0)
            }
        }
    }
    val wsRef = remember { mutableStateOf<WebSocket?>(null) }
    val connected = remember { mutableStateOf(false) }
    val http = remember { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }

    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = {
                if (wsRef.value != null) return@Button
                val req = Request.Builder().url("ws://127.0.0.1:8788/bridge/pty?session=term&cols=80&rows=24").build()
                val listener = object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                        connected.value = true
                    }
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        handler.post {
                            try { session.getEmulator().append(bytes.toByteArray(), bytes.size()) } catch (_: Exception) { }
                        }
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) { /* ignore text frames for pty */ }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                        connected.value = false
                        wsRef.value = null
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        connected.value = false
                        wsRef.value = null
                    }
                }
                wsRef.value = http.newWebSocket(req, listener)
            }) { Text(if (connected.value) "Connected" else "Connect") }
            Button(onClick = {
                wsRef.value?.close(1000, "user")
                wsRef.value = null
                connected.value = false
            }) { Text("Disconnect") }
            Button(onClick = {
                wsRef.value?.send("""{"type":"close"}""")
                wsRef.value?.close(1000, "kill")
                wsRef.value = null
                connected.value = false
            }) { Text("Kill") }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                TerminalView(context, null).apply {
                    setTextSize(12)
                    attachSession(session)
                }
            },
            update = { view ->
                view.setTerminalViewClient(object : com.termux.view.TerminalViewClient {
                    private fun sendInput(data: String) {
                        val ws = wsRef.value
                        if (ws != null && connected.value) {
                            ws.send(data)
                        }
                    }
                    override fun onScale(scale: Float): Float = 1f
                    override fun onSingleTapUp(ev: android.view.MotionEvent) = Unit
                    override fun shouldBackButtonBeMappedToEscape(): Boolean = true
                    override fun shouldEnforceCharBasedInput(): Boolean = false
                    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
                    override fun isTerminalViewSelected(): Boolean = false
                    override fun copyModeChanged(enabled: Boolean) = Unit
                    override fun onKeyDown(code: Int, ev: android.view.KeyEvent, session: TerminalSession): Boolean {
                        when (code) {
                            KeyEvent.KEYCODE_ENTER -> { sendInput("\n"); return true }
                            KeyEvent.KEYCODE_DEL -> { sendInput("\u007f"); return true }
                            KeyEvent.KEYCODE_BACK -> { sendInput("\u001b"); return true }
                        }
                        return false
                    }
                    override fun onKeyUp(code: Int, ev: android.view.KeyEvent): Boolean = false
                    override fun onLongPress(ev: android.view.MotionEvent): Boolean = false
                    override fun readControlKey(): Boolean = false
                    override fun readAltKey(): Boolean = false
                    override fun readShiftKey(): Boolean = false
                    override fun readFnKey(): Boolean = false
                    override fun onCodePoint(codePoint: Int, repeat: Boolean, session: TerminalSession): Boolean {
                        if (codePoint >= 0x20) {
                            val chars = Character.toChars(codePoint)
                            sendInput(String(chars))
                            return true
                        }
                        return false
                    }
                    override fun onEmulatorSet() = Unit
                    override fun logError(tag: String, msg: String) = Unit
                    override fun logWarn(tag: String, msg: String) = Unit
                    override fun logInfo(tag: String, msg: String) = Unit
                    override fun logDebug(tag: String, msg: String) = Unit
                    override fun logVerbose(tag: String, msg: String) = Unit
                    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) = Unit
                    override fun logStackTrace(tag: String, e: Exception) = Unit
                })
            }
        )
    }
}

/** Sora Editor code editor (Apache-2.0) — Tree-sitter syntax, LSP, folding. */
@Composable
fun SoraEditorView(modifier: Modifier = Modifier, initialText: String = "") {
    val ctx = LocalContext.current
    val editor = remember { CodeEditor(ctx) }
    LaunchedEffect(editor) {
        editor.setText(initialText)
    }
    AndroidView(
        factory = { editor },
        modifier = modifier.fillMaxSize()
    )
}

@Composable
fun ControlPlaneScreen() {
    val scope = rememberCoroutineScope()
    val client = remember { WrapperClient() }
    var status by remember { mutableStateOf<WrapperStatus?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiffModal by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { client.status() }
            .onSuccess { status = it }
            .onFailure { error = it.message }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Android Control Plane", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))

        Text("Active profile: ${status?.activeProfile ?: "loading…"}", style = MaterialTheme.typography.bodyMedium)
        Text("Egress: ${status?.egressMode ?: "-"}  |  allow_fallback: ${status?.allowFallback}", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("omniroute-local", "local-offline", "termux-local").forEach { p ->
                Button(onClick = {
                    scope.launch {
                        runCatching { client.switchProfile(p) }
                            .onSuccess { runCatching { client.status() }.onSuccess { status = it } }
                            .onFailure { error = it.message }
                    }
                }) { Text(p) }
            }
        }

        status?.lastRefusal?.let { r ->
            Spacer(Modifier.height(8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Refusal: ${r.type} (${r.status})", color = MaterialTheme.colorScheme.onErrorContainer)
                    Text(r.message.take(200), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { scope.launch { runCatching { client.status() }.onSuccess { status = it } } }) { Text("Retry") }
                        Button(onClick = { showDiffModal = true }) { Text("Debug copy") }
                    }
                }
            }
        }

        error?.let { Text("Error: $it", color = MaterialTheme.colorScheme.error) }

        Spacer(Modifier.height(12.dp))
        Button(onClick = { showDiffModal = true }) { Text("Open diff-approval modal") }

        // Termux terminal view — remote PTY over bridge WS, rendered by Termux TerminalView (GPLv3)
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth().height(260.dp)) {
            Column(Modifier.fillMaxSize()) {
                Text("Terminal (remote PTY via 127.0.0.1:8788)", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(8.dp))
                TermuxTerminal(modifier = Modifier.fillMaxSize().padding(4.dp))
            }
        }

        // Sora Editor — code viewing/editing (Apache-2.0)
        Spacer(Modifier.height(12.dp))
        Card(Modifier.fillMaxWidth().height(300.dp)) {
            Column(Modifier.fillMaxSize()) {
                Text("Editor (Sora)", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(8.dp))
                SoraEditorView(
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                    initialText = "// Hello from Sora Editor\nval message = \"Android Control Plane\"\nprintln(message)\n"
                )
            }
        }
    }

    if (showDiffModal) {
        AlertDialog(
            onDismissRequest = { showDiffModal = false },
            title = { Text("Diff approval + rollback") },
            text = { Text("Review staged diff, then approve or rollback to last snapshot (state/last_snapshot.json).") },
            confirmButton = { TextButton(onClick = { showDiffModal = false }) { Text("Approve") } },
            dismissButton = { TextButton(onClick = { showDiffModal = false }) { Text("Rollback") } },
        )
    }
}
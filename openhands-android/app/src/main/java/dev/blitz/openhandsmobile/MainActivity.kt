package dev.blitz.openhandsmobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * One screen: OpenCode's own terminal UI on top, and phone-style controls below it:
 * a row of keys phones lack, and a normal text box (autocorrect, voice typing, paste)
 * whose Send button types the message into OpenCode.
 */
class MainActivity : Activity() {

    private lateinit var env: UbuntuEnv
    private lateinit var terminalView: TerminalView
    private lateinit var overlay: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var restartButton: Button
    private lateinit var ctrlKey: TextView
    private lateinit var inputField: EditText
    private lateinit var monoFont: Typeface

    private val main = Handler(Looper.getMainLooper())
    private var ctrlOn = false
    private var fontPx = 0
    private var minFontPx = 0
    private var maxFontPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = UbuntuEnv(applicationContext)
        monoFont = try {
            Typeface.createFromAsset(assets, "fonts/JetBrainsMono-Regular.ttf")
        } catch (e: Exception) {
            Typeface.MONOSPACE
        }
        buildUi()

        val selftest = intent?.getStringExtra("selftest")
        if (selftest != null) {
            runSelfTest(selftest)
            return
        }
        val existing = SessionHolder.session
        if (existing != null && existing.isRunning) attach(existing) else prepareAndStart()
    }

    override fun onResume() {
        super.onResume()
        if (::terminalView.isInitialized && terminalView.mTermSession != null) terminalView.onScreenUpdated()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        moveTaskToBack(true) // keep the agent running; the notification brings you back
    }

    // ---------------------------------------------------------------- setup + session

    private fun prepareAndStart() {
        showOverlay("Getting things ready…", showProgress = true)
        Thread {
            try {
                if (!env.isRootfsReady()) {
                    main.post { statusText.text = "Unpacking Linux (first launch only, about a minute)…" }
                }
                SessionHolder.ensureReady(env) { done, total ->
                    main.post {
                        progressBar.isIndeterminate = total <= 0
                        if (total > 0) { progressBar.max = total; progressBar.progress = done }
                    }
                }
                main.post {
                    if (isDestroyed) return@post // a rebuilt screen does its own start
                    // The screen may have been rebuilt while we worked; reuse a session if one started.
                    val existing = SessionHolder.session
                    if (existing != null && existing.isRunning) attach(existing) else startSession()
                }
            } catch (e: Throwable) {
                Log.e(UbuntuEnv.TAG, "Setup failed", e)
                main.post { showOverlay("Setup failed:\n${e.message ?: e}", showRestart = true) }
            }
        }.start()
    }

    private fun startSession() {
        val cmd = env.prootCommand(listOf("/bin/bash", "/opt/pocket-coder/launch.sh"))
        val envArray = env.hostEnv().map { "${it.key}=${it.value}" }.toTypedArray()
        val session = TerminalSession(cmd[0], filesDir.path, cmd.toTypedArray(), envArray, 5000, sessionClient)
        SessionHolder.session = session
        attach(session)
        SessionService.start(this)
    }

    private fun attach(session: TerminalSession) {
        overlay.visibility = View.GONE
        session.updateTerminalSessionClient(sessionClient)
        terminalView.attachSession(session)
        inputField.requestFocus()
    }

    // ---------------------------------------------------------------- self-test (CI)

    /** Used by the GitHub build to check the environment on an emulator. Logs to tag "OHA". */
    private fun runSelfTest(mode: String) {
        showOverlay("Running self-test ($mode)…", showProgress = true)
        if (SessionHolder.selftestStarted) return
        SessionHolder.selftestStarted = true
        Thread {
            var rc = -1
            try {
                SessionHolder.ensureReady(env) { done, total ->
                    if (done % 2000 == 0) Log.i(UbuntuEnv.TAG, "unpack $done/$total")
                }
                Log.i(UbuntuEnv.TAG, "rootfs ready")
                val pb = ProcessBuilder(env.prootCommand(listOf("/bin/bash", "/opt/pocket-coder/launch.sh", "selftest-$mode")))
                pb.redirectErrorStream(true)
                pb.directory(filesDir)
                pb.environment().clear()
                pb.environment().putAll(env.hostEnv())
                val p = pb.start()
                p.outputStream.close()
                p.inputStream.bufferedReader().forEachLine { Log.i(UbuntuEnv.TAG, it.take(1000)) }
                rc = p.waitFor()
            } catch (e: Throwable) {
                Log.e(UbuntuEnv.TAG, "self-test crashed", e)
            }
            Log.i(UbuntuEnv.TAG, "OHA_SELFTEST_DONE rc=$rc")
            main.post { showOverlay("Self-test finished (rc=$rc)") }
        }.start()
    }

    // ---------------------------------------------------------------- sending input

    /** Types the message box into OpenCode and presses Enter. Empty box = just Enter. */
    private fun sendInput() {
        val session = SessionHolder.session ?: return
        val text = inputField.text.toString().trimEnd()
        inputField.setText("")
        when {
            text.isEmpty() -> session.write("\r")
            // Typed like keys, so OpenCode's command list opens and Enter picks the command.
            text.startsWith("/") && !text.contains('\n') -> typeCommand(text)
            // One line: type it as keystrokes. OpenCode handles keys in order, so the
            // Enter that follows always sees the whole message.
            !text.contains('\n') && !text.contains('@') -> {
                session.write(text)
                main.postDelayed({ pressEnter(session) }, 150)
            }
            // Several lines (or @-mentions): paste, so newlines stay inside the message.
            // OpenCode inserts pastes asynchronously, so give it time before Enter.
            else -> {
                session.emulator?.paste(text) ?: session.write(text)
                main.postDelayed({ pressEnter(session) }, 700)
            }
        }
    }

    /**
     * Enter, then a space and a backspace a moment later. Under proot OpenCode can hold a lone
     * Enter until the next keystroke arrives; the space releases it, the backspace removes it.
     */
    private fun pressEnter(session: TerminalSession) {
        session.write("\r")
        main.postDelayed({ session.write(" \u007f") }, 400)
    }

    /** Types a slash command into OpenCode's prompt and runs it. */
    private fun typeCommand(command: String) {
        val session = SessionHolder.session ?: return
        session.write(command)
        main.postDelayed({ session.write("\r") }, 250)
    }

    private fun sendKey(keyCode: Int) {
        if (terminalView.mTermSession == null) return
        val mod = if (ctrlOn) KeyHandler.KEYMOD_CTRL else 0
        terminalView.handleKeyCode(keyCode, mod)
        setCtrl(false)
    }

    private fun sendCtrl(letter: Char) {
        SessionHolder.session?.write(byteArrayOf((letter.uppercaseChar().code - 64).toByte()), 0, 1)
    }

    private fun pasteClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!text.isNullOrEmpty()) inputField.text.insert(inputField.selectionStart.coerceAtLeast(0), text)
    }

    /**
     * Opens the workspace in Android's Files app. If this phone's Files app can't open a
     * location directly, shows the system file picker there instead; a picked file opens.
     */
    private fun openFiles() {
        val root = DocumentsContract.buildRootUri(WorkspaceDocumentsProvider.AUTHORITY, WorkspaceDocumentsProvider.ROOT_ID)
        val browse = Intent(Intent.ACTION_VIEW)
            .setDataAndType(root, DocumentsContract.Root.MIME_TYPE_ITEM)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            startActivity(browse)
            return
        } catch (e: Exception) {
            Log.w(UbuntuEnv.TAG, "Files app can't open roots directly", e)
        }
        val workspaceDoc = DocumentsContract.buildDocumentUri(
            WorkspaceDocumentsProvider.AUTHORITY,
            java.io.File(filesDir, "ubuntu/root/workspace").canonicalPath
        )
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, workspaceDoc)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQUEST_PICK_FILE)
        } catch (e: Exception) {
            Toast.makeText(this, "No file browser found on this phone", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQUEST_PICK_FILE || resultCode != RESULT_OK || uri == null) return
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(view, "Open with"))
        } catch (e: Exception) {
            Toast.makeText(this, "No app can open this file", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTerminalKeyboard() {
        terminalView.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(terminalView, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun setCtrl(on: Boolean) {
        ctrlOn = on
        ctrlKey.setTextColor(if (on) ACCENT else TEXT)
        (ctrlKey.background as? GradientDrawable)?.setColor(if (on) CHIP_ACTIVE else CHIP)
    }

    private fun changeFont(deltaPx: Int) {
        fontPx = (fontPx + deltaPx).coerceIn(minFontPx, maxFontPx)
        terminalView.setTextSize(fontPx)
    }

    private fun showMenu(anchor: View) {
        val items = listOf(
            "Open files folder" to { openFiles() },
            "Choose model" to { typeCommand("/models") },
            "New session" to { typeCommand("/new") },
            "Past sessions" to { typeCommand("/sessions") },
            "Undo last change" to { typeCommand("/undo") },
            "Switch Build / Plan agent" to { sendKey(KeyEvent.KEYCODE_TAB) },
            "Stop OpenCode's reply (Esc)" to { sendKey(KeyEvent.KEYCODE_ESCAPE) },
            "Send Ctrl+C" to { sendCtrl('c') },
            "Type directly in the terminal" to { showTerminalKeyboard() },
            "Bigger text" to { changeFont(sp(1f)) },
            "Smaller text" to { changeFont(-sp(1f)) },
            "OpenCode help" to { typeCommand("/help") },
        )
        val menu = PopupMenu(this, anchor)
        items.forEachIndexed { i, (label, _) -> menu.menu.add(0, i, i, label) }
        menu.setOnMenuItemClickListener { item -> items[item.itemId].second(); true }
        menu.show()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        window.statusBarColor = BG
        window.navigationBarColor = BAR

        // Big enough to read, small enough for ~48 columns across the narrow side of the screen.
        val narrowPx = minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        minFontPx = sp(8f)
        maxFontPx = sp(24f)
        fontPx = (narrowPx / (48 * 0.6f)).toInt().coerceIn(sp(10f), sp(13f))

        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        terminalView = TerminalView(this, null).apply {
            setBackgroundColor(BG)
            isFocusable = true
            isFocusableInTouchMode = true
            setTerminalViewClient(viewClient)
            setTextSize(fontPx)
            setTypeface(monoFont)
        }
        column.addView(terminalView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Keys row
        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), 0)
        }
        keys.addView(chip("Esc") { sendKey(KeyEvent.KEYCODE_ESCAPE) })
        keys.addView(chip("Tab") { sendKey(KeyEvent.KEYCODE_TAB) })
        keys.addView(chip("↑") { sendKey(KeyEvent.KEYCODE_DPAD_UP) })
        keys.addView(chip("↓") { sendKey(KeyEvent.KEYCODE_DPAD_DOWN) })
        keys.addView(chip("←") { sendKey(KeyEvent.KEYCODE_DPAD_LEFT) })
        keys.addView(chip("→") { sendKey(KeyEvent.KEYCODE_DPAD_RIGHT) })
        ctrlKey = chip("Ctrl") { setCtrl(!ctrlOn) }
        keys.addView(ctrlKey)
        keys.addView(chip("Files") { openFiles() })
        keys.addView(chip("/models") { typeCommand("/models") })
        keys.addView(chip("/new") { typeCommand("/new") })
        keys.addView(chip("⌨") { showTerminalKeyboard() })
        val keysScroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(BAR)
            addView(keys)
        }
        column.addView(keysScroller, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Message row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(BAR)
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        val menuButton = roundButton("⋯", CHIP, TEXT) { }
        menuButton.setOnClickListener { showMenu(menuButton) }
        inputRow.addView(menuButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        inputField = EditText(this).apply {
            hint = "Message OpenCode…"
            setHintTextColor(HINT)
            setTextColor(TEXT)
            textSize = 15f
            typeface = monoFont
            background = rounded(FIELD, dp(22).toFloat())
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minHeight = dp(44)
            maxLines = 5
            // Wraps like a chat box, but the keyboard shows a Send key instead of Enter.
            setRawInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            )
            setHorizontallyScrolling(false)
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, actionId, event ->
                when {
                    actionId == EditorInfo.IME_ACTION_SEND -> { sendInput(); true }
                    event != null && event.keyCode == KeyEvent.KEYCODE_ENTER -> {
                        if (event.action == KeyEvent.ACTION_DOWN) sendInput()
                        true
                    }
                    else -> false
                }
            }
        }
        inputRow.addView(inputField, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        inputRow.addView(roundButton("↑", ACCENT, Color.BLACK) { sendInput() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        column.addView(inputRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Setup / error overlay
        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(BG)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            isClickable = true
        }
        overlay.addView(TextView(this).apply {
            text = "Pocket Coder"
            setTextColor(ACCENT)
            textSize = 26f
            typeface = Typeface.create(monoFont, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        overlay.addView(TextView(this).apply {
            text = "OpenCode on your phone"
            setTextColor(HINT)
            textSize = 14f
            typeface = monoFont
            gravity = Gravity.CENTER
        })
        statusText = TextView(this).apply {
            setTextColor(TEXT)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(16))
        }
        overlay.addView(statusText)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        overlay.addView(progressBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        restartButton = Button(this).apply {
            text = "Start again"
            setOnClickListener { prepareAndStart() }
        }
        overlay.addView(restartButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    }

    private fun showOverlay(message: String, showProgress: Boolean = false, showRestart: Boolean = false) {
        overlay.visibility = View.VISIBLE
        statusText.text = message
        progressBar.visibility = if (showProgress) View.VISIBLE else View.GONE
        progressBar.isIndeterminate = true
        restartButton.visibility = if (showRestart) View.VISIBLE else View.GONE
    }

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(TEXT)
        textSize = 14f
        typeface = monoFont
        gravity = Gravity.CENTER
        minWidth = dp(44)
        minHeight = dp(36)
        setPadding(dp(12), 0, dp(12), 0)
        background = rounded(CHIP, dp(8).toFloat())
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(36)).apply { marginEnd = dp(6) }
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun roundButton(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(fg)
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = rounded(bg, dp(22).toFloat())
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun sp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics).toInt()

    // ---------------------------------------------------------------- terminal callbacks

    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) = terminalView.onScreenUpdated()
        override fun onTitleChanged(changedSession: TerminalSession) = Unit
        override fun onSessionFinished(finishedSession: TerminalSession) {
            if (SessionHolder.session === finishedSession) SessionHolder.session = null
            SessionService.stop(this@MainActivity)
            showOverlay("The session ended (exit code ${finishedSession.exitStatus}).", showRestart = true)
        }
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            if (text == null) return
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("terminal", text))
        }
        override fun onPasteTextFromClipboard(session: TerminalSession?) {
            val cm = getSystemService(ClipboardManager::class.java)
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()
            if (!text.isNullOrEmpty()) session?.emulator?.paste(text)
        }
        override fun onBell(session: TerminalSession) = Unit
        override fun onColorsChanged(session: TerminalSession) = terminalView.invalidate()
        override fun onTerminalCursorStateChange(state: Boolean) = Unit
        override fun getTerminalCursorStyle(): Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE
        override fun logError(tag: String?, message: String?) { Log.e(tag, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message.orEmpty()) }
        override fun logDebug(tag: String?, message: String?) { Log.d(tag, message.orEmpty()) }
        override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message.orEmpty()) }
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message.orEmpty(), e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "error", e) }
    }

    private val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) {
                changeFont(if (scale > 1f) sp(1f) else -sp(1f))
                return 1.0f
            }
            return scale
        }
        // Taps go to OpenCode as clicks; the message box stays the place to type.
        override fun onSingleTapUp(e: MotionEvent?) = Unit
        override fun shouldBackButtonBeMappedToEscape(): Boolean = false
        override fun shouldEnforceCharBasedInput(): Boolean = true
        override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
        override fun isTerminalViewSelected(): Boolean = true
        override fun copyModeChanged(copyMode: Boolean) = Unit
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean = false
        override fun onLongPress(event: MotionEvent?): Boolean = false
        override fun readControlKey(): Boolean = ctrlOn
        override fun readAltKey(): Boolean = false
        override fun readShiftKey(): Boolean = false
        override fun readFnKey(): Boolean = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
            if (ctrlOn) main.post { setCtrl(false) }
            return false
        }
        override fun onEmulatorSet() = Unit
        override fun logError(tag: String?, message: String?) { Log.e(tag, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag, message.orEmpty()) }
        override fun logDebug(tag: String?, message: String?) { Log.d(tag, message.orEmpty()) }
        override fun logVerbose(tag: String?, message: String?) { Log.v(tag, message.orEmpty()) }
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag, message.orEmpty(), e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag, "error", e) }
    }

    companion object {
        private const val REQUEST_PICK_FILE = 41
        private const val BG = 0xFF0A0A0A.toInt()
        private const val BAR = 0xFF141414.toInt()
        private const val CHIP = 0xFF262626.toInt()
        private const val CHIP_ACTIVE = 0xFF3A2E1A.toInt()
        private const val FIELD = 0xFF1E1E1E.toInt()
        private const val TEXT = 0xFFEEEEEE.toInt()
        private const val HINT = 0xFF808080.toInt()
        private const val ACCENT = 0xFFF5A742.toInt()
    }
}

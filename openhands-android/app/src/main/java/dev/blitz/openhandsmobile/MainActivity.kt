package dev.blitz.openhandsmobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

class MainActivity : Activity() {

    private lateinit var env: UbuntuEnv
    private lateinit var terminalView: TerminalView
    private lateinit var overlay: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var restartButton: Button
    private lateinit var ctrlKey: TextView
    private lateinit var altKey: TextView

    private val main = Handler(Looper.getMainLooper())
    private var ctrlOn = false
    private var altOn = false
    private var fontPx = 0
    private var minFontPx = 0
    private var maxFontPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        env = UbuntuEnv(applicationContext)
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
                    main.post { statusText.text = "Unpacking Ubuntu (first launch only, about a minute)…" }
                    env.extractRootfs { done, total ->
                        main.post {
                            progressBar.isIndeterminate = total <= 0
                            if (total > 0) { progressBar.max = total; progressBar.progress = done }
                        }
                    }
                }
                env.prepare()
                main.post { startSession() }
            } catch (e: Throwable) {
                Log.e(UbuntuEnv.TAG, "Setup failed", e)
                main.post { showOverlay("Setup failed:\n${e.message ?: e}", showRestart = true) }
            }
        }.start()
    }

    private fun startSession() {
        val cmd = env.prootCommand(listOf("/bin/bash", "/opt/openhands-android/launch.sh"))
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
        terminalView.requestFocus()
        main.postDelayed({ showKeyboard() }, 300)
    }

    // ---------------------------------------------------------------- self-test (CI)

    /** Used by the GitHub build to check the environment on an emulator. Logs to tag "OHA". */
    private fun runSelfTest(mode: String) {
        showOverlay("Running self-test ($mode)…", showProgress = true)
        Thread {
            var rc = -1
            try {
                if (!env.isRootfsReady()) {
                    env.extractRootfs { done, total -> if (done % 2000 == 0) Log.i(UbuntuEnv.TAG, "unpack $done/$total") }
                }
                env.prepare()
                Log.i(UbuntuEnv.TAG, "rootfs ready")
                val pb = ProcessBuilder(env.prootCommand(listOf("/bin/bash", "/opt/openhands-android/launch.sh", "selftest-$mode")))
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

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val root = FrameLayout(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // OpenHands' screens need roughly 64+ columns; fit that across the narrow side of the
        // screen (monospace glyphs are ~0.6 em wide), but never go above 12sp.
        val narrowPx = minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        minFontPx = sp(6f)
        maxFontPx = sp(28f)
        fontPx = (narrowPx / (64 * 0.6f)).toInt().coerceIn(minFontPx, sp(12f))
        terminalView = TerminalView(this, null).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            setTerminalViewClient(viewClient)
            setTextSize(fontPx)
            setTypeface(Typeface.MONOSPACE)
        }
        column.addView(terminalView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val keys = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keys.addView(key("ESC") { sendKey(KeyEvent.KEYCODE_ESCAPE) })
        keys.addView(key("TAB") { sendKey(KeyEvent.KEYCODE_TAB) })
        ctrlKey = key("CTRL") { ctrlOn = !ctrlOn; refreshModifierKeys() }
        keys.addView(ctrlKey)
        altKey = key("ALT") { altOn = !altOn; refreshModifierKeys() }
        keys.addView(altKey)
        keys.addView(key("←") { sendKey(KeyEvent.KEYCODE_DPAD_LEFT) })
        keys.addView(key("↓") { sendKey(KeyEvent.KEYCODE_DPAD_DOWN) })
        keys.addView(key("↑") { sendKey(KeyEvent.KEYCODE_DPAD_UP) })
        keys.addView(key("→") { sendKey(KeyEvent.KEYCODE_DPAD_RIGHT) })
        keys.addView(key("PASTE") { pasteClipboard() })
        keys.addView(key("⌨") { showKeyboard() })
        keys.addView(key("A-") { changeFont(-sp(1f)) })
        keys.addView(key("A+") { changeFont(sp(1f)) })
        val keyScroller = HorizontalScrollView(this).apply {
            setBackgroundColor(0xFF1F2937.toInt())
            isHorizontalScrollBarEnabled = false
            addView(keys)
        }
        column.addView(keyScroller, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            isClickable = true
        }
        overlay.addView(TextView(this).apply {
            text = "OpenHands Mobile"
            setTextColor(0xFFFBBF24.toInt())
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(16))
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

    private fun key(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 15f
        typeface = Typeface.MONOSPACE
        gravity = Gravity.CENTER
        minWidth = dp(48)
        setPadding(dp(12), dp(11), dp(12), dp(11))
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
        setOnClickListener { onClick() }
    }

    private fun refreshModifierKeys() {
        ctrlKey.setTextColor(if (ctrlOn) 0xFFFBBF24.toInt() else Color.WHITE)
        altKey.setTextColor(if (altOn) 0xFFFBBF24.toInt() else Color.WHITE)
    }

    private fun sendKey(keyCode: Int) {
        if (terminalView.mTermSession == null) return
        var mod = 0
        if (ctrlOn) mod = mod or KeyHandler.KEYMOD_CTRL
        if (altOn) mod = mod or KeyHandler.KEYMOD_ALT
        terminalView.handleKeyCode(keyCode, mod)
        ctrlOn = false
        altOn = false
        refreshModifierKeys()
    }

    private fun pasteClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!text.isNullOrEmpty()) SessionHolder.session?.emulator?.paste(text)
    }

    private fun showKeyboard() {
        terminalView.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(terminalView, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun changeFont(deltaPx: Int) {
        fontPx = (fontPx + deltaPx).coerceIn(minFontPx, maxFontPx)
        terminalView.setTextSize(fontPx)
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
        override fun onPasteTextFromClipboard(session: TerminalSession?) = pasteClipboard()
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
        override fun onSingleTapUp(e: MotionEvent?) = showKeyboard()
        override fun shouldBackButtonBeMappedToEscape(): Boolean = false
        override fun shouldEnforceCharBasedInput(): Boolean = true
        override fun shouldUseCtrlSpaceWorkaround(): Boolean = false
        override fun isTerminalViewSelected(): Boolean = true
        override fun copyModeChanged(copyMode: Boolean) = Unit
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean = false
        override fun onLongPress(event: MotionEvent?): Boolean = false
        override fun readControlKey(): Boolean = ctrlOn
        override fun readAltKey(): Boolean = altOn
        override fun readShiftKey(): Boolean = false
        override fun readFnKey(): Boolean = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
            if (ctrlOn || altOn) main.post { ctrlOn = false; altOn = false; refreshModifierKeys() }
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
}

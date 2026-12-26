package pe.boniface.lipi.a11y

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.text.TextUtils
import android.view.accessibility.AccessibilityNodeInfo
import pe.boniface.lipi.core.insert.FieldPicker
import pe.boniface.lipi.core.insert.Surrounding
import pe.boniface.lipi.core.text.FieldKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The field a take types into, pinned at touch-down: its input session ([generation]) and the node that session's focus
 * event named ([windowId], [nodeKey]; -1 and empty when that event had not come yet).
 */
data class Pin(val packageName: String, val windowId: Int, val nodeKey: String, val generation: Int) {
    /**
     * The node that focus event came from, read again just before a write; null when the pin names no node or one that
     * could not be read. Outside equals and toString: a node's toString carries its text.
     */
    var node: AccessibilityNodeInfo? = null
        internal set
}

/** What [Inserter] needs from the focused editor. A call that takes a [Pin] uses only that pin's own input connection. */
interface EditorPort {
    fun cachedPin(): Pin?                                // EditorSession.snapshot (no IPC) plus the node of its session's last focus event; null without a snapshot
    fun samePin(pin: Pin): Boolean                       // same generation, input started, and no focus event of that session named another node; no IPC
    fun stillFocused(pin: Pin): Boolean                  // blocking IPC: a text Pin.node, read again, is focused and no password field; else the field focused now is no password field
    fun isPasswordTarget(): Boolean
    fun inputType(): Int
    fun capsExpected(pin: Pin): Boolean?                 // getCursorCapsMode(TextUtils.CAP_MODE_SENTENCES) != 0; null without the pin's connection
    fun readSurrounding(pin: Pin, before: Int, after: Int): Surrounding?   // blocking IPC; call off the main thread
    fun readNodeText(): String?
    fun commit(pin: Pin, text: String): Boolean          // false when the pin's session ended or has no connection (nothing sent)
    suspend fun awaitSelectionChange(timeoutMs: Long): Boolean
    fun copyToClipboard(text: String): Boolean           // EXTRA_IS_SENSITIVE; false when the clip reads back different (a denied read counts as written)
    fun paste(): Boolean                                 // ACTION_PASTE on the focused node; false for a password node
    fun pressEnter(pin: Pin): Boolean = false            // an Enter key press through the pin's connection
    fun pressSend(app: String?): Boolean = false         // presses the send button of an app that sends on no key (SEND_BUTTONS), of [app] when given; blocking IPC
    fun deleteWord(pin: Pin): Boolean = false            // deletes the word (and the spaces after it) before the cursor
    fun focusedFieldPackage(): String? = null            // the app of the editable node with input focus, session or not
    fun imeEnter(): Boolean = false                      // the focused field's own Enter action (send, done), no connection needed
    fun nodeSurrounding(): Surrounding? = null           // the focused field's text either side of its cursor, from its node
    fun focusFieldOnScreen(app: String?): Boolean = false // no field has focus: gives it to one on the screen (FieldPicker), of [app] when given; blocking IPC
    fun webField(): Boolean = false                      // the focused field is a web page's, in a browser or a WebView
    fun connected(): Boolean = cachedPin() != null       // an input session with a connection to type through: Android can start one without
    fun wakeField(): Boolean = false                     // gives the focused field its focus again, for an input session; blocking IPC
    fun setTextAtCursor(text: String): Boolean = false   // writes [text] at the focused field's cursor through its node: no clipboard
}

/** The real port over DictationAccessibilityService.instance and its EditorSession. */
class AccessibilityEditorPort(private val context: Context) : EditorPort {
    private val service get() = DictationAccessibilityService.instance
    private val editor get() = service?.editor

    override fun cachedPin(): Pin? {
        val service = service ?: return null
        val snapshot = service.editor.snapshot ?: return null
        val focus = service.lastFocus?.takeIf { it.generation == snapshot.generation } // an older field's event names nothing
        return Pin(snapshot.packageName, focus?.windowId ?: -1, focus?.nodeKey.orEmpty(), snapshot.generation)
            .apply { node = focus?.node }
    }

    /**
     * A focus event comes up to 100 ms after the move it reports. Read again from its app just before the write, past
     * the node cache, the pinned text node narrows that to this one IPC. A pin with no text node to read checks only
     * that the field focused now is not a password field. That includes a focus event from the host view: Compose's
     * root node and Chromium's host node report isFocused false even while one of their fields has input focus.
     */
    override fun stillFocused(pin: Pin): Boolean {
        val node = pin.node?.takeIf { it.isEditable } ?: return !isPasswordTarget()
        return node.refresh() && node.isFocused && !FieldKind.isPassword(node.inputType, node.isPassword)
    }

    override fun samePin(pin: Pin): Boolean =
        editor?.let { it.generation == pin.generation && it.inputStarted } == true && sameNode(pin)

    override fun isPasswordTarget(): Boolean =
        FieldKind.isPassword(inputType(), service?.focusedEditable()?.isPassword == true)

    override fun inputType(): Int = editor?.snapshot?.inputType ?: 0

    override fun capsExpected(pin: Pin): Boolean? =
        connection(pin)?.getCursorCapsMode(TextUtils.CAP_MODE_SENTENCES)?.let { it != 0 }

    override fun readSurrounding(pin: Pin, before: Int, after: Int): Surrounding? {
        val window = connection(pin)?.getSurroundingText(before, after, 0) ?: return null
        val text = window.text.toString()
        val start = minOf(window.selectionStart, window.selectionEnd)
        val end = maxOf(window.selectionStart, window.selectionEnd)
        if (start < 0 || end > text.length) return null      // another app's answer: bad indexes read as unreadable
        return Surrounding(text.substring(0, start), text.substring(end), window.offset)
    }

    override fun readNodeText(): String? {
        val node = service?.focusedEditable() ?: return null
        if (!node.refresh()) return null                     // the node cache can still hold the text from before the write
        return if (node.isShowingHintText) "" else node.text?.toString()
    }

    override fun pressEnter(pin: Pin): Boolean {
        val connection = connection(pin) ?: return false
        // Telegram types a new line on Enter (unless its Send by Enter is on) and sends on Ctrl+Enter: there Enter
        // means send, so it gets Ctrl. Every other app gets the plain key.
        val ctrl = if (sendsOnCtrlEnter(pin.packageName)) android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON else 0
        val now = android.os.SystemClock.uptimeMillis()
        fun key(action: Int, code: Int, meta: Int) =
            connection.sendKeyEvent(android.view.KeyEvent(now, now, action, code, 0, meta))
        if (ctrl != 0) key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_CTRL_LEFT, ctrl)
        key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, ctrl)
        key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER, ctrl)
        if (ctrl != 0) key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_CTRL_LEFT, 0)
        return true
    }

    /** Apps whose Enter is a new line and whose Ctrl+Enter sends: Telegram and its forks (Telegram X, Nekogram...). */
    private fun sendsOnCtrlEnter(pkg: String) =
        pkg.startsWith("org.telegram.") || pkg.startsWith("org.thunderdog.challegram") || "telegram" in pkg || "nekogram" in pkg

    override fun pressSend(app: String?): Boolean {
        val current = editor?.snapshot?.packageName ?: focusedFieldPackage() ?: return false
        val label = SEND_BUTTONS[current] ?: return false
        if (app != null && app != current) return false
        // The button can come a moment after the text does. With an empty box, or while the app answers, there is none.
        var button: AccessibilityNodeInfo? = null
        waitUntil(700) { button = sendButton(current, label); button != null }
        val sent = button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        android.util.Log.i("Lipi", "send_button found=${button != null} pressed=$sent")
        return sent
    }

    /** The enabled button of [app] labelled [label]: the label can sit on an icon inside it. */
    private fun sendButton(app: String, label: String): AccessibilityNodeInfo? {
        val root = service?.rootInActiveWindow?.takeIf { it.packageName?.toString() == app } ?: return null
        // Walked by hand, as Compose answers no search by text; last children first, as the message box ends the screen.
        val stack = ArrayDeque(listOf(root))
        var seen = 0
        while (stack.isNotEmpty() && seen++ < MAX_NODES) {
            val node = stack.removeLast()
            if (!node.isVisibleToUser) continue
            if (node.contentDescription?.toString().equals(label, ignoreCase = true)) {
                return generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }?.takeIf { it.isEnabled }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(stack::addLast)
        }
        return null
    }

    // With the keyboard closed an app often gives no input session, yet its field keeps input focus: these reach it
    // through the node, as Insert here's paste does.
    override fun focusedFieldPackage(): String? = service?.focusedEditable()?.packageName?.toString()

    override fun focusFieldOnScreen(app: String?): Boolean {
        val service = service ?: return false
        // A field has focus, or a host view (a web page, Compose) holds the session of one it doesn't name.
        if (service.focusedEditable() != null || inputType() != 0) return false
        val root = service.rootInActiveWindow ?: return false
        if (app != null && root.packageName?.toString() != app) return false
        val nodes = fieldsUnder(root)
        val last = service.lastFocus?.node
        val picked = FieldPicker.pick(nodes.map { node ->
            val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
            FieldPicker.Field(node.inputType, node.isPassword, bounds.bottom, lastUsed = node == last)
        })
        android.util.Log.i("Lipi", "find_field fields=${nodes.size} picked=${picked != null}")
        val node = nodes[picked ?: return false]
        // Focus alone leaves the keyboard down; a field that won't take it that way gets a tap.
        val focused = listOf(AccessibilityNodeInfo.ACTION_FOCUS, AccessibilityNodeInfo.ACTION_CLICK).any { action ->
            node.performAction(action) && waitUntil(500) { service.focusedEditable() != null || inputType() != 0 }
        }
        if (!focused) return false
        val length = if (node.refresh() && !node.isShowingHintText) node.text?.length ?: 0 else 0
        // A field not used before opens with its cursor at the start: the words go after what it holds.
        if (length > 0 && node != last) node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, android.os.Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length)
        })
        waitUntil(300) { connected() } // its input session, when the app starts one
        settle()
        return true
    }

    /** Waits for the focus event of a session just started: a pin taken before it is refused once it comes. */
    private fun settle() {
        if (editor?.snapshot == null) return
        waitUntil(300) { service?.lastFocus?.generation == editor?.snapshot?.generation }
    }

    /** The editable fields showing under [root]: only whether a node is one is looked at, never its text. */
    private fun fieldsUnder(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val found = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque(listOf(root))
        var seen = 0
        while (queue.isNotEmpty() && seen++ < MAX_NODES) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            if (node.isEditable) { if (node.isEnabled) found += node } else for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return found
    }

    override fun webField(): Boolean = service?.focusedEditable()?.extras?.containsKey(CHROME_ROLE) == true

    override fun connected(): Boolean = editor?.snapshot?.connection != null

    override fun wakeField(): Boolean {
        val node = service?.focusedEditable() ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return waitUntil(600) { connected() }.also { settle() }.also { android.util.Log.i("Lipi", "wake_field session=$it") }
    }

    private fun waitUntil(ms: Long, condition: () -> Boolean): Boolean {
        val end = android.os.SystemClock.uptimeMillis() + ms
        while (!condition()) {
            if (android.os.SystemClock.uptimeMillis() >= end) return false
            Thread.sleep(25)
        }
        return true
    }

    private companion object {
        const val CHROME_ROLE = "AccessibilityNodeInfo.chromeRole" // Chromium puts it on every node of a page, in WebViews too
        /** Apps where Enter, Shift+Enter and Ctrl+Enter are all a new line, to the label of the button that sends. */
        val SEND_BUTTONS = mapOf(
            "com.openai.chatgpt" to "Send Message",
            "com.google.android.googlequicksearchbox" to "Send", // Gemini, which runs in the Google app
        )
        const val MAX_NODES = 3_000 // a long web page: its fields past this are not found
    }

    override fun nodeSurrounding(): Surrounding? {
        val node = service?.focusedEditable()?.takeIf { it.refresh() } ?: return null
        val text = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val (from, to) = cursorOf(node, text)
        return Surrounding(text.substring(0, from), text.substring(to), from)
    }

    override fun setTextAtCursor(text: String): Boolean {
        val node = service?.focusedEditable()?.takeIf { it.refresh() } ?: return false
        if (FieldKind.isPassword(node.inputType, node.isPassword)) return false
        val old = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val (from, to) = cursorOf(node, old)
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, old.substring(0, from) + text + old.substring(to))
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        val end = from + text.length
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, android.os.Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, end)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        })
        return true
    }

    /** The node's selection, kept inside [text]; the end of the text when the node reports none. */
    private fun cursorOf(node: AccessibilityNodeInfo, text: String): Pair<Int, Int> {
        val a = node.textSelectionStart
        val b = node.textSelectionEnd
        if (a < 0 || b < 0) return text.length to text.length
        return minOf(a, b).coerceIn(0, text.length) to maxOf(a, b).coerceIn(0, text.length)
    }

    override fun imeEnter(): Boolean = service?.focusedEditable()
        ?.takeIf { !it.isPassword }
        ?.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true

    override fun deleteWord(pin: Pin): Boolean {
        val connection = connection(pin) ?: return false
        val before = readSurrounding(pin, 64, 0)?.before
        val length = before?.let { pe.boniface.lipi.core.text.WordDelete.lengthOfLastWord(it) } ?: 0
        if (length > 0) {
            connection.deleteSurroundingText(length, 0)
            return true
        }
        // The field tells nothing of its text (a terminal, a web editor): the editor's own word delete, Ctrl+Backspace.
        val time = android.os.SystemClock.uptimeMillis()
        val ctrl = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
        for (action in intArrayOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
            connection.sendKeyEvent(android.view.KeyEvent(time, time, action, android.view.KeyEvent.KEYCODE_DEL, 0, ctrl))
        }
        return true
    }

    override fun commit(pin: Pin, text: String): Boolean {
        val connection = connection(pin) ?: return false
        connection.commitText(text, 1, null)
        return true
    }

    /**
     * The pinned field's own connection from one read of the snapshot, or null once that session ended. If focus moves
     * after this read, the app has deactivated the connection, so a write through it lands nowhere, not in the new field.
     * For a write, the node check is the last step before it, on the thread that sends it.
     */
    private fun connection(pin: Pin) =
        editor?.snapshot?.takeIf { it.generation == pin.generation && sameNode(pin) }?.connection

    /**
     * No focus event of [pin]'s session named another node. A view with several text nodes can move its one connection
     * to another of them, a password node too, and keep the session, so the generation alone cannot tell. A pin that
     * names no node holds only until its session's first focus event.
     */
    private fun sameNode(pin: Pin): Boolean {
        val focus = service?.lastFocus?.takeIf { it.generation == pin.generation } ?: return true
        return focus.windowId == pin.windowId && focus.nodeKey == pin.nodeKey
    }

    override suspend fun awaitSelectionChange(timeoutMs: Long): Boolean {
        val editor = editor ?: return false
        val changed = CompletableDeferred<Unit>()
        val callback: () -> Unit = { changed.complete(Unit) }
        // Armed after the commit: an update that arrives before this line only costs the full wait.
        editor.onSelectionChanged = callback
        try {
            return withTimeoutOrNull(timeoutMs) { changed.await() } != null
        } finally {
            if (editor.onSelectionChanged === callback) editor.onSelectionChanged = null   // leave a newer wait armed
        }
    }

    override fun copyToClipboard(text: String): Boolean {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(null, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
        // Android 10+ lets an app without window focus write the clipboard but not read it (the bubble never takes
        // focus), and the read then returns null. Only a clip that reads back different is a failure.
        val readBack = clipboard.primaryClip ?: return true
        return readBack.getItemAt(0).text?.toString() == text
    }

    // Checked on the node that gets the paste: focus can reach a password field after Insert here's own check.
    override fun paste(): Boolean {
        val node = service?.focusedEditable() ?: return false
        return !FieldKind.isPassword(node.inputType, node.isPassword) && node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }
}

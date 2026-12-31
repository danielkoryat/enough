package com.dk.enough

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.delay
import java.util.Date

sealed interface Cover {
    data class Pause(val group: Group, val label: String, val seconds: Int, val stat: DayStat, val limitMin: Int, val seen: Seen) : Cover
    data class Blocked(
        val group: Group, val label: String, val reason: Reason, val until: Long,
        val canExtend: Boolean, val why: String, val alternatives: List<String>,
        /** The name of an app that can be opened when needed, and the minutes used that way today in its group. */
        val need: String? = null, val neededMin: Long = 0,
        val seen: Seen,
    ) : Cover
}

/** Lets Compose run in a window that no activity owns. */
private class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    fun start() { saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
    fun stop() { registry.currentState = Lifecycle.State.DESTROYED }
}

class Overlay(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val audio = service.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener { }.build()
    private val handler = Handler(Looper.getMainLooper())
    private var cover by mutableStateOf<Cover?>(null)
    private var onLeave: () -> Unit = {}
    private var onGo: () -> Unit = {}
    private var onNeed: (Int) -> Unit = {}
    private var close: (() -> Unit)? = null
    val showing get() = close != null

    fun show(next: Cover, onLeave: () -> Unit, onNeed: (Int) -> Unit = {}, onGo: () -> Unit) {
        this.onLeave = onLeave
        this.onGo = onGo
        this.onNeed = onNeed
        cover = next
        if (showing) return
        Log.d("Enough", "cover")
        audio.requestAudioFocus(focus) // Pauses the video behind the cover.
        close = addWindow(
            LayoutParams(-1, -1, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
                // Cover the status bar, navigation bar and camera cutout as well.
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
            }
        ) {
            when (val c = cover) {
                is Cover.Pause -> PauseScreen(c, { this.onLeave() }, { this.onGo() })
                is Cover.Blocked -> BlockedScreen(c, { this.onLeave() }, { this.onNeed(it) }, { this.onGo() })
                null -> {}
            }
        }
    }

    fun hide() {
        val c = close ?: return
        close = null
        c()
        audio.abandonAudioFocusRequest(focus)
    }

    /** A small heads-up that does not take touches. */
    fun notice(text: String) {
        val remove = addWindow(
            LayoutParams(-2, -2, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT)
                .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 96 }
        ) {
            Text(
                text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.background(Cv.bg, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        handler.postDelayed(remove, 5000)
    }

    private fun addWindow(params: LayoutParams, content: @Composable () -> Unit): () -> Unit {
        val owner = OverlayOwner().apply { start() }
        val root = object : FrameLayout(service) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
                if (e.action == KeyEvent.ACTION_UP) onLeave()
                return true
            }
        }
        root.setViewTreeLifecycleOwner(owner)
        root.setViewTreeSavedStateRegistryOwner(owner)
        root.addView(ComposeView(service).apply { setContent { EnoughTheme { content() } } })
        wm.addView(root, params)
        var open = true
        return {
            if (open) {
                open = false
                root.visibility = View.GONE
                wm.removeViewImmediate(root)
                owner.stop()
            }
        }
    }
}

/** Cover colors: the same calm dark green in light and dark mode. */
private object Cv {
    val bg = Color(0xFF0E2A23)
    val soft = Color(0xFF1B4438)
    val text = Color(0xFFF1F7F4)
    val dim = Color(0xFFB4CCC3)
    val accent = Color(0xFF7FDCBC)
}

@Composable
private fun CoverFrame(bottom: @Composable ColumnScope.() -> Unit, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Cv.bg).padding(start = 28.dp, end = 28.dp, top = 64.dp, bottom = 56.dp)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, content = body,
        )
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally, bottom)
    }
}

@Composable
private fun MainButton(text: String, onClick: () -> Unit) = Button(
    onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp),
    colors = ButtonDefaults.buttonColors(containerColor = Cv.accent, contentColor = Color(0xFF062019)),
) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }

/** Counts down in seconds, restarting whenever [key] changes. */
@Composable
private fun countdown(key: Any?, seconds: Int): Int {
    var left by remember(key) { mutableIntStateOf(seconds) }
    LaunchedEffect(key) { while (left > 0) { delay(1000); left-- } }
    return left
}

/** Today's opens and time for this app, and the time of its whole group. */
@Composable
private fun Facts(x: Seen, g: Group) {
    Column(Modifier.fillMaxWidth().background(Cv.soft, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
        listOf("${x.name} opened" to x.opened, "Time on ${x.name}" to minutes(x.ms), "Time on all ${g.name}" to minutes(x.groupMs)).forEach { (what, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(what, Modifier.weight(1f), color = Cv.dim, fontSize = 16.sp)
                Text(value, Modifier.padding(start = 12.dp), color = Cv.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    val old = x.otherAt != null && System.currentTimeMillis() - x.otherAt > 10 * MIN
    Text(if (x.otherAt == null) "Today" else "Today, phone and PC together" + if (old) ". PC heard ${ago(x.otherAt)}" else "",
        Modifier.padding(top = 8.dp), color = Cv.dim, fontSize = 14.sp, textAlign = TextAlign.Center)
}

@Composable
private fun PauseScreen(c: Cover.Pause, onLeave: () -> Unit, onGo: () -> Unit) {
    val left = countdown(c.group.id, c.seconds)
    CoverFrame(bottom = {
        MainButton("Not now", onLeave)
        TextButton(onGo, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = left == 0,
            colors = ButtonDefaults.textButtonColors(contentColor = Cv.text, disabledContentColor = Cv.dim)) {
            Text(if (left > 0) "Open ${c.label} in $left" else "Open ${c.label}", fontSize = 16.sp)
        }
    }) {
        val breath by rememberInfiniteTransition(label = "breath").animateFloat(
            0.62f, 1f, infiniteRepeatable(tween(3000, easing = EaseInOutSine), RepeatMode.Reverse), label = "size")
        Box(Modifier.size(200.dp), Alignment.Center) {
            Box(Modifier.size(200.dp).scale(breath).background(Cv.soft, CircleShape))
            Box(Modifier.size(96.dp).background(Cv.accent, CircleShape))
        }
        Spacer(Modifier.height(40.dp))
        Text("What did you come for?", color = Cv.text, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Facts(c.seen, c.group)
        // Each device has its own limit.
        if (c.limitMin > 0) Text("${minutes(c.limitMin * MIN - c.stat.usedMs)} left for ${c.group.name}" + if (c.seen.otherAt != null) " on this phone" else "",
            Modifier.padding(top = 12.dp), color = Cv.dim, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BlockedScreen(c: Cover.Blocked, onLeave: () -> Unit, onNeed: (Int) -> Unit, onGo: () -> Unit) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }
    var asking by remember(c.group.id, c.reason) { mutableStateOf(false) }
    val at = DateFormat.getTimeFormat(context).format(Date(c.until))

    CoverFrame(bottom = {
        MainButton("Close ${c.label}", onLeave)
        if (c.need != null) {
            Text("I need ${c.need} for", Modifier.padding(top = 12.dp), color = Cv.text, fontSize = 16.sp)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Engine.NEED_MIN.forEach { m ->
                    Button({ onNeed(m) }, Modifier.weight(1f).heightIn(min = 52.dp), contentPadding = PaddingValues(4.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Cv.soft, contentColor = Cv.text)) { Text("$m min", fontSize = 16.sp) }
                }
            }
            Text("Only ${c.need} opens." + if (c.neededMin > 0) " ${minutes(c.neededMin * MIN)} so far today." else "", color = Cv.dim, fontSize = 13.sp)
        } else if (c.canExtend) {
            val wait = if (asking) countdown("extend", 30) else 30
            TextButton({ if (!asking) asking = true else onGo() }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = !asking || wait == 0,
                colors = ButtonDefaults.textButtonColors(contentColor = Cv.dim, disabledContentColor = Cv.dim)) {
                Text(when {
                    !asking -> "I need ${Engine.EXTENSION_MIN} more minutes"
                    wait > 0 -> "${Engine.EXTENSION_MIN} more minutes, ready in $wait"
                    else -> "Take ${Engine.EXTENSION_MIN} minutes"
                }, fontSize = 15.sp)
            }
            if (c.group.strictness == Strictness.FIRM) Text("Once a day", color = Cv.dim, fontSize = 13.sp)
        }
    }) {
        val title = when (c.reason) {
            Reason.BREAK -> "Time for a break"
            Reason.DAILY -> "That's enough ${c.group.name} for today"
            Reason.QUIET -> "${c.group.name} is off right now"
            Reason.ALWAYS -> "${c.label} is blocked"
            Reason.FOCUS -> "You are in a focus session"
        }
        Text(title, color = Cv.text, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        if (c.reason == Reason.BREAK) {
            val s = ((c.until - now + 999) / 1000).coerceAtLeast(0)
            Text("%d:%02d".format(s / 60, s % 60), color = Cv.accent, fontSize = 64.sp, fontWeight = FontWeight.Light,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
            Text("You used ${c.group.name} for ${if (c.group.straightMin == 1) "a minute" else "${c.group.straightMin} minutes"} straight.", color = Cv.dim, fontSize = 16.sp, textAlign = TextAlign.Center)
        } else if (c.reason != Reason.ALWAYS) {
            Text("Back at $at", color = Cv.accent, fontSize = 22.sp)
        }
        Spacer(Modifier.height(24.dp))
        Facts(c.seen, c.group)
        if (c.why.isNotBlank()) {
            Spacer(Modifier.height(24.dp))
            Text("You wanted this for: ${c.why}", color = Cv.text, fontSize = 17.sp, textAlign = TextAlign.Center)
        }
        if (c.alternatives.isNotEmpty()) {
            Spacer(Modifier.height(24.dp))
            Text("Instead, you could", color = Cv.dim, fontSize = 15.sp)
            c.alternatives.forEach {
                Text(it, color = Cv.text, fontSize = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
            }
        }
    }
}

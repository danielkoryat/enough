package com.dk.enough

import android.app.Application
import android.content.Context
import android.icu.util.Calendar
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.time.ZoneId
import java.util.concurrent.Executors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Link.follow(this)
    }
}

/** The one copy of the app's state. The service and the screens share it, on the main thread. */
object Store {
    private lateinit var file: AtomicFile
    private val io = Executors.newSingleThreadExecutor()
    private val flow = MutableStateFlow(State())
    private var savedAt = 0L
    val state: StateFlow<State> = flow
    val now get() = flow.value

    fun init(context: Context) {
        file = AtomicFile(File(context.filesDir, "state.json"))
        if (!file.baseFile.exists()) return
        try {
            flow.value = State.decode(String(file.readFully()))
        } catch (e: Exception) {
            // Keep the unreadable file for diagnosis instead of overwriting it.
            Log.e("Enough", "state.json could not be read", e)
            file.baseFile.copyTo(File(context.filesDir, "state.bad.json"), overwrite = true)
        }
    }

    fun update(f: (State) -> State) {
        flow.value = f(flow.value)
        save()
    }

    /** For the once-a-second counter: written to disk every 10 seconds. */
    fun updateOften(f: (State) -> State) {
        flow.value = f(flow.value)
        if (SystemClock.elapsedRealtime() - savedAt > 10_000) save()
    }

    fun save() {
        savedAt = SystemClock.elapsedRealtime()
        val snapshot = flow.value
        io.execute {
            val out = file.startWrite()
            try {
                out.write(snapshot.encode().toByteArray())
                file.finishWrite(out)
            } catch (e: Exception) {
                Log.e("Enough", "saving failed", e)
                file.failWrite(out)
            }
        }
    }

    fun today() = Engine.day(System.currentTimeMillis(), ZoneId.systemDefault())

    /** Weekend days follow the phone's region (Friday-Saturday in Israel, for example). */
    fun isWeekend(): Boolean = Calendar.getInstance().run {
        timeInMillis -= Engine.DAY_START_HOUR * 60 * MIN
        isWeekend
    }

    /** Saves a group. Returns false if the change was looser and has to wait until tomorrow. */
    fun saveGroup(edited: Group): Boolean {
        val t = System.currentTimeMillis()
        val old = now.groups.find { it.id == edited.id }
        if (old == null) {
            update { it.copy(groups = it.groups + edited.copy(createdAt = t)) }
            return true
        }
        val g = if (old.dailyMin != edited.dailyMin) edited.copy(limitChangedDay = today()) else edited
        if (Engine.mustWait(old, g, t)) {
            update { it.copy(pending = it.pending + (g.id to Pending(today() + 1, g))) }
            return false
        }
        update { s -> s.copy(groups = s.groups.map { if (it.id == g.id) g else it }, pending = s.pending - g.id) }
        return true
    }

    /** Extra time taken earlier ends when a session starts. */
    fun startFocus(minutes: Int) = update { s ->
        s.copy(focusUntil = System.currentTimeMillis() + minutes * MIN, runtime = s.runtime.mapValues { it.value.copy(passUntil = 0) })
    }

    fun endFocus() = update { it.copy(focusUntil = 0) }

    fun deleteGroup(id: String): Boolean {
        val old = now.groups.find { it.id == id } ?: return true
        if (Engine.mustWait(old, null, System.currentTimeMillis())) {
            update { it.copy(pending = it.pending + (id to Pending(today() + 1, null))) }
            return false
        }
        update { s -> s.copy(groups = s.groups.filter { it.id != id }, pending = s.pending - id) }
        return true
    }
}

package com.xnotes.platform

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** A thing to study, optionally tied to the note that covers it. */
data class StudyTask(
    val id: String,
    val title: String,
    val isCompleted: Boolean,
    val linkedNoteId: String? = null,
)

/** One finished stretch of study, kept as history. */
data class StudySession(
    val id: String,
    val date: Long,
    val durationMinutes: Int,
    val mode: String,
)

/** How long a pomodoro runs and how long its break is. */
data class TimerConfig(
    val focusMinutes: Int = 25,
    val breakMinutes: Int = 5,
)

/**
 * The Study Flow, kept beside the app's other config files as
 * `filesDir/config/study_flow.json`: the task list, the sessions already finished, and the
 * timer's settings. It never touches a note bundle; a task's [StudyTask.linkedNoteId] is the
 * document's storage key, not its path.
 *
 * The running timer lives here too, in Compose state, so the backstage screen and the editor's
 * floating sheet count down **one** session rather than one each. Time is read from
 * [SystemClock.elapsedRealtime]; a tick is only a redraw, so the countdown cannot drift with the
 * frame rate and pausing/backgrounding the app does not lose seconds.
 */
class StudyFlowStore(private val store: JsonStore) {

    enum class Mode(val wire: String) { POMODORO("pomodoro"), FREE("free") }

    enum class Phase { FOCUS, BREAK }

    val tasks = mutableStateListOf<StudyTask>()
    val sessions = mutableStateListOf<StudySession>()

    var config by mutableStateOf(TimerConfig())
        private set
    var mode by mutableStateOf(Mode.POMODORO)
        private set
    var phase by mutableStateOf(Phase.FOCUS)
        private set

    var running by mutableStateOf(false)
        private set
    var remainingMs by mutableStateOf(0L)
        private set

    /** When the running stretch ends, on the elapsed-realtime clock. */
    private var endsAt = 0L

    init {
        load()
        remainingMs = phaseLengthMs()
    }

    // --- timer ---

    fun start() {
        if (running) return
        if (remainingMs <= 0L) remainingMs = phaseLengthMs()
        endsAt = SystemClock.elapsedRealtime() + remainingMs
        running = true
    }

    fun pause() {
        if (!running) return
        remainingMs = (endsAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        running = false
    }

    fun reset() {
        running = false
        phase = Phase.FOCUS
        remainingMs = phaseLengthMs()
    }

    fun selectMode(next: Mode) {
        if (next == mode) return
        mode = next
        reset()
        save()
    }

    /** A new pomodoro/break length, in minutes; the timer restarts at the new focus length. */
    fun setConfig(focusMinutes: Int, breakMinutes: Int) {
        val next = TimerConfig(focusMinutes.coerceIn(1, 180), breakMinutes.coerceIn(1, 60))
        if (next == config) return
        config = next
        reset()
        save()
    }

    /**
     * Recomputes the countdown; the UI calls this about four times a second while [running].
     * A pomodoro hands over to its break (and back) and records the focus stretch it finished; a
     * free run records its minutes and stops.
     */
    fun tick() {
        if (!running) return
        val left = endsAt - SystemClock.elapsedRealtime()
        if (left > 0L) {
            remainingMs = left
            return
        }
        running = false
        if (mode == Mode.FREE) {
            recordSession(config.focusMinutes, Mode.FREE.wire)
            phase = Phase.FOCUS
        } else if (phase == Phase.FOCUS) {
            recordSession(config.focusMinutes, Mode.POMODORO.wire)
            phase = Phase.BREAK
        } else {
            phase = Phase.FOCUS
        }
        remainingMs = phaseLengthMs()
    }

    /** How long the current phase lasts, from the settings. */
    fun phaseLengthMs(): Long {
        val minutes = if (mode == Mode.POMODORO && phase == Phase.BREAK) config.breakMinutes else config.focusMinutes
        return minutes * 60_000L
    }

    // --- tasks ---

    fun addTask(title: String, linkedNoteId: String? = null) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        tasks.add(StudyTask(UUID.randomUUID().toString(), clean, isCompleted = false, linkedNoteId = linkedNoteId))
        save()
    }

    fun setTaskCompleted(id: String, completed: Boolean) {
        val at = tasks.indexOfFirst { it.id == id }
        if (at < 0 || tasks[at].isCompleted == completed) return
        tasks[at] = tasks[at].copy(isCompleted = completed)
        save()
    }

    fun removeTask(id: String) {
        if (!tasks.removeAll { it.id == id }) return
        save()
    }

    /** Minutes studied today, for the header. */
    fun todayMinutes(): Int {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        return sessions.sumOf { session ->
            if (Instant.ofEpochMilli(session.date).atZone(zone).toLocalDate() == today) session.durationMinutes else 0
        }
    }

    private fun recordSession(minutes: Int, mode: String) {
        sessions.add(0, StudySession(UUID.randomUUID().toString(), System.currentTimeMillis(), minutes, mode))
        while (sessions.size > MAX_SESSIONS) sessions.removeAt(sessions.lastIndex)
        save()
    }

    // --- persistence ---

    private fun load() {
        val root = store.read()
        val timer = root.optJSONObject(KEY_TIMER)
        if (timer != null) {
            config = TimerConfig(
                focusMinutes = timer.optInt("focus", 25).coerceIn(1, 180),
                breakMinutes = timer.optInt("break", 5).coerceIn(1, 60),
            )
            mode = if (timer.optString("mode", "") == Mode.FREE.wire) Mode.FREE else Mode.POMODORO
        }
        val taskArray = root.optJSONArray(KEY_TASKS)
        if (taskArray != null) {
            for (i in 0 until taskArray.length()) {
                val j = taskArray.optJSONObject(i) ?: continue
                val title = j.optString("title", "").takeIf { it.isNotBlank() } ?: continue
                tasks.add(
                    StudyTask(
                        id = j.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                        title = title,
                        isCompleted = j.optBoolean("done", false),
                        linkedNoteId = j.optString("note", "").takeIf { it.isNotBlank() },
                    ),
                )
            }
        }
        val sessionArray = root.optJSONArray(KEY_SESSIONS)
        if (sessionArray != null) {
            for (i in sessionArray.length() - 1 downTo 0) {
                val j = sessionArray.optJSONObject(i) ?: continue
                sessions.add(
                    StudySession(
                        id = j.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                        date = j.optLong("date", 0L),
                        durationMinutes = j.optInt("minutes", 0).coerceAtLeast(0),
                        mode = j.optString("mode", Mode.POMODORO.wire),
                    ),
                )
            }
        }
    }

    private fun save() {
        val taskArray = JSONArray()
        for (task in tasks) {
            taskArray.put(
                JSONObject()
                    .put("id", task.id)
                    .put("title", task.title)
                    .put("done", task.isCompleted)
                    .put("note", task.linkedNoteId ?: ""),
            )
        }
        val sessionArray = JSONArray()
        for (session in sessions) {
            sessionArray.put(
                JSONObject()
                    .put("id", session.id)
                    .put("date", session.date)
                    .put("minutes", session.durationMinutes)
                    .put("mode", session.mode),
            )
        }
        store.write(
            JSONObject()
                .put("format", FORMAT)
                .put(KEY_TASKS, taskArray)
                .put(KEY_SESSIONS, sessionArray)
                .put(
                    KEY_TIMER,
                    JSONObject()
                        .put("focus", config.focusMinutes)
                        .put("break", config.breakMinutes)
                        .put("mode", mode.wire),
                ),
        )
    }

    private companion object {
        const val FORMAT = 1
        const val KEY_TASKS = "tasks"
        const val KEY_SESSIONS = "sessions"
        const val KEY_TIMER = "timer"
        const val MAX_SESSIONS = 500
    }
}

package com.xnotes.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.xnotes.R
import com.xnotes.platform.addStudySessionToCalendar
import com.xnotes.platform.FlashcardStore
import com.xnotes.platform.StudyFlowStore
import com.xnotes.platform.StudySession
import com.xnotes.platform.StudyTask
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Study Flow: a pomodoro-or-free timer over the task list, as a page beside Home in the backstage.
 * The timer itself belongs to [StudyFlowStore], shared with the editor's floating sheet, so leaving
 * this page (or opening a note) never stops or restarts a running session.
 */
@Composable
internal fun StudyFlowScreen(
    study: StudyFlowStore,
    flashcards: FlashcardStore,
    onBackToHome: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
) {
    val palette = LocalPalette.current
    val cards = panelColors()
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var reviewing by remember { mutableStateOf(false) }
    val pending = study.tasks.count { !it.isCompleted }
    // The daily reminder needs POST_NOTIFICATIONS on Android 13+. The timer asks when it starts;
    // a deck user may never start one, so the review asks too, once per screen.
    var askedForNotifications by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    fun openReview() {
        reviewing = true
        if (Build.VERSION.SDK_INT >= 33 && !askedForNotifications &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askedForNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Column(Modifier.fillMaxSize()) {
        KnowledgeTopBar(
            title = stringResource(R.string.study_flow),
            subtitle = StudySummary(study, pending),
            onBack = onBackToHome,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, end = 16.dp, top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PanelCard {
                StudyTimerBlock(study)
            }

            StudyStats(study)

            StudyFlashcardsCard(flashcards) { openReview() }

            Text(
                stringResource(R.string.study_tasks),
                color = palette.text.toComposeColor(),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 2.dp),
            )
            if (study.tasks.isEmpty()) {
                Text(
                    stringResource(R.string.study_no_tasks),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 2.dp).weight(1f),
                )
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .background(cards.card),
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        itemsIndexed(study.tasks, key = { _, task -> task.id }) { index, task ->
                            StudyTaskRow(
                                task,
                                onToggle = { study.setTaskCompleted(task.id, !task.isCompleted) },
                                onDelete = { study.removeTask(task.id) },
                            )
                            if (index != study.tasks.lastIndex) CardDivider(start = 52.dp)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.study_new_task), fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        study.addTask(draft)
                        draft = ""
                    }),
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = {
                        study.addTask(draft)
                        draft = ""
                    },
                    enabled = draft.isNotBlank(),
                ) {
                    Icon(
                        XnotesIcons.plus,
                        stringResource(R.string.study_add_task),
                        tint = palette.accent.toComposeColor(),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
    if (reviewing) FlashcardReviewDialog(flashcards) { reviewing = false }
}

/**
 * The same timer as a small floating sheet over the open note, so a session need not leave the
 * page being studied. Everything lives in the store, so it stays in step with the full page.
 */
@Composable
internal fun StudyTimerDialog(study: StudyFlowStore, onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    val pending = study.tasks.count { !it.isCompleted }
    SheetDialog(title = stringResource(R.string.study_timer), onDismiss = onDismiss) {
        PanelCard(padding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)) {
            StudyTimerBlock(study, compact = true)
        }
        Text(
            StudySummary(study, pending),
            color = palette.textDim.toComposeColor(),
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp),
        )
    }
}

/** "12 min today · 3 tasks left", with the task count in its own plural. */
@Composable
private fun StudySummary(study: StudyFlowStore, pending: Int): String =
    pluralStringResource(R.plurals.study_flow_subtitle, pending, pending, study.todayMinutes())

/** The clock, the mode picker and the transport, shared by the page and the sheet. */
@Composable
private fun StudyTimerBlock(study: StudyFlowStore, compact: Boolean = false) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val free = study.mode == StudyFlowStore.Mode.FREE
    // Ask once per screen for the notification permission Android 13+ requires. A denial must not
    // keep the timer from starting: it still runs, it just cannot tell the user when it ends.
    var askedForNotifications by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    fun startTimer() {
        study.start()
        if (Build.VERSION.SDK_INT >= 33 && !askedForNotifications &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            askedForNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val label = when {
        free -> stringResource(R.string.study_mode_free)
        study.phase == StudyFlowStore.Phase.BREAK -> stringResource(R.string.study_break)
        else -> stringResource(R.string.study_focus)
    }
    val control = if (compact) 48.dp else 60.dp

    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KnowledgeChip(
                stringResource(R.string.study_mode_pomodoro),
                selected = !free,
            ) { study.selectMode(StudyFlowStore.Mode.POMODORO) }
            KnowledgeChip(
                stringResource(R.string.study_mode_free),
                selected = free,
            ) { study.selectMode(StudyFlowStore.Mode.FREE) }
        }
        Text(
            studyClock(study.clockMs(), countUp = free),
            color = palette.text.toComposeColor(),
            fontSize = if (compact) 36.sp else 56.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(label, color = palette.textDim.toComposeColor(), fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
            TimerControl(
                icon = when {
                    !study.running -> XnotesIcons.playFilled
                    free -> XnotesIcons.stopFilled
                    else -> XnotesIcons.pauseFilled
                },
                description = stringResource(
                    when {
                        !study.running -> R.string.study_start
                        free -> R.string.study_stop
                        else -> R.string.study_pause
                    },
                ),
                filled = true,
                size = control,
            ) {
                when {
                    !study.running -> startTimer()
                    free -> study.stopFree()
                    else -> study.pause()
                }
            }
            if (!free) {
                TimerControl(
                    icon = XnotesIcons.restore,
                    description = stringResource(R.string.study_reset),
                    filled = false,
                    size = control,
                ) { study.reset() }
            }
        }
    }
}

/** A round transport button: filled for the main action, raised off the card for the one beside it. */
@Composable
private fun TimerControl(icon: ImageVector, description: String, filled: Boolean, size: Dp, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val raised = panelColors().raised
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (filled) palette.accent.toComposeColor() else raised)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            description,
            tint = (if (filled) palette.onAccent else palette.text).toComposeColor(),
            modifier = Modifier.size(size * 0.4f),
        )
    }
}

/** Current streak over the minutes of the last seven days, as a compact card under the timer. */
@Composable
private fun StudyStats(study: StudyFlowStore) {
    val palette = LocalPalette.current
    val streak = study.currentStreakDays()
    val week = study.last7DaysMinutes()
    val total = study.last7DaysTotalMinutes()
    PanelCard(padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    pluralStringResource(R.plurals.study_streak_days, streak, streak),
                    color = palette.text.toComposeColor(),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(R.string.study_stats_week, total),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 11.sp,
                )
            }
            StudyWeekChart(week, Modifier.width(148.dp).height(54.dp))
        }
    }
}

/** Seven bars, oldest to today; an empty day keeps a thin rest bar so the week stays readable. */
@Composable
private fun StudyWeekChart(minutes: List<Int>, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val bar = palette.accent.toComposeColor()
    val rest = palette.border.toComposeColor()
    val labels = (6 downTo 0).map { offset ->
        LocalDate.now().minusDays(offset.toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault())
    }
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            if (minutes.isEmpty()) return@Canvas
            val max = minutes.maxOrNull()?.coerceAtLeast(1) ?: 1
            val slot = size.width / minutes.size
            val width = slot * 0.55f
            val minHeight = 3.dp.toPx()
            minutes.forEachIndexed { index, value ->
                val height = if (value <= 0) minHeight else (size.height * value / max).coerceAtLeast(minHeight)
                drawRoundRect(
                    color = if (value > 0) bar else rest,
                    topLeft = Offset(index * slot + (slot - width) / 2f, size.height - height),
                    size = Size(width, height),
                    cornerRadius = CornerRadius(width / 2f),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
            labels.forEach { label ->
                Text(
                    label,
                    color = palette.textDim.toComposeColor(),
                    fontSize = 9.sp,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * After a pomodoro focus stretch or a stopped Free run, offers to write the session into the
 * calendar. The write runs off the main thread and the sheet stays until it finishes.
 */
@Composable
internal fun StudyCalendarPrompt(study: StudyFlowStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val permissions = remember {
        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    }

    val write: (StudySession) -> Unit = { finished ->
        if (!saving) {
            saving = true
            scope.launch {
                val title = context.getString(R.string.study_calendar_event_title, finished.durationMinutes)
                val saved = withContext(Dispatchers.IO) {
                    addStudySessionToCalendar(context.applicationContext, title, finished.durationMinutes)
                }
                Toast.makeText(
                    context,
                    if (saved) R.string.study_calendar_saved else R.string.study_calendar_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                saving = false
                study.dismissCalendarPrompt()
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val granted = grants[Manifest.permission.READ_CALENDAR] == true &&
            grants[Manifest.permission.WRITE_CALENDAR] == true
        val pending = study.pendingCalendarSession
        if (granted) {
            if (pending != null) write(pending)
        } else if (pending != null) {
            Toast.makeText(context, R.string.study_calendar_denied, Toast.LENGTH_SHORT).show()
            study.dismissCalendarPrompt()
        }
    }

    val session = study.pendingCalendarSession ?: return

    SheetDialog(
        title = stringResource(R.string.study_calendar_title),
        text = stringResource(R.string.study_calendar_prompt, session.durationMinutes),
        onDismiss = { if (!saving) study.dismissCalendarPrompt() },
        foot = {
            DialogButtons {
                DialogButton(stringResource(R.string.study_calendar_no), enabled = !saving) {
                    study.dismissCalendarPrompt()
                }
                DialogButton(
                    stringResource(R.string.study_calendar_yes),
                    kind = ButtonKind.CONFIRM,
                    enabled = !saving,
                ) {
                    val granted = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                    if (granted) write(session) else launcher.launch(permissions)
                }
            }
        },
    )
}

/** One row of the task card: the whole row ticks it, and only the delete button removes it. */
@Composable
private fun StudyTaskRow(task: StudyTask, onToggle: () -> Unit, onDelete: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = task.isCompleted, onCheckedChange = { onToggle() })
        Text(
            task.title,
            color = (if (task.isCompleted) palette.textDim else palette.text).toComposeColor(),
            fontSize = 14.sp,
            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
            Icon(
                XnotesIcons.close,
                stringResource(R.string.study_delete_task),
                tint = palette.textDim.toComposeColor(),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/** Minutes and seconds on the clock: rounded up on the countdown, floored on the Free count-up. */
private fun studyClock(ms: Long, countUp: Boolean): String {
    val safe = ms.coerceAtLeast(0L)
    val total = if (countUp) safe / 1000L else (safe + 999L) / 1000L
    return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
}

package com.xnotes.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.platform.StudyFlowStore
import com.xnotes.platform.StudyTask
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import java.util.Locale
import kotlinx.coroutines.delay

/** How often a running timer recomputes its countdown; the store reads the wall clock, so this is only a redraw rate. */
private const val TICK_MS = 250L

/**
 * Study Flow: a pomodoro-or-free timer over the task list, as a page beside Home in the backstage.
 * The timer itself belongs to [StudyFlowStore], shared with the editor's floating sheet, so leaving
 * this page (or opening a note) never stops or restarts a running session.
 */
@Composable
internal fun StudyFlowScreen(
    study: StudyFlowStore,
    onBackToHome: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
) {
    val palette = LocalPalette.current
    var draft by remember { mutableStateOf("") }
    TimerTicker(study)
    val pending = study.tasks.count { !it.isCompleted }

    Column(Modifier.fillMaxSize()) {
        KnowledgeTopBar(
            title = stringResource(R.string.study_flow),
            subtitle = stringResource(R.string.study_flow_subtitle, study.todayMinutes(), pending),
            onBack = onBackToHome,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
        )
        Column(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.large)
                    .background(palette.surfaceHi.toComposeColor())
                    .padding(vertical = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                StudyTimerBlock(study)
            }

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
                LazyColumn(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    items(study.tasks, key = { it.id }) { task ->
                        StudyTaskRow(
                            task,
                            onToggle = { study.setTaskCompleted(task.id, !task.isCompleted) },
                            onDelete = { study.removeTask(task.id) },
                        )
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
}

/**
 * The same timer as a small floating sheet over the open note, so a session need not leave the
 * page being studied. Everything lives in the store, so it stays in step with the full page.
 */
@Composable
internal fun StudyTimerDialog(study: StudyFlowStore, onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    TimerTicker(study)
    val pending = study.tasks.count { !it.isCompleted }
    SheetDialog(title = stringResource(R.string.study_timer), onDismiss = onDismiss, width = 320.dp, gap = 10.dp) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(palette.surfaceHi.toComposeColor())
                .padding(vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            StudyTimerBlock(study, compact = true)
        }
        Text(
            stringResource(R.string.study_flow_subtitle, study.todayMinutes(), pending),
            color = palette.textDim.toComposeColor(),
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp),
        )
    }
}

/** A redraw loop while the timer runs; idle it costs nothing, since no tick is scheduled. */
@Composable
private fun TimerTicker(study: StudyFlowStore) {
    LaunchedEffect(study.running) {
        while (study.running) {
            study.tick()
            delay(TICK_MS)
        }
    }
}

/** The clock, the mode picker and the transport, shared by the page and the sheet. */
@Composable
private fun StudyTimerBlock(study: StudyFlowStore, compact: Boolean = false) {
    val palette = LocalPalette.current
    val label = when {
        study.mode == StudyFlowStore.Mode.FREE -> stringResource(R.string.study_mode_free)
        study.phase == StudyFlowStore.Phase.BREAK -> stringResource(R.string.study_break)
        else -> stringResource(R.string.study_focus)
    }
    val control = if (compact) 48.dp else 60.dp

    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KnowledgeChip(
                stringResource(R.string.study_mode_pomodoro),
                selected = study.mode == StudyFlowStore.Mode.POMODORO,
            ) { study.setMode(StudyFlowStore.Mode.POMODORO) }
            KnowledgeChip(
                stringResource(R.string.study_mode_free),
                selected = study.mode == StudyFlowStore.Mode.FREE,
            ) { study.setMode(StudyFlowStore.Mode.FREE) }
        }
        Text(
            studyClock(study.remainingMs),
            color = palette.text.toComposeColor(),
            fontSize = if (compact) 40.sp else 60.sp,
            fontWeight = FontWeight.Light,
        )
        Text(label, color = palette.textDim.toComposeColor(), fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
            TimerControl(
                icon = if (study.running) XnotesIcons.pause else XnotesIcons.play,
                description = stringResource(if (study.running) R.string.study_pause else R.string.study_start),
                filled = true,
                size = control,
            ) { if (study.running) study.pause() else study.start() }
            TimerControl(
                icon = XnotesIcons.restore,
                description = stringResource(R.string.study_reset),
                filled = false,
                size = control,
            ) { study.reset() }
        }
    }
}

/** A round transport button: filled for the main action, a card for the one beside it. */
@Composable
private fun TimerControl(icon: ImageVector, description: String, filled: Boolean, size: Dp, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background((if (filled) palette.accent else palette.bg).toComposeColor())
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

@Composable
private fun StudyTaskRow(task: StudyTask, onToggle: () -> Unit, onDelete: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(palette.surfaceHi.toComposeColor())
            .padding(start = 2.dp, end = 2.dp),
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

/** Minutes and seconds left on the current phase; rounded up so a fresh 25:00 never flips to 24:59 at once. */
private fun studyClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) + 999L) / 1000L
    return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
}

package com.xnotes.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.platform.Flashcard
import com.xnotes.platform.FlashcardGrade
import com.xnotes.platform.FlashcardSeed
import com.xnotes.platform.FlashcardStore
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The "Create flashcard" dialog opened from a selection: the question is typed here, the answer is
 * already the selection (a text box's words, or the ink encoded to PNG off the main thread).
 */
@Composable
internal fun FlashcardCreateDialog(store: FlashcardStore, seed: FlashcardSeed, onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    var question by remember(seed) { mutableStateOf("") }
    var answer by remember(seed) { mutableStateOf(seed.answerText.orEmpty()) }
    val hasInk = seed.answerImage != null
    val canSave = question.isNotBlank() && (answer.isNotBlank() || hasInk)
    val save = {
        if (canSave) {
            store.add(question, answer, seed.answerImage, seed.noteTitle)
            onDismiss()
        }
    }

    SheetDialog(
        title = stringResource(R.string.flashcard_new),
        onDismiss = onDismiss,
        text = if (hasInk) stringResource(R.string.flashcard_ink_answer) else null,
        foot = {
            ConfirmButtons(
                confirm = stringResource(R.string.flashcard_save),
                onCancel = onDismiss,
                enabled = canSave,
                onConfirm = save,
            )
        },
    ) {
        DialogField(
            value = question,
            onValueChange = { question = it },
            label = stringResource(R.string.flashcard_question),
            placeholder = stringResource(R.string.flashcard_question_hint),
            lines = 3,
            autoFocus = true,
        )
        if (!hasInk) {
            DialogField(
                value = answer,
                onValueChange = { answer = it },
                label = stringResource(R.string.flashcard_answer),
                placeholder = stringResource(R.string.flashcard_answer_hint),
                lines = 5,
            )
        }
        val note = seed.noteTitle
        if (note != null) {
            Text(
                stringResource(R.string.flashcard_from_note, note),
                color = palette.textDim.toComposeColor(),
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * The review session: one due card at a time, its front until tapped, then its answer and the four
 * SM-2 grades. Grading reschedules the card in [FlashcardStore] and moves straight to the next one,
 * so the whole deck is a run of taps rather than a list to navigate.
 */
@Composable
internal fun FlashcardReviewDialog(store: FlashcardStore, onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    var card by remember { mutableStateOf(store.due().firstOrNull()) }
    var revealed by remember { mutableStateOf(false) }
    var reviewed by remember { mutableIntStateOf(0) }
    val openedWith = remember { store.due().size }

    val grade: (FlashcardGrade) -> Unit = { mark ->
        val current = card
        if (current != null) {
            store.review(current, mark)
            reviewed += 1
            revealed = false
            card = store.due().firstOrNull()
        }
    }

    SheetDialog(
        title = stringResource(R.string.flashcard_review),
        onDismiss = onDismiss,
        action = if (openedWith > 0) {
            {
                Text(
                    "$reviewed/$openedWith",
                    color = palette.textDim.toComposeColor(),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else {
            null
        },
        foot = {
            val current = card
            if (current == null) {
                SheetButton(stringResource(R.string.done), Modifier.fillMaxWidth(), onClick = onDismiss)
            } else if (!revealed) {
                SheetButton(
                    stringResource(R.string.flashcard_show_answer),
                    Modifier.fillMaxWidth(),
                    kind = ButtonKind.CONFIRM,
                    onClick = { revealed = true },
                )
            } else {
                DialogButtons {
                    DialogButton(stringResource(R.string.flashcard_again), ButtonKind.DISCARD) { grade(FlashcardGrade.AGAIN) }
                    DialogButton(stringResource(R.string.flashcard_hard)) { grade(FlashcardGrade.HARD) }
                }
                Spacer(Modifier.size(8.dp))
                DialogButtons {
                    DialogButton(stringResource(R.string.flashcard_good), ButtonKind.CONFIRM) { grade(FlashcardGrade.GOOD) }
                    DialogButton(stringResource(R.string.flashcard_easy), ButtonKind.CHOICE) { grade(FlashcardGrade.EASY) }
                }
            }
        },
    ) {
        val current = card
        if (current == null) {
            val body = if (reviewed > 0) R.string.flashcard_review_done else R.string.flashcard_review_none
            Column(
                Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    if (reviewed > 0) XnotesIcons.check else XnotesIcons.layers,
                    contentDescription = null,
                    tint = palette.accent.toComposeColor(),
                    modifier = Modifier.size(34.dp),
                )
                Text(
                    stringResource(body),
                    color = palette.text.toComposeColor(),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            PanelCard(
                modifier = if (revealed) Modifier else Modifier.clickable(role = Role.Button) { revealed = true },
                padding = PaddingValues(16.dp),
            ) {
                Text(
                    current.question,
                    color = palette.text.toComposeColor(),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 24.sp,
                )
                current.noteTitle?.let { note ->
                    Spacer(Modifier.size(8.dp))
                    Text(
                        stringResource(R.string.flashcard_from_note, note),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.size(14.dp))
                if (revealed) {
                    if (current.answer.isNotBlank()) {
                        Text(
                            current.answer,
                            color = palette.text.toComposeColor(),
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                    }
                    if (current.image != null) {
                        if (current.answer.isNotBlank()) Spacer(Modifier.size(10.dp))
                        FlashcardAnswerImage(store, current)
                    }
                } else {
                    Text(
                        stringResource(R.string.flashcard_tap_reveal),
                        color = palette.accent.toComposeColor(),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** A card's answer ink, decoded off the main thread and fitted to the dialog's width. */
@Composable
private fun FlashcardAnswerImage(store: FlashcardStore, card: Flashcard) {
    val file = remember(card.id) { store.imageFile(card) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, file?.path) {
        value = file?.let { found ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(found.path) }
        }?.asImageBitmap()
    }
    val image = bitmap
    if (image != null) {
        Image(
            image,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
        )
    }
}

/** The Study Flow page's entry to the deck: how many cards are due, and how many exist. */
@Composable
internal fun StudyFlashcardsCard(store: FlashcardStore, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val due = store.dueCount()
    val total = store.cards.size
    PanelCard(padding = PaddingValues(0.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 14.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (due > 0) palette.accent.toComposeColor() else panelColors().raised),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    XnotesIcons.layers,
                    contentDescription = null,
                    tint = (if (due > 0) palette.onAccent else palette.textDim).toComposeColor(),
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.flashcards),
                    color = palette.text.toComposeColor(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (total == 0) {
                        stringResource(R.string.flashcard_review_none)
                    } else {
                        stringResource(R.string.flashcard_counts, stringResource(R.string.flashcard_due_count, due), total)
                    },
                    color = if (due > 0) palette.accent.toComposeColor() else palette.textDim.toComposeColor(),
                    fontSize = 12.sp,
                )
            }
            Icon(XnotesIcons.next, null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(18.dp))
        }
    }
}

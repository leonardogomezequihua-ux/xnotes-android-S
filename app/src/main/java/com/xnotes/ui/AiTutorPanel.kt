package com.xnotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ai.AiMessage
import com.xnotes.ai.AiResult
import com.xnotes.ai.AiService
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The AI maths tutor, as a side sheet over the open note: the chat with its loading state, a clear
 * button and a copy action on every reply. [messages] is owned by the screen, so closing and
 * reopening the sheet keeps the conversation until it is cleared.
 */
@Composable
internal fun AiTutorPanel(
    editor: Editor,
    messages: SnapshotStateList<AiMessage>,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending) return
        val config = editor.aiConfig
        messages += AiMessage.user(text)
        input = ""
        error = null
        sending = true
        scope.launch {
            when (val result = AiService.chat(config, messages.toList())) {
                is AiResult.Success -> messages += AiMessage.assistant(result.text)
                is AiResult.Failure -> error = result.message
            }
            sending = false
        }
    }

    LaunchedEffect(messages.size, sending) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    // "Copied" is a moment on the button, not a lasting state.
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1600)
            copied = null
        }
    }
    BackHandler { onDismiss() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f))
                .clickable(onClick = onDismiss),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(if (compact) 1f else 0.42f),
            color = palette.menuBg.toComposeColor(),
            shape = if (compact) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            shadowElevation = 16.dp,
        ) {
            Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        XnotesIcons.magicWand,
                        contentDescription = null,
                        tint = palette.accent.toComposeColor(),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.ai_tutor),
                        color = palette.text.toComposeColor(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    if (messages.isNotEmpty()) {
                        TextButton(onClick = { messages.clear(); error = null }, enabled = !sending) {
                            Text(stringResource(R.string.ai_clear_chat), fontSize = 12.sp)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            XnotesIcons.close,
                            contentDescription = stringResource(R.string.ai_close),
                            tint = palette.textDim.toComposeColor(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (!editor.aiConfig.configured) {
                    Text(
                        stringResource(R.string.ai_setup_hint),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 12.sp,
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 10.dp),
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.ai_empty),
                                color = palette.textDim.toComposeColor(),
                                fontSize = 13.sp,
                            )
                        }
                    }
                    itemsIndexed(messages) { index, message ->
                        AiBubble(
                            message = message,
                            copied = copied == index,
                            onCopy = {
                                clipboard?.setPrimaryClip(ClipData.newPlainText("AI", message.content))
                                copied = index
                            },
                        )
                    }
                    if (sending) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(R.string.ai_thinking),
                                    color = palette.textDim.toComposeColor(),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
                error?.let {
                    Text(
                        stringResource(R.string.ai_error_prefix, it),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.size(6.dp))
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.ai_ask_placeholder), fontSize = 13.sp) },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = { send() },
                        enabled = input.isNotBlank() && !sending,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            XnotesIcons.send,
                            contentDescription = stringResource(R.string.ai_send),
                            tint = if (input.isNotBlank() && !sending) palette.accent.toComposeColor() else palette.disabled.toComposeColor(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/** One chat turn: the user's on the right in the selection colour, the tutor's on the left. */
@Composable
private fun AiBubble(message: AiMessage, copied: Boolean, onCopy: () -> Unit) {
    val palette = LocalPalette.current
    val fromUser = message.role == AiMessage.ROLE_USER
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .clip(shape)
                .background((if (fromUser) palette.selectionBackground else palette.surface).toComposeColor())
                .border(1.dp, palette.border.toComposeColor(), shape)
                .padding(10.dp),
        ) {
            SelectionContainer {
                Text(
                    message.content,
                    color = (if (fromUser) palette.selectionForeground else palette.text).toComposeColor(),
                    fontSize = 13.sp,
                )
            }
            if (!fromUser) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(stringResource(if (copied) R.string.ai_copied else R.string.ai_copy), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

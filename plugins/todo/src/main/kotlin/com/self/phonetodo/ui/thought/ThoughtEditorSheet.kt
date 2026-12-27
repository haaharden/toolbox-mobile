package com.self.phonetodo.ui.thought

import com.self.phonetodo.ui.components.PinGlyph
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.Thought
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.EditorSheetController
import com.self.phonetodo.ui.components.LocalEditorDraftFlushRegistry
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import com.self.phonetodo.ui.theme.warmStudioFilterChipBorder
import com.self.phonetodo.ui.theme.warmStudioFilterChipColors
import com.self.phonetodo.ui.theme.warmStudioTextFieldColors

@Composable
fun ThoughtEditorSheet(
    editingThought: Thought?,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (
        title: String,
        content: String,
        pinned: Boolean,
        autoSaved: Boolean,
        closeSheet: Boolean,
    ) -> Unit,
) {
    val view = LocalView.current

    var title by rememberSaveable(editingThought?.id) { mutableStateOf(editingThought?.title.orEmpty()) }
    var contentValue by rememberSaveable(editingThought?.id, stateSaver = TextFieldValue.Saver) {
        val initial = editingThought?.content.orEmpty()
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(initial.length)))
    }
    var pinned by rememberSaveable(editingThought?.id) { mutableStateOf(editingThought?.pinned ?: false) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var activeController by remember { mutableStateOf<EditorSheetController?>(null) }
    var draftResolved by remember(editingThought?.id) { mutableStateOf(false) }

    fun resolvedTitle(): String {
        val trimmed = title.trim()
        if (trimmed.isNotEmpty() || editingThought?.title?.isBlank() == true) return trimmed
        val preview = ThoughtEngine.previewLine(contentValue.text)
        return preview.take(20)
    }

    fun hasChanges(): Boolean {
        val cleanTitle = title.trim()
        val cleanContent = contentValue.text.trimEnd()
        val current = editingThought ?: return cleanTitle.isNotEmpty() || cleanContent.isNotEmpty()
        return cleanTitle != current.title.trim() ||
            cleanContent != current.content.trimEnd() ||
            pinned != current.pinned
    }

    fun flushPendingDraft() {
        if (draftResolved) return
        val cleanTitle = resolvedTitle()
        val cleanContent = contentValue.text.trimEnd()
        val shouldSave = (cleanTitle.isNotEmpty() || (editingThought != null && cleanContent.isNotBlank())) && hasChanges()
        if (shouldSave) {
            onSave(cleanTitle, cleanContent, pinned, true, false)
        }
        draftResolved = true
    }

    fun autoSaveAndClose(controller: EditorSheetController) {
        if (controller.isClosing) return
        flushPendingDraft()
        controller.closeWithAnimation(onDismiss)
    }

    val flushRegistry = LocalEditorDraftFlushRegistry.current
    val flushKey = remember(editingThought?.id) { Any() }
    val latestFlush by rememberUpdatedState(::flushPendingDraft)
    DisposableEffect(flushRegistry, flushKey) {
        flushRegistry?.register(flushKey) { latestFlush() }
        onDispose { flushRegistry?.unregister(flushKey) }
    }

    val charCount = remember(contentValue.text) {
        contentValue.text.count { !it.isWhitespace() }
    }
    val canSave = title.isNotBlank() || contentValue.text.isNotBlank()

    EditorSheetContainer(
        topInsetPadding = 28.dp,
        initialHeightDp = 720.dp,
        surfaceModifier = Modifier
            .fillMaxHeight()
            .imePadding(),
        onAutoSaveAndClose = { controller -> autoSaveAndClose(controller) },
        headerContent = { controller ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (editingThought == null) "写思考" else "标题与原文",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                TextButton(
                    onClick = {
                        if (hasChanges()) {
                            activeController = controller
                            showDiscardDialog = true
                        } else {
                            draftResolved = true
                            controller.closeWithAnimation(onDismiss)
                        }
                    },
                ) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (onDelete != null) {
                    TextButton(
                        onClick = {
                            draftResolved = true
                            TodoHaptics.tap(view)
                            controller.closeWithAnimation(onDelete)
                        },
                    ) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }

                TextButton(
                    enabled = canSave,
                    onClick = {
                        val cleanTitle = resolvedTitle()
                        if (cleanTitle.isNotEmpty() || (editingThought != null && canSave)) {
                            draftResolved = true
                            TodoHaptics.confirm(view)
                            if (editingThought == null || hasChanges()) {
                                onSave(cleanTitle, contentValue.text.trimEnd(), pinned, false, false)
                            }
                            controller.closeWithAnimation(onDismiss)
                        }
                    },
                ) {
                    Text(
                        text = "保存",
                        fontWeight = FontWeight.SemiBold,
                        color = if (canSave) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                    )
                }
            }
        },
        bodyContent = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    placeholder = {
                        Text(
                            text = "标题",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    textStyle = MaterialTheme.typography.titleMedium,
                    maxLines = 3,
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = pinned,
                        onClick = {
                            TodoHaptics.tick(view)
                            pinned = !pinned
                        },
                        colors = warmStudioFilterChipColors(),
                        border = warmStudioFilterChipBorder(pinned),
                        label = {
                            Text(
                                text = if (pinned) "已置顶" else "置顶",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                        leadingIcon = {
                            PinGlyph(pinned, LocalContentColor.current, Modifier.size(15.dp))
                        },
                    )

                    Spacer(Modifier.weight(1f))

                    Text(
                        text = "$charCount 字",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedTextField(
                    value = contentValue,
                    onValueChange = { contentValue = it },
                    placeholder = {
                        Text(
                            when {
                                editingThought == null -> "写下第一条想法，也可以稍后补充"
                                editingThought.ideas.any { it.deletedAt == null } -> "在这里另写正文。已有想法可以在阅读页逐条编辑。"
                                else -> "写下原文，段落和小标题会保留"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                    colors = warmStudioTextFieldColors(),
                    shape = RoundedCornerShape(16.dp),
                    minLines = if (editingThought == null) 5 else 8,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(2.dp))
            }
        },
    )

    if (showDiscardDialog) {
        WarmStudioAlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("放弃未保存的修改？") },
            text = { Text("当前思考内容尚未保存，确定放弃本次编辑吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        draftResolved = true
                        showDiscardDialog = false
                        val ctrl = activeController
                        if (ctrl != null) ctrl.closeWithAnimation(onDismiss) else onDismiss()
                    },
                ) {
                    Text("放弃", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("继续编辑")
                }
            },
        )
    }
}

package com.self.phonetodo.ui.thought

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.Thought
import com.self.phonetodo.model.ThoughtIdea
import com.self.phonetodo.model.currentReading
import com.self.phonetodo.model.readingVersion
import com.self.phonetodo.ui.components.PinGlyph
import com.self.phonetodo.ui.components.ReadingEditorDialog
import com.self.phonetodo.ui.components.ReadingHistory
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.byline
import com.self.phonetodo.ui.theme.studioColors

@Composable
internal fun ThoughtReader(
    thought: Thought,
    query: String,
    tasks: IdeaTasks,
    bottomPadding: Dp,
    back: () -> Unit,
    pin: () -> Unit,
    edit: () -> Unit,
    saveIdea: (ThoughtIdea?, String) -> Boolean,
    deleteIdea: (ThoughtIdea) -> Boolean,
    saveReading: (Long, ReadingRevision) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val accent = MaterialTheme.studioColors.success
    val view = LocalView.current
    val reading = thought.currentReading
    val ideas = remember(thought) { thought.activeIdeas() }
    val lead = thought.leadingIdea(ideas)
    val raw = lead?.content ?: thought.content
    val title = thought.title.trim()
    val matchesOriginal = query.isNotEmpty() &&
        (thought.content.contains(query, true) || ideas.any { ThoughtEngine.matchesIdea(it, query) })
    val matchesHistory = query.isNotEmpty() && thought.readings.any {
        it != reading && (it.summary.contains(query, true) || it.detail.contains(query, true) || it.next.contains(query, true))
    }
    val changed = reading != null && (
        (thought.contentAt ?: thought.updatedAt) > reading.at ||
            thought.ideas.any { maxOf(it.createdAt, it.updatedAt, it.deletedAt ?: 0L) > reading.at }
        )
    var sourcesExpanded by rememberSaveable { mutableStateOf(matchesOriginal) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    val displayedIdea = if (reading == null) lead else null
    val showDraftInSources = thought.content.isNotBlank() && (reading != null || lead != null)
    val sortedIdeas = remember(ideas, displayedIdea, query) {
        val others = ideas.filterNot { it.id == displayedIdea?.id }
        if (query.isEmpty()) others else others.sortedByDescending { ThoughtEngine.matchesIdea(it, query) }
    }

    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回思考") }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { TodoHaptics.tick(view); pin() }) {
            PinGlyph(
                thought.pinned, if (thought.pinned) accent else colors.onSurfaceVariant,
                Modifier.size(19.dp).semantics { contentDescription = if (thought.pinned) "取消置顶" else "置顶" },
            )
        }
        IconButton(onClick = edit) { Icon(Icons.Rounded.Edit, "编辑标题与原文", Modifier.size(19.dp)) }
        TextButton(onClick = { editing = true }) { Text(if (reading == null) "整理" else "修订") }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = bottomPadding),
    ) {
        if (title.isNotBlank()) {
            SelectionContainer {
                Text(
                    title, style = type.headlineMedium.copy(lineHeight = 37.sp),
                    color = colors.onSurface, modifier = Modifier.semantics { heading() },
                )
            }
        }
        val byline = reading?.byline() ?: if (lead != null) {
            lead.sourceLabel() + "  ·  " + thoughtTime(lead.updatedAt)
        } else {
            "手记  ·  " + thoughtTime(thought.contentAt ?: thought.updatedAt)
        }
        Text(
            byline, style = type.bodySmall, color = if (reading == null) colors.onSurfaceVariant else accent,
            modifier = Modifier.padding(top = 9.dp, bottom = 20.dp),
        )
        if (reading != null) {
            SelectionContainer {
                Column {
                    if (reading.summary.trim() != title) {
                        Text(
                            reading.summary, style = type.bodyLarge.copy(fontSize = 19.sp, lineHeight = 32.sp),
                            color = colors.onSurface,
                        )
                    }
                    if (reading.detail.isNotBlank()) {
                        Subheading("为什么这样想")
                        ArticleText(reading.detail)
                    }
                    if (reading.next.isNotBlank()) {
                        Subheading("还没想定的事")
                        ArticleText(reading.next)
                    }
                }
            }
            if (reading.links.isNotEmpty()) {
                Subheading("关联待办")
                reading.links.distinct().forEach { TaskLink(it, tasks) }
            }
        } else {
            if (raw.isNotBlank() && raw.trim() != title) SelectionContainer { ArticleText(raw) }
            if (lead != null) key(lead.id) { IdeaActions(thought.id, lead, tasks, saveIdea, deleteIdea) }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { capture = "" }) { Text("补充想法") }
            if (changed) Text(
                "原文有更新", modifier = Modifier.padding(start = 8.dp), color = accent, style = type.bodySmall,
            )
        }

        if (sortedIdeas.isNotEmpty() || showDraftInSources) {
            HorizontalDivider(Modifier.padding(top = 10.dp), thickness = 0.5.dp)
            Row(
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
                    sourcesExpanded = !sourcesExpanded
                }.heightIn(min = 50.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (showDraftInSources) "查看原文" else "查看之前的想法",
                    modifier = Modifier.weight(1f), color = colors.onSurfaceVariant, style = type.labelLarge,
                )
                Icon(
                    if (sourcesExpanded) Icons.Rounded.KeyboardArrowDown else Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    if (sourcesExpanded) "收起" else "展开", tint = colors.onSurfaceVariant,
                )
            }
            if (sourcesExpanded) {
                if (showDraftInSources) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            thoughtTime(thought.contentAt ?: thought.updatedAt),
                            style = type.labelMedium, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = edit) { Text("编辑原文") }
                    }
                    SelectionContainer { ArticleText(thought.content) }
                }
                IdeaStream(sortedIdeas, thought.id, tasks, saveIdea, deleteIdea)
            }
        }
        if (thought.readings.isNotEmpty()) {
            HorizontalDivider(thickness = 0.5.dp)
            ReadingHistory(thought.readings, thought.readingVersion, saveReading, initiallyExpanded = matchesHistory)
        }
    }

    if (editing) ReadingEditorDialog(thought.readings, thought.readingVersion, saveReading, { editing = false })
    capture?.let { text ->
        IdeaDialog("补充想法", text, { capture = it }, { capture = null }, {
            if (saveIdea(null, text)) {
                capture = null
                if (reading != null) sourcesExpanded = true
            }
        })
    }
}

@Composable
private fun Subheading(title: String, small: Boolean = false) {
    Text(
        title,
        style = if (small) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = if (small) 16.dp else 25.dp, bottom = 7.dp).semantics { heading() },
    )
}

/** Preserve legacy ## and ### content verbatim in storage, using its headings only for reading. */
@Composable
private fun ArticleText(raw: String) {
    val parsed = remember(raw) { ThoughtEngine.parseStructuredThought(raw) }
    val body = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 28.sp)
    val ink = MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) {
        if (parsed.intro.isNotBlank()) Text(parsed.intro, style = body, color = ink)
        parsed.sections.forEach { section ->
            Subheading(section.title, small = section.level == 3)
            if (section.body.isNotBlank()) Text(section.body, style = body, color = ink)
        }
    }
}

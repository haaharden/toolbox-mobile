package com.self.phonetodo.ui.article

import com.self.phonetodo.ui.components.ReadGlyph
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.self.phonetodo.model.ARTICLE_ASSET_PREFIX
import com.self.phonetodo.model.Article
import com.self.phonetodo.model.ArticleProgress
import com.self.phonetodo.model.BotCommand
import com.self.phonetodo.ui.components.EditorSheetContainer
import com.self.phonetodo.ui.components.TodoHaptics
import com.self.phonetodo.ui.components.TodoPageLayout
import com.self.phonetodo.ui.theme.LocalStudioColors
import com.self.phonetodo.ui.theme.WarmStudioAlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private const val ARTICLE_PROGRESS_PREFS = "toolbox_article_read_progress"

private fun readLocalArticleProgress(context: Context, articleId: String): Pair<Float, Long>? {
    val prefs = context.getSharedPreferences(ARTICLE_PROGRESS_PREFS, Context.MODE_PRIVATE)
    if (!prefs.contains("p_$articleId")) return null
    val p = prefs.getFloat("p_$articleId", 0f).coerceIn(0f, 1f)
    val t = prefs.getLong("t_$articleId", 0L)
    return p to t
}

private fun writeLocalArticleProgress(context: Context, articleId: String, progress: Float) {
    val clamped = progress.coerceIn(0f, 1f)
    context.getSharedPreferences(ARTICLE_PROGRESS_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putFloat("p_$articleId", clamped)
        .putLong("t_$articleId", System.currentTimeMillis())
        .apply()
}

private fun resolveArticleProgress(context: Context, article: Article, progressEntry: ArticleProgress?): Float {
    val local = readLocalArticleProgress(context, article.id)
    val remoteProgress = (progressEntry?.progress ?: article.readProgress).toFloat().coerceIn(0f, 1f)
    val remoteUpdatedAt = progressEntry?.updatedAt ?: article.updatedAt
    if (local != null && local.second >= remoteUpdatedAt) return local.first
    return if (remoteProgress > 0f) remoteProgress else (local?.first ?: 0f)
}

private enum class ArticleFilter(val label: String) {
    ALL("全部"),
    UNREAD("未读"),
    READ("已读"),
}

private enum class ArticleLangMode(val label: String) {
    ZH("中文"),
    EN("原文"),
    BI("中英对照"),
}

private enum class ReaderPaper(
    val label: String,
    val bg: Color,
    val surface: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val accent: Color,
    val quoteBg: Color,
) {
    DARK(
        label = "暗纸",
        bg = Color(0xFF161614),
        surface = Color(0xFF1E1D1A),
        text = Color(0xFFEAE6DE),
        muted = Color(0xFF9B958B),
        border = Color(0x18FFFFFF),
        accent = Color(0xFFD97757),
        quoteBg = Color(0x16D97757),
    ),
    WARM(
        label = "暖纸",
        bg = Color(0xFFF7F3EB),
        surface = Color(0xFFEFE9DD),
        text = Color(0xFF2C2925),
        muted = Color(0xFF736C61),
        border = Color(0x1F2C2925),
        accent = Color(0xFFB85C3B),
        quoteBg = Color(0x12B85C3B),
    ),
    LIGHT(
        label = "白纸",
        bg = Color(0xFFFFFFFF),
        surface = Color(0xFFF5F5F4),
        text = Color(0xFF1F1F1D),
        muted = Color(0xFF6C6B66),
        border = Color(0x1A1F1F1D),
        accent = Color(0xFFB85C3B),
        quoteBg = Color(0x10B85C3B),
    ),
}

@Composable
fun ArticleScreen(
    articles: List<Article>,
    progresses: Map<String, ArticleProgress> = emptyMap(),
    pendingCommandCount: Int = 0,
    bottomPadding: Dp = 108.dp,
    resolveAssetFile: (String) -> File?,
    onToggleRead: (Article) -> Unit,
    onSaveReadProgress: (Article, Double) -> Unit = { _, _ -> },
    onDeleteArticle: (Article) -> Unit,
    onCreateArticle: ((title: String, markdown: String, source: String, sourceUrl: String) -> Unit)? = null,
    onOpenBotCommandSheet: () -> Unit = {},
    onReaderOpenChanged: (Boolean) -> Unit = {},
    openEntryId: String? = null,
    onEntryOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = LocalStudioColors.current
    var filter by rememberSaveable { mutableStateOf(ArticleFilter.ALL) }
    var selectedArticleId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var paper by rememberSaveable { mutableStateOf(if (studio.isDark) ReaderPaper.DARK else ReaderPaper.WARM) }
    var useSerif by rememberSaveable { mutableStateOf(true) }
    var langMode by rememberSaveable { mutableStateOf(ArticleLangMode.ZH) }
    var progressRevision by remember { mutableIntStateOf(0) }

    LaunchedEffect(openEntryId) {
        if (openEntryId != null) {
            selectedArticleId = openEntryId
            onEntryOpened()
        }
    }
    val selectedArticle = remember(articles, selectedArticleId) {
        selectedArticleId?.let { id -> articles.firstOrNull { it.id == id } }
    }

    val latestOnReaderOpenChanged by rememberUpdatedState(onReaderOpenChanged)
    LaunchedEffect(selectedArticle != null) {
        latestOnReaderOpenChanged(selectedArticle != null)
        if (selectedArticle == null) progressRevision++
    }
    DisposableEffect(Unit) {
        onDispose { latestOnReaderOpenChanged(false) }
    }

    if (selectedArticle != null) {
        BackHandler { selectedArticleId = null }
        ArticleReaderView(
            article = selectedArticle,
            progressEntry = progresses[selectedArticle.id],
            paper = paper,
            useSerif = useSerif,
            langMode = langMode,
            bottomPadding = bottomPadding,
            resolveAssetFile = resolveAssetFile,
            onBack = { selectedArticleId = null },
            onSelectPaper = { paper = it },
            onToggleSerif = { useSerif = !useSerif },
            onSelectLangMode = { langMode = it },
            onToggleRead = { onToggleRead(selectedArticle) },
            onSaveReadProgress = { p -> onSaveReadProgress(selectedArticle, p) },
            onDelete = {
                onDeleteArticle(selectedArticle)
                selectedArticleId = null
            },
        )
        return
    }

    val filtered = remember(articles, filter) {
        when (filter) {
            ArticleFilter.ALL -> articles
            ArticleFilter.UNREAD -> articles.filter { !it.read }
            ArticleFilter.READ -> articles.filter { it.read }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = TodoPageLayout.padding(bottomPadding, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "article_filter_bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArticleFilter.entries.forEach { f ->
                    val selected = filter == f
                    val ink by animateColorAsState(if (selected) colors.onPrimary else colors.onSurfaceVariant,
                        tween(150), label = "filter text")
                    val fill by animateColorAsState(if (selected) colors.primary else colors.primary.copy(alpha = 0f),
                        tween(150), label = "filter")
                    val count = when (f) {
                        ArticleFilter.ALL -> articles.size
                        ArticleFilter.UNREAD -> articles.count { !it.read }
                        ArticleFilter.READ -> articles.count { it.read }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = fill,
                        border = BorderStroke(
                            0.5.dp,
                            if (selected) colors.primary else colors.outlineVariant.copy(alpha = 0.72f),
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .selectable(selected, role = Role.Tab) {
                                TodoHaptics.tick(view)
                                filter = f
                            },
                    ) {
                        Text(
                            text = "${f.label} $count",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = ink,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                if (onCreateArticle != null) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable {
                                TodoHaptics.tap(view)
                                showCreateDialog = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "手动收录文章",
                            tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                // Discreet, low-profile AI bot command trigger (click to pop up)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable {
                            TodoHaptics.tap(view)
                            onOpenBotCommandSheet()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "交给 Dot",
                        tint = if (pendingCommandCount > 0) {
                            studio.terracotta.copy(alpha = 0.88f)
                        } else {
                            colors.onSurfaceVariant.copy(alpha = 0.56f)
                        },
                        modifier = Modifier.size(17.dp),
                    )
                    if (pendingCommandCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 5.dp, end = 5.dp)
                                .size(5.5.dp)
                                .clip(CircleShape)
                                .background(studio.terracotta),
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "article_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(0.5.dp, studio.hairlineStrong),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 34.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.primaryContainer,
                            modifier = Modifier.size(42.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoStories,
                                    contentDescription = null,
                                    tint = colors.onPrimaryContainer,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = if (articles.isEmpty()) "还没有收录文章" else "当前筛选下没有文章",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                    }
                }
            }
        } else {
            // Single serene editorial paper surface with hairline inset dividers (no source clutter on list)
            item(key = "article_editorial_list") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surface,
                    border = BorderStroke(0.5.dp, studio.hairlineStrong),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        filtered.forEachIndexed { index, article ->
                            val displayTitle = if (langMode == ArticleLangMode.ZH && article.titleZh.isNotBlank()) {
                                article.titleZh
                            } else {
                                article.title
                            }
                            val hasZh = article.contentMarkdownZh.isNotBlank()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        TodoHaptics.tap(view)
                                        selectedArticleId = article.id
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (article.read) Color.Transparent else studio.terracotta,
                                        ),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = displayTitle,
                                        fontSize = 15.5.sp,
                                        lineHeight = 22.sp,
                                        letterSpacing = (-0.15).sp,
                                        fontWeight = if (article.read) FontWeight.Normal else FontWeight.Medium,
                                        color = if (article.read) {
                                            colors.onSurfaceVariant.copy(alpha = 0.78f)
                                        } else {
                                            colors.onSurface
                                        },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        val entry = progresses[article.id]
                                        val savedPct = remember(article.id, article.updatedAt, article.readProgress, entry?.updatedAt, entry?.progress, progressRevision) {
                                            (resolveArticleProgress(context, article, entry) * 100f).roundToInt()
                                        }
                                        Text(
                                            text = "约 ${article.readingMinutes} 分钟",
                                            fontSize = 11.5.sp,
                                            color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                                        )
                                        if (!article.read && savedPct in 3..97) {
                                            Text(
                                                text = "读到 $savedPct%",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = studio.terracotta.copy(alpha = 0.85f),
                                            )
                                        }
                                        if (hasZh) {
                                            Surface(
                                                shape = RoundedCornerShape(5.dp),
                                                color = studio.surfaceSubtle,
                                            ) {
                                                Text(
                                                    text = "双语",
                                                    fontSize = 10.sp,
                                                    lineHeight = 12.sp,
                                                    color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                                )
                                            }
                                        }
                                        if (article.read) {
                                            Text(
                                                text = "已读",
                                                fontSize = 11.sp,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.56f),
                                            )
                                        }
                                    }
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.outlineVariant.copy(alpha = 0.75f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            if (index < filtered.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 33.dp, end = 16.dp),
                                    thickness = 0.5.dp,
                                    color = colors.outlineVariant.copy(alpha = 0.36f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog && onCreateArticle != null) {
        var draftTitle by rememberSaveable { mutableStateOf("") }
        var draftSource by rememberSaveable { mutableStateOf("") }
        var draftUrl by rememberSaveable { mutableStateOf("") }
        var draftBody by rememberSaveable { mutableStateOf("") }
        val canSave = draftTitle.isNotBlank() && draftBody.isNotBlank()
        WarmStudioAlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("手动收录文章") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draftTitle,
                        onValueChange = { draftTitle = it },
                        label = { Text("标题") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftSource,
                        onValueChange = { draftSource = it },
                        label = { Text("来源（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftUrl,
                        onValueChange = { draftUrl = it },
                        label = { Text("原文链接（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftBody,
                        onValueChange = { draftBody = it },
                        label = { Text("正文（Markdown）") },
                        minLines = 5,
                        maxLines = 10,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canSave,
                    onClick = {
                        TodoHaptics.confirm(view)
                        onCreateArticle(draftTitle.trim(), draftBody.trim(), draftSource.trim(), draftUrl.trim())
                        showCreateDialog = false
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
internal fun BotCommandSheet(
    commands: List<BotCommand>,
    onSubmit: (instruction: String, url: String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme
    val studio = LocalStudioColors.current
    val clipboard = LocalClipboardManager.current
    var instruction by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    val canSubmit = instruction.isNotBlank() || url.isNotBlank()

    EditorSheetContainer(
        topInsetPadding = 48.dp,
        initialHeightDp = 520.dp,
        surfaceModifier = Modifier.imePadding(),
        onAutoSaveAndClose = { it.closeWithAnimation(onDismiss) },
        headerContent = { ctrl ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = studio.surfaceSubtle,
                    modifier = Modifier.size(30.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = studio.terracotta,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "交给 Dot",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "同步到电脑后，连接这台电脑的 Dot 可以处理队列。",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        TodoHaptics.tap(view)
                        ctrl.closeWithAnimation(onDismiss)
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        bodyContent = { ctrl ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = instruction,
                    onValueChange = { instruction = it },
                    placeholder = {
                        Text(
                            text = "帮我收录这篇英文文章，附上中文摘要。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant.copy(alpha = 0.65f),
                        )
                    },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = studio.terracotta,
                        unfocusedBorderColor = colors.outlineVariant,
                        focusedContainerColor = studio.surfaceSubtle.copy(alpha = 0.45f),
                        unfocusedContainerColor = studio.surfaceSubtle.copy(alpha = 0.35f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        singleLine = true,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant.copy(alpha = 0.72f),
                                modifier = Modifier.size(17.dp),
                            )
                        },
                        placeholder = {
                            Text(
                                text = "可选：粘贴链接",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant.copy(alpha = 0.65f),
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = studio.terracotta,
                            unfocusedBorderColor = colors.outlineVariant,
                            focusedContainerColor = studio.surfaceSubtle.copy(alpha = 0.45f),
                            unfocusedContainerColor = studio.surfaceSubtle.copy(alpha = 0.35f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = studio.surfaceSubtle,
                        border = BorderStroke(0.5.dp, colors.outlineVariant),
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                if (pasted.isNotEmpty()) {
                                    TodoHaptics.tick(view)
                                    url = pasted
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = "粘贴链接",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "粘贴",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurface,
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        if (!canSubmit) return@Button
                        TodoHaptics.confirm(view)
                        onSubmit(instruction.trim(), url.trim())
                        instruction = ""
                        url = ""
                        ctrl.closeWithAnimation(onDismiss)
                    },
                    enabled = canSubmit,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "加入队列",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                if (commands.isNotEmpty()) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = colors.outlineVariant.copy(alpha = 0.5f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        text = "文章队列",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = studio.surfaceSubtle.copy(alpha = 0.45f),
                        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val recent = commands.filter { it.status == "pending" } + commands.filterNot { it.status == "pending" }.take(8)
                            recent.forEachIndexed { idx, cmd ->
                                val statusColor = when (cmd.status) {
                                    "done" -> studio.success
                                    "failed" -> colors.error
                                    else -> studio.terracotta
                                }
                                val statusLabel = when (cmd.status) {
                                    "done" -> "已执行"
                                    "failed" -> "失败"
                                    else -> "待 Dot 处理"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.5.dp)
                                                    .clip(CircleShape)
                                                    .background(statusColor),
                                            )
                                            Text(
                                                text = statusLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = statusColor,
                                            )
                                        }
                                        Text(
                                            text = cmd.instruction,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (cmd.url.isNotBlank()) {
                                            Text(
                                                text = cmd.url,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant.copy(alpha = 0.72f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (cmd.result.isNotBlank()) {
                                            Text(
                                                text = "回复：${cmd.result}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.onSurfaceVariant,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            TodoHaptics.tick(view)
                                            onDelete(cmd.id)
                                        },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "删除记录",
                                            tint = colors.onSurfaceVariant.copy(alpha = 0.65f),
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                                if (idx < recent.lastIndex) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = colors.outlineVariant.copy(alpha = 0.35f),
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        },
        footerContent = {},
    )
}

@Composable
private fun ArticleReaderView(
    article: Article,
    progressEntry: ArticleProgress? = null,
    paper: ReaderPaper,
    useSerif: Boolean,
    langMode: ArticleLangMode,
    bottomPadding: Dp,
    resolveAssetFile: (String) -> File?,
    onBack: () -> Unit,
    onSelectPaper: (ReaderPaper) -> Unit,
    onToggleSerif: () -> Unit,
    onSelectLangMode: (ArticleLangMode) -> Unit,
    onToggleRead: () -> Unit,
    onSaveReadProgress: (Double) -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val uriHandler = LocalUriHandler.current
    val scrollState = rememberScrollState()
    var zoomedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val initialTargetProgress = remember(article.id) {
        val saved = resolveArticleProgress(context, article, progressEntry)
        if (article.read && saved >= 0.98f) 0f else saved
    }
    var hasRestored by remember(article.id) { mutableStateOf(initialTargetProgress <= 0.005f) }
    var userInteracted by remember(article.id) { mutableStateOf(false) }
    var latestProgress by remember(article.id) { mutableFloatStateOf(initialTargetProgress) }
    var lastSyncedProgress by remember(article.id) { mutableFloatStateOf((progressEntry?.progress ?: article.readProgress).toFloat()) }
    val latestOnSaveReadProgress by rememberUpdatedState(onSaveReadProgress)

    // Detect genuine user scrolling so async image growth stops auto-adjusting once user scrolls
    LaunchedEffect(article.id, scrollState) {
        scrollState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                userInteracted = true
            }
        }
    }

    // Restore saved reading position once measured, and stay aligned if async images grow height before user scrolls
    LaunchedEffect(article.id, initialTargetProgress) {
        if (initialTargetProgress <= 0.005f) {
            hasRestored = true
            return@LaunchedEffect
        }
        snapshotFlow { scrollState.maxValue }
            .distinctUntilChanged()
            .collect { maxVal ->
                if (maxVal > 0 && !userInteracted) {
                    scrollState.scrollTo((initialTargetProgress * maxVal).roundToInt().coerceIn(0, maxVal))
                    hasRestored = true
                }
            }
    }

    // Persist local scroll position smoothly while reading
    LaunchedEffect(article.id, hasRestored) {
        if (!hasRestored) return@LaunchedEffect
        var lastLocalWriteMs = 0L
        snapshotFlow {
            val max = scrollState.maxValue
            if (max > 0) (scrollState.value.toFloat() / max.toFloat()).coerceIn(0f, 1f) else -1f
        }
            .distinctUntilChanged()
            .collect { frac ->
                if (frac >= 0f && userInteracted) {
                    latestProgress = frac
                    val now = System.currentTimeMillis()
                    if (now - lastLocalWriteMs >= 220L) {
                        lastLocalWriteMs = now
                        writeLocalArticleProgress(context, article.id, frac)
                    }
                }
            }
    }

    // Debounced cloud/repo persistence when user pauses scrolling
    LaunchedEffect(article.id, latestProgress, userInteracted) {
        if (!userInteracted) return@LaunchedEffect
        delay(1200L)
        writeLocalArticleProgress(context, article.id, latestProgress)
        if (abs(latestProgress - lastSyncedProgress) >= 0.03f) {
            lastSyncedProgress = latestProgress
            latestOnSaveReadProgress(latestProgress.toDouble())
        }
    }

    // Flush exact final position immediately on exiting the reader
    DisposableEffect(article.id) {
        onDispose {
            if (userInteracted) {
                val max = scrollState.maxValue
                val finalFrac = if (max > 0) {
                    (scrollState.value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
                } else {
                    latestProgress
                }
                writeLocalArticleProgress(context, article.id, finalFrac)
                if (abs(finalFrac - lastSyncedProgress) >= 0.01f) {
                    latestOnSaveReadProgress(finalFrac.toDouble())
                }
            }
        }
    }

    val progress = if (scrollState.maxValue > 0) {
        (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
    } else initialTargetProgress

    val hasZh = article.contentMarkdownZh.isNotBlank()
    val effectiveLang = if (hasZh) langMode else ArticleLangMode.EN
    val fontFamily = if (useSerif) FontFamily.Serif else FontFamily.SansSerif
    val activeMarkdown = if (effectiveLang == ArticleLangMode.ZH) article.contentMarkdownZh else article.contentMarkdown
    val blocks = remember(activeMarkdown) { parseMarkdownBlocks(activeMarkdown) }
    val bilingualPairs = remember(article.contentMarkdown, article.contentMarkdownZh, effectiveLang) {
        if (effectiveLang != ArticleLangMode.BI) emptyList()
        else {
            val enChunks = article.contentMarkdown.replace("\r\n", "\n").replace("\r", "\n")
                .split(Regex("""\n\n+""")).map { it.trim() }.filter { it.isNotEmpty() }
            val zhChunks = article.contentMarkdownZh.replace("\r\n", "\n").replace("\r", "\n")
                .split(Regex("""\n\n+""")).map { it.trim() }.filter { it.isNotEmpty() }
            val count = maxOf(enChunks.size, zhChunks.size)
            (0 until count).map { i -> (enChunks.getOrNull(i) ?: "") to (zhChunks.getOrNull(i) ?: "") }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(paper.bg),
    ) {
        // Slim reading progress bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(paper.border),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(2.dp)
                    .background(paper.accent),
            )
        }

        // Reader control bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = { TodoHaptics.tap(view); onBack() }, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.ArrowBack,
                    contentDescription = "返回文章列表",
                    tint = paper.text,
                    modifier = Modifier.size(20.dp),
                )
            }

            ReaderPaper.entries.forEach { p ->
                val sel = p == paper
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (sel) paper.quoteBg else Color.Transparent,
                    border = BorderStroke(0.5.dp, if (sel) paper.accent else paper.border),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable {
                            TodoHaptics.tick(view)
                            onSelectPaper(p)
                        },
                ) {
                    Text(
                        text = p.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (sel) paper.accent else paper.muted,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Transparent,
                border = BorderStroke(0.5.dp, paper.border),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable {
                        TodoHaptics.tick(view)
                        onToggleSerif()
                    },
            ) {
                Text(
                    text = if (useSerif) "衬线" else "无衬线",
                    style = MaterialTheme.typography.labelSmall,
                    color = paper.muted,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            Spacer(Modifier.weight(1f))

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (article.read) paper.surface else paper.quoteBg,
                border = BorderStroke(0.5.dp, if (article.read) paper.border else paper.accent),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable {
                        TodoHaptics.confirm(view)
                        onToggleRead()
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    ReadGlyph(article.read, if (article.read) paper.muted else paper.accent, paper.surface)
                    Text(
                        text = if (article.read) "已读" else "标为已读",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = if (article.read) paper.muted else paper.accent,
                    )
                }
            }

            IconButton(
                onClick = { TodoHaptics.tick(view); confirmDelete = true },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除文章",
                    tint = paper.muted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = paper.border)

        if (hasZh) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArticleLangMode.entries.forEach { mode ->
                    val sel = effectiveLang == mode
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (sel) paper.quoteBg else Color.Transparent,
                        border = BorderStroke(0.5.dp, if (sel) paper.accent else paper.border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable {
                                TodoHaptics.tick(view)
                                onSelectLangMode(mode)
                            },
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (sel) paper.accent else paper.muted,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = paper.border)
        }

        // Editorial body
        SelectionContainer {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 22.dp)
                    .padding(top = 22.dp, bottom = bottomPadding + 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Strictly minimal top header: ONLY Source + Reading time + Read status
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val sourceLabel = article.source.ifBlank { article.sourceUrl }
                        if (sourceLabel.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = if (article.sourceUrl.isNotBlank()) {
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            runCatching { uriHandler.openUri(article.sourceUrl) }
                                        }
                                } else Modifier,
                            ) {
                                Text(
                                    text = sourceLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (article.sourceUrl.isNotBlank()) paper.accent else paper.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (article.sourceUrl.isNotBlank()) {
                                    Icon(
                                        imageVector = Icons.Rounded.OpenInNew,
                                        contentDescription = "打开原文",
                                        tint = paper.accent,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                            Text("·", style = MaterialTheme.typography.labelMedium, color = paper.muted)
                        }
                        Text(
                            text = "约 ${article.readingMinutes} 分钟",
                            style = MaterialTheme.typography.labelMedium,
                            color = paper.muted,
                        )
                        Text("·", style = MaterialTheme.typography.labelMedium, color = paper.muted)
                        Text(
                            text = if (article.read) "已读" else "未读",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (article.read) paper.muted else paper.accent,
                        )
                    }

                    Text(
                        text = when {
                            effectiveLang == ArticleLangMode.ZH && article.titleZh.isNotBlank() -> article.titleZh
                            effectiveLang == ArticleLangMode.BI && article.titleZh.isNotBlank() -> article.titleZh
                            else -> article.title
                        },
                        fontSize = 24.sp,
                        lineHeight = 33.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = fontFamily,
                        color = paper.text,
                    )
                    if (effectiveLang == ArticleLangMode.BI && article.titleZh.isNotBlank()) {
                        Text(
                            text = article.title,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontFamily = fontFamily,
                            color = paper.muted,
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(top = 6.dp),
                        thickness = 0.5.dp,
                        color = paper.border,
                    )
                }

                if (effectiveLang == ArticleLangMode.BI) {
                    bilingualPairs.forEach { (enChunk, zhChunk) ->
                        val isSameOrAsset = IMG_LINE_REGEX.matches(enChunk) || HR_LINE_REGEX.matches(enChunk) || (enChunk.isNotEmpty() && enChunk == zhChunk)
                        if (isSameOrAsset) {
                            parseMarkdownBlocks(enChunk.ifEmpty { zhChunk }).forEach { block ->
                                RenderMarkdownBlock(block, paper, fontFamily, resolveAssetFile) { zoomedBitmap = it }
                            }
                        } else {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (enChunk.isNotEmpty()) {
                                    parseMarkdownBlocks(enChunk).forEach { block ->
                                        RenderMarkdownBlock(block, paper, fontFamily, resolveAssetFile, textColorOverride = paper.muted) { zoomedBitmap = it }
                                    }
                                }
                                if (zhChunk.isNotEmpty()) {
                                    parseMarkdownBlocks(zhChunk).forEach { block ->
                                        RenderMarkdownBlock(block, paper, fontFamily, resolveAssetFile) { zoomedBitmap = it }
                                    }
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(top = 4.dp),
                                    thickness = 0.5.dp,
                                    color = paper.border,
                                )
                            }
                        }
                    }
                } else {
                    blocks.forEach { block ->
                        RenderMarkdownBlock(block, paper, fontFamily, resolveAssetFile) { zoomedBitmap = it }
                    }
                }
            }
        }
    }

    zoomedBitmap?.let { bmp ->
        Dialog(
            onDismissRequest = { zoomedBitmap = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.9f))
                    .clickable { zoomedBitmap = null }
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "查看大图",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    if (confirmDelete) {
        WarmStudioAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除文章") },
            text = { Text("确定删除「${article.title}」吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun RenderMarkdownBlock(
    block: MdBlock,
    paper: ReaderPaper,
    fontFamily: FontFamily,
    resolveAssetFile: (String) -> File?,
    textColorOverride: Color? = null,
    onZoom: (Bitmap) -> Unit,
) {
    val bodyColor = textColorOverride ?: paper.text
    when (block) {
        is MdBlock.Heading -> {
            val size = when (block.level) {
                1 -> 20.sp
                2 -> 18.sp
                else -> 16.5.sp
            }
            Text(
                text = renderInlineStyled(block.text, paper),
                fontSize = size,
                lineHeight = (size.value * 1.45f).sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = fontFamily,
                color = bodyColor,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        is MdBlock.Paragraph -> {
            Text(
                text = renderInlineStyled(block.text, paper),
                fontSize = if (textColorOverride != null) 14.5.sp else 16.sp,
                lineHeight = if (textColorOverride != null) 26.sp else 30.sp,
                fontFamily = fontFamily,
                color = bodyColor,
            )
        }
        is MdBlock.Quote -> {
            Surface(
                shape = RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp),
                color = paper.quoteBg,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .heightIn(min = 36.dp)
                            .background(paper.accent),
                    )
                    Text(
                        text = renderInlineStyled(block.text, paper),
                        fontSize = 15.5.sp,
                        lineHeight = 28.sp,
                        fontFamily = fontFamily,
                        color = bodyColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
        is MdBlock.ListBlock -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                block.items.forEachIndexed { idx, item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (block.ordered) "${idx + 1}." else "•",
                            fontSize = 16.sp,
                            lineHeight = 29.sp,
                            color = paper.accent,
                        )
                        Text(
                            text = renderInlineStyled(item, paper),
                            fontSize = if (textColorOverride != null) 14.5.sp else 16.sp,
                            lineHeight = if (textColorOverride != null) 26.sp else 29.sp,
                            fontFamily = fontFamily,
                            color = bodyColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        is MdBlock.CodeBlock -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = paper.surface,
                border = BorderStroke(0.5.dp, paper.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = block.code,
                    fontSize = 13.5.sp,
                    lineHeight = 22.sp,
                    fontFamily = FontFamily.Monospace,
                    color = bodyColor,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }
        is MdBlock.Divider -> {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                thickness = 0.5.dp,
                color = paper.border,
            )
        }
        is MdBlock.ImageBlock -> {
            LocalArticleImage(
                src = block.src,
                alt = block.alt,
                paper = paper,
                resolveAssetFile = resolveAssetFile,
                onZoom = onZoom,
            )
        }
    }
}

@Composable
private fun LocalArticleImage(
    src: String,
    alt: String,
    paper: ReaderPaper,
    resolveAssetFile: (String) -> File?,
    onZoom: (Bitmap) -> Unit,
) {
    var bitmap by remember(src) { mutableStateOf<Bitmap?>(null) }
    var missing by remember(src) { mutableStateOf(false) }

    LaunchedEffect(src) {
        if (!src.startsWith(ARTICLE_ASSET_PREFIX)) {
            missing = true
            return@LaunchedEffect
        }
        val filename = src.removePrefix(ARTICLE_ASSET_PREFIX)
        val loaded = withContext(Dispatchers.IO) {
            val file = resolveAssetFile(filename) ?: return@withContext null
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                val maxDim = 2048
                while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            }.getOrNull()
        }
        bitmap = loaded
        missing = loaded == null
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(0.5.dp, paper.border),
                color = paper.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onZoom(bmp) },
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = alt.ifBlank { "文章配图" },
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else if (missing) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = paper.surface,
                border = BorderStroke(0.5.dp, paper.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "配图暂未同步（${alt.ifBlank { "未命名图片" }}）",
                    style = MaterialTheme.typography.bodySmall,
                    color = paper.muted,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 18.dp),
                )
            }
        }
        if (alt.isNotBlank() && bmp != null) {
            Text(
                text = alt,
                style = MaterialTheme.typography.labelSmall,
                color = paper.muted,
            )
        }
    }
}

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class ListBlock(val ordered: Boolean, val items: List<String>) : MdBlock()
    data class CodeBlock(val code: String) : MdBlock()
    data class ImageBlock(val alt: String, val src: String) : MdBlock()
    data object Divider : MdBlock()
}

private val IMG_LINE_REGEX = Regex("""^!\[([^\]]*)]\(([^)]+)\)$""")
private val HEADING_LINE_REGEX = Regex("""^(#{1,6})\s+(.+)$""")
private val HR_LINE_REGEX = Regex("""^([-*_]){3,}$""")
private val UL_LINE_REGEX = Regex("""^[-*•]\s+(.+)$""")
private val OL_LINE_REGEX = Regex("""^\d+\.\s+(.+)$""")
private val INLINE_TOKEN_REGEX = Regex("""(\*\*[^*]+\*\*|\*[^*]+\*|`[^`]+`|\[[^\]]+]\([^)]+\))""")

private fun parseMarkdownBlocks(markdown: String): List<MdBlock> {
    val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split('\n')
    val out = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val trimmed = lines[i].trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        if (trimmed.startsWith("```")) {
            val code = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                code.add(lines[i])
                i++
            }
            i++
            out.add(MdBlock.CodeBlock(code.joinToString("\n")))
            continue
        }
        IMG_LINE_REGEX.matchEntire(trimmed)?.let { m ->
            out.add(MdBlock.ImageBlock(m.groupValues[1], m.groupValues[2]))
            i++
            continue
        }
        if (HR_LINE_REGEX.matches(trimmed)) {
            out.add(MdBlock.Divider)
            i++
            continue
        }
        HEADING_LINE_REGEX.matchEntire(trimmed)?.let { m ->
            out.add(MdBlock.Heading(m.groupValues[1].length.coerceIn(1, 3), m.groupValues[2]))
            i++
            continue
        }
        if (trimmed.startsWith(">")) {
            val q = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                q.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            out.add(MdBlock.Quote(q.joinToString("\n")))
            continue
        }
        if (UL_LINE_REGEX.matches(trimmed)) {
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val m = UL_LINE_REGEX.matchEntire(lines[i].trim()) ?: break
                items.add(m.groupValues[1])
                i++
            }
            out.add(MdBlock.ListBlock(ordered = false, items = items))
            continue
        }
        if (OL_LINE_REGEX.matches(trimmed)) {
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val m = OL_LINE_REGEX.matchEntire(lines[i].trim()) ?: break
                items.add(m.groupValues[1])
                i++
            }
            out.add(MdBlock.ListBlock(ordered = true, items = items))
            continue
        }
        val para = mutableListOf<String>()
        while (i < lines.size) {
            val t = lines[i].trim()
            if (t.isEmpty() || HEADING_LINE_REGEX.matches(t) || t.startsWith(">") || t.startsWith("```") ||
                IMG_LINE_REGEX.matches(t) || HR_LINE_REGEX.matches(t) ||
                UL_LINE_REGEX.matches(t) || OL_LINE_REGEX.matches(t)
            ) {
                if (para.isEmpty()) {
                    para.add(t)
                    i++
                }
                break
            }
            para.add(t)
            i++
        }
        out.add(MdBlock.Paragraph(para.joinToString("\n")))
    }
    return out
}

private fun renderInlineStyled(text: String, paper: ReaderPaper): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in INLINE_TOKEN_REGEX.findAll(text)) {
        if (m.range.first > last) append(text.substring(last, m.range.first))
        val tok = m.value
        when {
            tok.startsWith("**") && tok.endsWith("**") -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                append(tok.substring(2, tok.length - 2))
                pop()
            }
            tok.startsWith("*") && tok.endsWith("*") -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(tok.substring(1, tok.length - 1))
                pop()
            }
            tok.startsWith("`") && tok.endsWith("`") -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = paper.surface))
                append(tok.substring(1, tok.length - 1))
                pop()
            }
            tok.startsWith("[") -> {
                val split = tok.indexOf("](")
                val linkLabel = tok.substring(1, split)
                val rawUrl = tok.substring(split + 2, tok.length - 1).trim()
                val safeUrl = rawUrl.takeIf {
                    it.startsWith("https://", ignoreCase = true) ||
                        it.startsWith("http://", ignoreCase = true) ||
                        it.startsWith("mailto:", ignoreCase = true)
                }
                val linkStyle = SpanStyle(color = paper.accent, textDecoration = TextDecoration.Underline)
                if (safeUrl != null) {
                    pushLink(LinkAnnotation.Url(safeUrl, TextLinkStyles(style = linkStyle)))
                    append(linkLabel)
                    pop()
                } else {
                    pushStyle(linkStyle)
                    append(linkLabel)
                    pop()
                }
            }
            else -> append(tok)
        }
        last = m.range.last + 1
    }
    if (last < text.length) append(text.substring(last))
}

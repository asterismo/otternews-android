/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.news.Article
import io.github.asterismo.otternews.news.Posting
import io.github.asterismo.otternews.news.Block
import io.github.asterismo.otternews.news.Blocks
import io.github.asterismo.otternews.news.BodySegments
import io.github.asterismo.otternews.news.Fold
import io.github.asterismo.otternews.news.Links
import io.github.asterismo.otternews.news.ThreadedPost
import io.github.asterismo.otternews.news.Topic
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Dónde está una coincidencia: en qué mensaje, en qué pedazo y qué letras. */
private data class Hit(val post: Int, val block: Int, val range: IntRange)

/** Un mensaje del tema: lo que se bajó, o por qué no se pudo. */
private class Loaded(val article: Article?, val blocks: List<Block>?, val error: String?)

@Composable
fun TopicScreen(vm: MainViewModel, screen: Screen.TopicView) {
    val changes by vm.repo.changes.collectAsState()
    val settings by vm.repo.prefs.settings.collectAsState()
    val server = vm.server(screen.serverId)
    var topic by remember { mutableStateOf<Topic?>(null) }
    var gone by remember { mutableStateOf(false) }
    var row by remember { mutableStateOf<GroupRow?>(null) }
    // Los que eran nuevos al abrir, o llegaron mientras tanto.
    var fresh by rememberSaveable { mutableStateOf(LongArray(0)) }
    var placed by rememberSaveable { mutableStateOf(false) }
    val loaded = remember { mutableStateMapOf<String, Loaded>() }
    val scroll = rememberLazyListState()

    LaunchedEffect(changes) {
        val t = vm.repo.topic(screen.serverId, screen.group, screen.messageId)
        if (row == null) row = vm.repo.group(screen.serverId, screen.group)
        if (t == null) {
            gone = topic == null
            return@LaunchedEffect
        }
        topic = t.topic
        if (t.unread.isNotEmpty()) {
            // Abrir un tema lo da por leído, como en un foro.
            fresh = (fresh.toSet() + t.unread).toLongArray()
            vm.repo.mark(screen.serverId, screen.group, t.unread, true)
        }
    }

    val posts = remember(topic, settings.tree) { topic?.let { if (settings.tree) it.tree else it.chronological }.orEmpty() }
    val isFresh = remember(fresh) { fresh.toSet() }
    LaunchedEffect(posts.isNotEmpty()) {
        if (posts.isEmpty() || placed) return@LaunchedEffect
        val first = posts.indexOfFirst { it.overview.number in isFresh }
        if (first > 0) scroll.scrollToItem(first)
        placed = true
    }
    // Todos, uno por vez, desde el primero que se ve.
    LaunchedEffect(posts.map { it.overview.messageId }) {
        val from = scroll.firstVisibleItemIndex.coerceAtMost(posts.size)
        for (p in posts.drop(from) + posts.take(from)) {
            val id = p.overview.messageId
            if (loaded[id]?.blocks != null) continue
            loaded[id] = try {
                vm.repo.article(server, screen.serverId, id).let { Loaded(it, Blocks.of(it.body), null) }
            } catch (e: IOException) {
                Loaded(null, null, vm.friendly(e))
            }
        }
    }

    var searching by rememberSaveable { mutableStateOf(screen.query.isNotEmpty()) }
    var query by rememberSaveable { mutableStateOf(screen.query) }
    var current by rememberSaveable { mutableIntStateOf(0) }
    val hits by remember(posts, query) {
        derivedStateOf {
            if (Fold.fold(query.trim()).length < 2) emptyList() else posts.flatMapIndexed { i, p ->
                loaded[p.overview.messageId]?.blocks.orEmpty().flatMapIndexed { b, block -> Fold.find(block.text, query).map { Hit(i, b, it) } }
            }
        }
    }
    val hit = if (searching) hits.getOrNull(current.coerceAtMost(hits.size - 1)) else null
    var jump by remember { mutableIntStateOf(0) }
    LaunchedEffect(jump) { if (jump > 0) hit?.let { scroll.scrollToItem(it.post) } }
    fun go(by: Int) {
        if (hits.isEmpty()) return
        current = (current.coerceAtMost(hits.size - 1) + by).mod(hits.size)
        jump++
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        AppBar(topic?.subject.orEmpty(), row?.title ?: "", onBack = { vm.pop() }) {
            IconButton(onClick = { searching = !searching }) {
                Icon(
                    if (searching) Icons.Filled.Close else Icons.Filled.Search,
                    contentDescription = stringResource(if (searching) R.string.search_close else R.string.search_topic),
                )
            }
            OverflowMenu(
                listOfNotNull(
                    if (row?.isFeed == true) null else (if (settings.tree) R.string.view_conversation else R.string.view_tree) to {
                        vm.repo.prefs.set(settings.copy(tree = !settings.tree))
                    },
                    (if (settings.mono) R.string.proportional else R.string.monospace) to {
                        vm.repo.prefs.set(settings.copy(mono = !settings.mono))
                    },
                    R.string.mark_unread to {
                        vm.launch {
                            vm.repo.mark(screen.serverId, screen.group, topic?.tree.orEmpty().map { it.overview.number }, false)
                        }
                        vm.pop()
                    },
                ),
            )
        }
        if (searching) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchBox(
                    query,
                    {
                        query = it
                        current = 0
                    },
                    R.string.search_topic, Modifier.weight(1f), onSearch = { go(if (jump == 0) 0 else 1) },
                )
                if (query.isNotBlank()) {
                    Text(
                        if (hits.isEmpty()) "0" else stringResource(R.string.hit_of, current.coerceAtMost(hits.size - 1) + 1, hits.size),
                        Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                    )
                }
                IconButton(onClick = { go(-1) }, enabled = hits.isNotEmpty()) {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.hit_previous))
                }
                IconButton(onClick = { go(if (jump == 0) 0 else 1) }, enabled = hits.isNotEmpty()) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.hit_next))
                }
            }
        }
        when {
            gone -> EmptyState(stringResource(R.string.error_gone))
            topic == null -> Loading()
            else -> LazyColumn(
                state = scroll,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(posts, key = { _, p -> p.overview.number }) { i, p ->
                    PostCard(
                        post = p,
                        content = loaded[p.overview.messageId],
                        fresh = p.overview.number in isFresh,
                        indent = if (settings.tree) p.depth.coerceAtMost(MAX_INDENT) else 0,
                        // En la conversación se aclara a quién responde, salvo que sea al de arriba.
                        inReplyTo = p.parent?.takeIf { !settings.tree && it != posts.getOrNull(i - 1)?.overview }?.author,
                        look = Look(settings.mono, settings.expandQuotes, if (searching) query else "", hit?.takeIf { it.post == i }?.let { it.block to it.range }, jump, vm::open),
                        onReply = if (row?.postingAllowed == true && server != null) {
                            { vm.compose(screen.serverId, screen.group, p.overview.messageId) }
                        } else null,
                        page = if (row?.isFeed == true) loaded[p.overview.messageId]?.article?.headers?.get("X-Link") else null,
                        onMail = if (row?.isFeed == true) null else loaded[p.overview.messageId]?.article?.let { Posting.mailto(it) }?.let { { vm.open(it) } },
                    )
                }
            }
        }
    }
}

private const val MAX_INDENT = 6

/** Cómo se muestran los textos: letra, citas, lo buscado y la coincidencia actual. */
private class Look(
    val mono: Boolean,
    val expandQuotes: Boolean,
    val query: String,
    val current: Pair<Int, IntRange>?,
    val jump: Int,
    val open: (String) -> Unit,
)

@Composable
private fun PostCard(
    post: ThreadedPost,
    content: Loaded?,
    fresh: Boolean,
    indent: Int,
    inReplyTo: String?,
    look: Look,
    onReply: (() -> Unit)?,
    onMail: (() -> Unit)?,
    page: String?,
) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        repeat(indent) {
            Box(Modifier.padding(start = 4.dp, end = 6.dp).width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
        }
        Card(
            shape = CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.weight(1f),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        post.overview.author,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (fresh) {
                        Text(
                            stringResource(R.string.fresh), Modifier.padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        relative(post.overview.date),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (inReplyTo != null) {
                    Text(
                        stringResource(R.string.in_reply_to, inReplyTo),
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                val blocks = content?.blocks
                when {
                    blocks != null -> Body(blocks, look)
                    content?.error != null -> Text(content.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> Text(
                        stringResource(R.string.loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if ((onReply != null || onMail != null || page != null) && blocks != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (page != null) TextButton(onClick = { look.open(page) }) { Text(stringResource(R.string.open_page)) }
                        if (onMail != null) TextButton(onClick = onMail) { Text(stringResource(R.string.reply_mail)) }
                        if (onReply != null) TextButton(onClick = onReply) { Text(stringResource(R.string.reply)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Body(blocks: List<Block>, look: Look) {
    val groups = remember(blocks) { blocks.withIndex().groupBy { it.value.group }.values.toList() }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (g in groups) {
                val (i, b) = g.first()
                when (b.kind) {
                    BodySegments.Kind.TEXT -> RichText(b.text, i, look)
                    BodySegments.Kind.QUOTE -> Quote(g, look)
                    BodySegments.Kind.SIGNATURE -> RichText(b.text, i, look, signature = true)
                }
            }
        }
    }
}

/** Una cita. Si es larga va plegada, salvo que tenga algo de lo buscado. */
@Composable
private fun Quote(parts: List<IndexedValue<Block>>, look: Look) {
    val count = remember(parts) { parts.sumOf { it.value.text.count { c -> c == '\n' } + 1 } }
    val long = count > MAX_QUOTE_LINES
    var expanded by rememberSaveable(look.expandQuotes) { mutableStateOf(look.expandQuotes) }
    val found = remember(parts, look.query) { look.query.isNotBlank() && parts.any { Fold.find(it.value.text, look.query).isNotEmpty() } }
    val open = !long || expanded || found
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((i, b) in if (open) parts else parts.take(1)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                repeat(b.level.coerceAtMost(MAX_INDENT)) { n ->
                    Box(Modifier.padding(end = 6.dp).width(3.dp).fillMaxHeight().background(quoteColor(n + 1)))
                }
                RichText(if (open) b.text else b.text.lineSequence().first(), i, look, quote = b.level, maxLines = if (open) Int.MAX_VALUE else 1)
            }
        }
        if (long && !found) {
            Text(
                if (open) stringResource(R.string.quote_hide) else pluralStringResource(R.plurals.quote_lines, count, count),
                Modifier.clickable { expanded = !expanded }.padding(vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private const val MAX_QUOTE_LINES = 4

@Composable
private fun quoteColor(level: Int): Color = when ((level - 1) % 3) {
    0 -> MaterialTheme.colorScheme.primary
    1 -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.secondary
}

/** Un texto con sus direcciones para tocar y lo buscado resaltado. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RichText(text: String, block: Int, look: Look, quote: Int = 0, signature: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    val scheme = MaterialTheme.colorScheme
    val current = look.current?.takeIf { it.first == block }?.second
    val link = SpanStyle(color = scheme.primary, textDecoration = TextDecoration.Underline)
    val shown = remember(text, look.query, current, scheme) {
        buildAnnotatedString {
            append(text)
            for (l in Links.find(text)) {
                addLink(LinkAnnotation.Clickable(l.url, TextLinkStyles(link)) { look.open(l.url) }, l.range.first, l.range.last + 1)
            }
            if (look.query.isNotBlank()) {
                for (r in Fold.find(text, look.query)) {
                    addStyle(SpanStyle(color = Color.Black, background = if (r == current) Color(0xFFFFA726) else Color(0xFFFFF176)), r.first, r.last + 1)
                }
            }
        }
    }
    val requester = remember { BringIntoViewRequester() }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(current, look.jump, layout != null) {
        val l = layout
        if (current != null && l != null && look.jump > 0 && current.first < l.layoutInput.text.length) requester.bringIntoView(l.getBoundingBox(current.first))
    }
    val style = if (quote > 0 || signature) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    Text(
        shown,
        Modifier.bringIntoViewRequester(requester),
        style = if (look.mono || signature) style.copy(fontFamily = FontFamily.Monospace) else style,
        color = when {
            signature -> scheme.onSurfaceVariant.copy(alpha = 0.7f)
            quote > 0 -> scheme.onSurfaceVariant
            else -> Color.Unspecified
        },
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout = it },
    )
}

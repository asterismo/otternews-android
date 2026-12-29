/*
 * OtterNews para Android
 * Copyright (C) 2026 Santiago Roland Alvarez (@asterismo)
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package io.github.asterismo.otternews.ui

import android.text.format.DateUtils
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.asterismo.otternews.R
import io.github.asterismo.otternews.data.GroupRow
import io.github.asterismo.otternews.data.Server
import io.github.asterismo.otternews.news.Article
import io.github.asterismo.otternews.news.BodySegments
import io.github.asterismo.otternews.news.ThreadedPost
import io.github.asterismo.otternews.news.Topic
import kotlinx.coroutines.CancellationException

@Composable
fun TopicScreen(vm: MainViewModel, server: Server, group: GroupRow, topic: Topic) {
    // Forum view (chronological) by default; tree view shows the reply structure.
    var treeView by rememberSaveable { mutableStateOf(false) }
    val posts = if (treeView) topic.tree else topic.chronological

    Column(Modifier.fillMaxSize()) {
        AppBar(topic.subject, group.name, onBack = { vm.pop() }) {
            IconButton(onClick = { treeView = !treeView }) {
                if (treeView) {
                    Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.view_conversation))
                } else {
                    Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.view_tree))
                }
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(posts, key = { _, item -> item.overview.messageId + "#" + item.overview.number }) { index, p ->
                val previous = posts.getOrNull(index - 1)?.overview
                PostCard(
                    vm = vm,
                    server = server,
                    post = p,
                    indent = if (treeView) p.depth.coerceAtMost(MAX_INDENT) else 0,
                    // In the forum view, say whom a post answers unless it is the post just above.
                    showInReplyTo = !treeView && p.parent != null && p.parent != previous,
                    onReply = { vm.push(Screen.Compose(server, group, replyTo = p.overview.messageId)) },
                    canReply = group.postingAllowed,
                )
            }
        }
    }
}

private const val MAX_INDENT = 6

@Composable
private fun PostCard(
    vm: MainViewModel,
    server: Server,
    post: ThreadedPost,
    indent: Int,
    showInReplyTo: Boolean,
    canReply: Boolean,
    onReply: () -> Unit,
) {
    val id = post.overview.messageId
    var article by remember(id) { mutableStateOf<Article?>(null) }
    var error by remember(id) { mutableStateOf<String?>(null) }

    LaunchedEffect(id) {
        try {
            article = vm.repo.article(server, id)
            vm.repo.markRead(server, listOf(id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = vm.friendly(e)
        }
    }

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        repeat(indent) {
            Box(
                Modifier
                    .padding(start = 4.dp, end = 6.dp)
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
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
                    Text(
                        dateLabel(post.overview.date),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (showInReplyTo) {
                    Text(
                        stringResource(R.string.in_reply_to, post.parent?.author.orEmpty()),
                        style = MaterialTheme.typography.bodySmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                val a = article
                when {
                    a != null -> ArticleBody(a.body)
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    else -> Text(
                        stringResource(R.string.loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canReply && a != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onReply) { Text(stringResource(R.string.reply)) }
                    }
                }
            }
        }
    }
}

@Composable
fun ArticleBody(body: String) {
    val segments = remember(body) { BodySegments.split(body) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (seg in segments) {
            when (seg.kind) {
                BodySegments.Kind.TEXT -> SelectionContainer {
                    Text(seg.text, style = MaterialTheme.typography.bodyMedium)
                }
                BodySegments.Kind.QUOTE -> QuoteBlock(seg)
                BodySegments.Kind.SIGNATURE -> Text(
                    seg.text,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
    }
}

/** Quoted text, collapsed when long; tap to expand or collapse. */
@Composable
private fun QuoteBlock(seg: BodySegments.Segment) {
    val long = seg.lines.size > 3
    var expanded by remember(seg) { mutableStateOf(!long) }
    val lines = seg.lines.map { it.removePrefix(">").removePrefix(" ") }
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(enabled = long) { expanded = !expanded },
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        )
        Column(Modifier.padding(start = 8.dp)) {
            Text(
                if (expanded) lines.joinToString("\n") else lines.first(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
            )
            if (long) {
                Text(
                    if (expanded) stringResource(R.string.quote_hide) else pluralStringResource(R.plurals.quote_lines, lines.size, lines.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun dateLabel(time: Long): String =
    if (time <= 0) "" else DateUtils.getRelativeTimeSpanString(
        time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()

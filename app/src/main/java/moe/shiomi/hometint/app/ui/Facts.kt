// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import android.content.Context
import android.icu.text.ListFormatter
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Formatter
import java.util.Locale
import java.util.TimeZone
import moe.shiomi.hometint.R

/*
 * What a list item says (m3 Lists): under its label the one fact that helps to choose, on one line. A count, date or
 * version is trailing text ("use trailing text for supplemental details, like a price, count, or date"), a state is the
 * item's selection or a label, and the rest is on the page it opens ("reduce the amount of information shown at compact
 * breakpoints"). Facts are not stacked, a line each, nor joined by dots: like things (counts of icons, contacts, ways to
 * support) make one phrase, listed the way the language lists them ("118 Monet icons and 4 color icons", "118 个莫奈图标和
 * 4 个彩色图标"); a detail of one fact goes after it in brackets (R.string.value_detail).
 */

/** [items] as one phrase in the shown language's own list form; empty when there are none. */
@Composable
fun listPhrase(items: List<String>): String = listPhrase(LocalConfiguration.current.locales[0], items)

fun listPhrase(locale: Locale, items: List<String>): String = when (items.size) {
    0 -> ""
    1 -> items[0]
    else -> ListFormatter.getInstance(locale).format(if (locale.language == "zh") spaced(items) else items)
}

/** Chinese sets a space between its own characters and a number or Latin word; the list form's "和" comes without one. */
internal fun spaced(items: List<String>): List<String> {
    fun latin(c: Char?) = c != null && c.code < 0x80 && c.isLetterOrDigit()
    val (before, last) = items.takeLast(2)
    return items.dropLast(2) + (if (latin(before.lastOrNull())) "$before " else before) + (if (latin(last.firstOrNull())) " $last" else last)
}

/** [fact] with its [detail] in brackets, or the one there is; null for neither. */
@Composable
fun detailed(fact: String?, detail: String?): String? =
    if (fact.isNullOrEmpty() || detail.isNullOrEmpty()) fact?.ifEmpty { null } ?: detail?.ifEmpty { null } else stringResource(R.string.value_detail, fact, detail)

/** An item's trailing text (a count, a date), before its [action] where it has one; null when there is neither. */
fun trailing(text: String?, width: Dp = TRAILING, action: (@Composable () -> Unit)? = null): (@Composable () -> Unit)? = when {
    text.isNullOrEmpty() -> action
    action == null -> ({ Text(text, Modifier.widthIn(max = width)) })
    else -> ({
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
            // (A name is cut rather than wrapped: any length, and whole on the page the item opens.)
            val name = width == TRAILING_NAME
            Text(text, Modifier.widthIn(max = width), textAlign = TextAlign.End, maxLines = if (name) 1 else Int.MAX_VALUE,
                overflow = if (name) TextOverflow.Ellipsis else TextOverflow.Clip)
            action()
        }
    })
}

/** The trailing text's share of an item: "the trailing slot must be a smaller width than the content section" (m3 Lists › Slots). */
internal val TRAILING = 112.dp

/** The same for a name, which can be as long as its owner likes, beside a picture and a menu. */
internal val TRAILING_NAME = 72.dp

/** A day as short as it can be told (the year only when it isn't this one); [zone]: whose day it is. */
fun shortDay(ctx: Context, ms: Long, zone: String = TimeZone.getDefault().id): String =
    DateUtils.formatDateRange(ctx, Formatter(StringBuilder(), ctx.resources.configuration.locales[0]), ms, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH, zone).toString()

/** Two facts that both have to be there, a line each (missing or empty ones left out). */
fun lines(vararg facts: String?): String = lines(facts.asList())

fun lines(facts: List<String?>): String = facts.filterNot { it.isNullOrEmpty() }.joinToString("\n")

/**
 * Figures, each number over what it counts (m3 type scale: a title for the number, body text in the variant colour for
 * its label), read as one ("5 Libraries"). Two to a row in equal columns, so they line up the same in every language
 * and text size (four in a row left the last one alone on a second row where the words are long).
 */
@Composable
fun Figures(figures: List<Pair<Long, Int>>, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.Space200), verticalArrangement = Arrangement.spacedBy(Spacing.Space150),
        maxItemsInEachRow = 2) {
        figures.forEach { (value, label) ->
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(format.format(value), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Whether the words under [figures] fit whole in [Figures]' two columns, [width] wide together. */
@Composable
internal fun figuresFit(figures: List<Pair<Long, Int>>, width: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val widest = figures.maxOfOrNull { (_, label) -> measurer.measure(stringResource(label), style, maxLines = 1, softWrap = false).size.width } ?: 0
    return with(LocalDensity.current) { widest.toDp() <= (width - Spacing.Space200) / 2 }
}

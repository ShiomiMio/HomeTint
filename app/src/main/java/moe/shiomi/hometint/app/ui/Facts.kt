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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
    else -> ListFormatter.getInstance(locale).format(items)
}

/** [fact] with its [detail] in brackets, or the one there is; null for neither. */
@Composable
fun detailed(fact: String?, detail: String?): String? =
    if (fact.isNullOrEmpty() || detail.isNullOrEmpty()) fact?.ifEmpty { null } ?: detail?.ifEmpty { null } else stringResource(R.string.value_detail, fact, detail)

/** An item's trailing text (a count, a date), before its [action] where it has one; null when there is neither. */
fun trailing(text: String?, action: (@Composable () -> Unit)? = null): (@Composable () -> Unit)? = when {
    text.isNullOrEmpty() -> action
    action == null -> ({ Text(text, Modifier.widthIn(max = TRAILING)) })
    else -> ({
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.Space100)) {
            Text(text, Modifier.widthIn(max = TRAILING), textAlign = TextAlign.End)
            action()
        }
    })
}

/** The trailing text's share of an item: "the trailing slot must be a smaller width than the content section" (m3 Lists › Slots). */
private val TRAILING = 112.dp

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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A licence's full text on its own page (m3 dialogs: most dialog content should avoid scrolling). */
class LicenseActivity : ComposeActivity() {
    @Composable
    override fun Content() = LicenseScreen(LicenseText.of(intent.getStringExtra(EXTRA_ID)), ActivityNav(this))

    companion object {
        const val EXTRA_ID = "license"
    }
}

/** The licence texts in assets/licenses; [title] is the licence's own name, not translated. */
enum class LicenseText(val id: String, val title: String) {
    GPL("GPL-3.0", "GNU GPLv3"),
    APACHE("Apache-2.0", "Apache License 2.0");

    val asset get() = "licenses/$id.txt"

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: GPL
    }
}

@Composable
internal fun LicenseScreen(license: LicenseText, nav: Nav) {
    val ctx = LocalContext.current
    val paragraphs by produceState(emptyList<String>(), license) {
        value = withContext(Dispatchers.IO) {
            runCatching { reflow(ctx.assets.open(license.asset).bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
        }
    }
    // The components under this licence come first, then the licence itself.
    val notices = remember(license) { COMPONENTS.filter { it.license == license }.map { it.notice } }
    val all = notices + paragraphs
    Page(title = license.title, onBack = nav.back) {
        // One item per paragraph: lazy, and screen readers move through it a paragraph at a time.
        // Selectable, so a clause can be copied (selection stays within a paragraph: each is its own lazy item).
        items(all.size, contentType = { "paragraph" }) { i ->
            SelectionContainer {
                Text(
                    all[i],
                    style = MaterialTheme.typography.bodyMedium,
                    // On the page's margins, like other running text (as NavTint); space100 between paragraphs.
                    modifier = Modifier.padding(vertical = Spacing.Space100),
                )
            }
        }
    }
}

/** The plain-text licence with its hard-wrapped lines joined, so it reads well at any width and font size. */
private fun reflow(text: String): List<String> =
    text.split(Regex("\\n\\s*\\n"))
        .map { p -> p.lines().joinToString(" ") { it.trim() }.replace(Regex(" {2,}"), " ").trim() }
        .filter { it.isNotEmpty() }

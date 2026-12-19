package com.kleanthi.obsidianwidget.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.kleanthi.obsidianwidget.R
import com.kleanthi.obsidianwidget.core.MarkdownParser
import com.kleanthi.obsidianwidget.core.Outline
import com.kleanthi.obsidianwidget.core.TaskEdits
import com.kleanthi.obsidianwidget.editor.EditorActivity
import com.kleanthi.obsidianwidget.vault.VaultRepository
import com.kleanthi.obsidianwidget.vault.VaultTaskIndex
import java.time.LocalDate

/**
 * Invisible trampoline for widget row taps. ListView rows can only fire one
 * pending-intent template; making it an activity (not a broadcast) keeps
 * Android 12+ background-launch restrictions out of the way.
 */
class WidgetActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(
            NoteWidgetProvider.EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }

        when (intent.getStringExtra(NoteWidgetProvider.EXTRA_ACTION)) {
            NoteWidgetProvider.ACT_TOGGLE -> {
                val line = intent.getIntExtra(NoteWidgetProvider.EXTRA_LINE, -1)
                val expected = intent.getStringExtra(NoteWidgetProvider.EXTRA_EXPECTED)
                val repo = VaultRepository(this)
                val path = WidgetPrefs.resolveNote(this, widgetId, repo)
                val content = path?.let { repo.readNote(it) }
                if (expected != null && path != null && content != null) {
                    // null = stale view; the refresh below redraws it.
                    TaskEdits.toggleNoteTask(content, line, expected, LocalDate.now())
                        ?.let { if (repo.writeNote(path, it)) VaultTaskIndex(this).noteEdited(path, it) }
                }
                // Every widget: a query on another widget may list this task too.
                WidgetRefresher.refreshAll(this)
            }
            NoteWidgetProvider.ACT_TOGGLE_TASK -> {
                val path = intent.getStringExtra(NoteWidgetProvider.EXTRA_PATH)
                val line = intent.getIntExtra(NoteWidgetProvider.EXTRA_LINE, -1)
                val expected = intent.getStringExtra(NoteWidgetProvider.EXTRA_EXPECTED)
                val repo = VaultRepository(this)
                val content = path?.let { repo.readNote(it) }
                if (path != null && expected != null && content != null) {
                    TaskEdits.toggleQueryTask(content, line, expected, LocalDate.now())
                        ?.let { if (repo.writeNote(path, it)) VaultTaskIndex(this).noteEdited(path, it) }
                }
                WidgetRefresher.refreshAll(this)
            }
            NoteWidgetProvider.ACT_OPEN_NOTE -> {
                val path = intent.getStringExtra(NoteWidgetProvider.EXTRA_PATH)
                val vault = VaultRepository(this).vaultName
                if (path != null && vault != null) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                            "obsidian://open?vault=" + Uri.encode(vault) +
                                "&file=" + Uri.encode(path.removeSuffix(".md"))
                        )).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (e: Exception) {
                        Toast.makeText(this, R.string.query_open_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            NoteWidgetProvider.ACT_FOLD -> {
                val key = intent.getStringExtra(NoteWidgetProvider.EXTRA_EXPECTED)
                if (key != null) WidgetPrefs.toggleExpanded(this, widgetId, key)
                AppWidgetManager.getInstance(this)
                    .notifyAppWidgetViewDataChanged(widgetId, R.id.block_list)
            }
            NoteWidgetProvider.ACT_FOLD_HEAD -> {
                val key = intent.getStringExtra(NoteWidgetProvider.EXTRA_EXPECTED)
                if (key != null) WidgetPrefs.toggleHeadingCollapsed(this, widgetId, key)
                // Full update: the ⊖/⊕ header glyph tracks the collapsed set.
                NoteWidgetProvider.updateWidget(this, AppWidgetManager.getInstance(this), widgetId)
            }
            NoteWidgetProvider.ACT_FOLD_ALL -> {
                val repo = VaultRepository(this)
                val path = WidgetPrefs.resolveNote(this, widgetId, repo)
                val content = path?.let { repo.readNote(it) }
                if (content != null) {
                    // Same test as the header glyph: ⊖ collapses every section,
                    // ⊕ expands them all (and drops keys of vanished headings).
                    val blocks = MarkdownParser.parse(content)
                    val collapse = !Outline.anyCollapsed(
                        blocks, WidgetPrefs.getCollapsedHeadings(this, widgetId)
                    )
                    WidgetPrefs.setCollapsedHeadings(
                        this, widgetId,
                        if (collapse) Outline.headingKeys(blocks).toSet() else emptySet()
                    )
                }
                NoteWidgetProvider.updateWidget(this, AppWidgetManager.getInstance(this), widgetId)
            }
            NoteWidgetProvider.ACT_EDIT -> {
                startActivity(
                    Intent(this, EditorActivity::class.java)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                )
            }
        }
        finish()
    }
}

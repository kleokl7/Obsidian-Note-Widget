package com.kleanthi.obsidianwidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Log
import android.util.TypedValue
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.kleanthi.obsidianwidget.R
import com.kleanthi.obsidianwidget.core.BlockType
import com.kleanthi.obsidianwidget.core.InlineStyler
import com.kleanthi.obsidianwidget.core.MarkdownParser
import com.kleanthi.obsidianwidget.core.Outline
import com.kleanthi.obsidianwidget.core.QueryRows
import com.kleanthi.obsidianwidget.core.tasks.QueryEngine
import com.kleanthi.obsidianwidget.core.tasks.QueryParser

import com.kleanthi.obsidianwidget.vault.VaultRepository
import com.kleanthi.obsidianwidget.vault.VaultTaskIndex
import java.time.LocalDate

class NoteWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        NoteRemoteViewsFactory(
            applicationContext,
            intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        )
}

/** One list row: a line of the note, or a row of a ```tasks block's results. */
private sealed class WidgetRow {
    class Note(val row: Outline.Row) : WidgetRow()
    class Query(val row: QueryRows.Row) : WidgetRow()
}

class NoteRemoteViewsFactory(
    private val context: Context,
    private val appWidgetId: Int
) : RemoteViewsService.RemoteViewsFactory {

    private var rows: List<WidgetRow> = emptyList()
    private var palette: Palette = Themes.DARK
    private var fontSize: FontSize = FontSize.MEDIUM

    override fun onCreate() {}

    override fun onDataSetChanged() {
        palette = Themes.forWidget(context, appWidgetId)
        fontSize = WidgetPrefs.getFontSize(context, appWidgetId)
        val repo = VaultRepository(context)
        val path = WidgetPrefs.resolveNote(context, appWidgetId, repo)
        val content = path?.let { repo.readNote(it) }
        val blocks = content?.let { MarkdownParser.parse(it) } ?: emptyList()
        val noteRows = Outline.buildRows(
            blocks,
            expanded = WidgetPrefs.getExpanded(context, appWidgetId),
            collapsed = WidgetPrefs.getCollapsedHeadings(context, appWidgetId),
            hideDone = WidgetPrefs.getHideDone(context, appWidgetId),
        )

        // Queries read the cached index only; TaskIndexWorker keeps it current.
        var snap: VaultTaskIndex.Snapshot? = null
        val today = LocalDate.now()
        rows = noteRows.flatMap { r ->
            if (r.block.type != BlockType.QUERY) return@flatMap listOf(WidgetRow.Note(r))
            try {
                val s = snap ?: VaultTaskIndex(context).snapshot().also {
                    snap = it
                    TaskIndexWorker.request(context)
                }
                val status = if (s.complete) null else WidgetRow.Query(QueryRows.Row.Count(
                    if (s.total == 0) context.getString(R.string.query_indexing_start)
                    else context.getString(R.string.query_indexing, s.read, s.total)
                ))
                if (!s.complete && s.tasks.isEmpty()) return@flatMap listOfNotNull(status)
                val query = QueryParser.parse(r.block.text, path)
                val result = QueryEngine.run(query, s.tasks, today)
                listOfNotNull(status) +
                    QueryRows.build(result, query.hideOptions, today).map { WidgetRow.Query(it) }
            } catch (e: Exception) {
                Log.w("NoteWidget", "tasks query failed", e)
                listOf(WidgetRow.Query(QueryRows.Row.Warning("Couldn't run this query: ${e.message}")))
            }
        }
    }

    override fun getCount() = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        if (position !in rows.indices) return RemoteViews(context.packageName, R.layout.row_text)
        return when (val r = rows[position]) {
            is WidgetRow.Note -> noteRow(r.row, position)
            is WidgetRow.Query -> when (val q = r.row) {
                is QueryRows.Row.Task -> queryTaskRow(q)
                else -> queryInfoRow(q)
            }
        }
    }

    private val density get() = context.resources.displayMetrics.density

    private fun noteRow(row: Outline.Row, position: Int): RemoteViews {
        val b = row.block
        val rv: RemoteViews
        if (b.type == BlockType.TASK) {
            rv = RemoteViews(context.packageName, R.layout.row_task)
            rv.setTextViewText(R.id.task_checkbox, SpanMapper.taskGlyph(b.state))
            rv.setTextColor(R.id.task_checkbox, palette.accent)
            rv.setTextViewTextSize(R.id.task_checkbox, TypedValue.COMPLEX_UNIT_SP, fontSize.glyph)
            rv.setTextViewTextSize(R.id.task_text, TypedValue.COMPLEX_UNIT_SP, fontSize.body)

            val body = SpanMapper.toSpannable(InlineStyler.style(b.text), palette, strike = b.checked)
            val text: CharSequence = if (row.foldable) {
                val suffix = if (row.expanded) "  ▾" else "  ▸${row.hidden}"
                SpannableStringBuilder(body).append(suffix).apply {
                    setSpan(ForegroundColorSpan(palette.faint),
                        length - suffix.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else body
            rv.setTextViewText(R.id.task_text, text)
            rv.setTextColor(R.id.task_text, if (b.checked) palette.muted else palette.text)
            rv.setContentDescription(
                R.id.task_checkbox,
                context.getString(if (b.checked) R.string.widget_task_done else R.string.widget_task_open)
            )
            // setViewPadding sets all four sides — keep the XML's 4dp vertical padding.
            val pad = (4 * density).toInt()
            rv.setViewPadding(R.id.task_row, (b.indent * 16 * density).toInt(), pad, 0, pad)

            // Checkbox toggles done; task text folds/unfolds its children.
            rv.setOnClickFillInIntent(R.id.task_checkbox, Intent().apply {
                putExtra(NoteWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
                putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_TOGGLE)
                putExtra(NoteWidgetProvider.EXTRA_LINE, b.sourceLine)
                putExtra(NoteWidgetProvider.EXTRA_EXPECTED, b.text)
            })
            rv.setOnClickFillInIntent(R.id.task_text, Intent().apply {
                putExtra(NoteWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
                putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_FOLD)
                putExtra(NoteWidgetProvider.EXTRA_EXPECTED, b.text)
            })
        } else {
            rv = RemoteViews(context.packageName, R.layout.row_text)
            val body: CharSequence = if (b.type == BlockType.HEADING) {
                SpannableStringBuilder(SpanMapper.render(b, palette)).apply {
                    val decor = StringBuilder()
                    if (row.openTasks >= 0) decor.append("  (${row.openTasks})")
                    if (!row.expanded) decor.append("  ▸")
                    if (decor.isNotEmpty()) {
                        val start = length
                        append(decor)
                        setSpan(ForegroundColorSpan(palette.faint),
                            start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            } else SpanMapper.render(b, palette)
            rv.setTextViewText(R.id.block_text, body)
            rv.setTextColor(R.id.block_text, palette.text)
            rv.setTextViewTextSize(R.id.block_text, TypedValue.COMPLEX_UNIT_SP, fontSize.body)
            val pad = (3 * density).toInt()
            // Headings open a section: extra air above them (not for the first row)
            // gives the note its rhythm without divider lines.
            val topPad = if (b.type == BlockType.HEADING && position > 0) (10 * density).toInt() else pad
            rv.setViewPadding(R.id.block_text, (b.indent * 16 * density).toInt(), topPad, 0, pad)

            // Headings fold their section; other rows open the popup editor.
            rv.setOnClickFillInIntent(R.id.block_text, Intent().apply {
                putExtra(NoteWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
                if (b.type == BlockType.HEADING) {
                    putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_FOLD_HEAD)
                    putExtra(NoteWidgetProvider.EXTRA_EXPECTED, row.headKey)
                } else {
                    putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_EDIT)
                }
            })
        }
        return rv
    }

    /** A task found by a query: checkbox ticks it in its own note, text opens that note. */
    private fun queryTaskRow(q: QueryRows.Row.Task): RemoteViews {
        val t = q.task
        val rv = RemoteViews(context.packageName, R.layout.row_task)
        rv.setTextViewText(R.id.task_checkbox, SpanMapper.taskGlyph(t.statusSymbol))
        rv.setTextColor(R.id.task_checkbox, palette.accent)
        rv.setTextViewTextSize(R.id.task_checkbox, TypedValue.COMPLEX_UNIT_SP, fontSize.glyph)
        rv.setTextViewTextSize(R.id.task_text, TypedValue.COMPLEX_UNIT_SP, fontSize.body)

        val text = SpannableStringBuilder(SpanMapper.toSpannable(InlineStyler.style(q.text), palette, strike = q.done))
        if (q.meta.isNotEmpty()) {
            val start = text.length
            text.append("\n").append(q.meta)
            text.setSpan(ForegroundColorSpan(if (q.overdue) palette.accent else palette.faint),
                start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(RelativeSizeSpan(0.85f), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        rv.setTextViewText(R.id.task_text, text)
        rv.setTextColor(R.id.task_text, if (q.done) palette.muted else palette.text)
        rv.setContentDescription(
            R.id.task_checkbox,
            context.getString(if (q.done) R.string.widget_task_done else R.string.widget_task_open)
        )
        val pad = (4 * density).toInt()
        rv.setViewPadding(R.id.task_row, 0, pad, 0, pad)

        rv.setOnClickFillInIntent(R.id.task_checkbox, Intent().apply {
            putExtra(NoteWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
            putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_TOGGLE_TASK)
            putExtra(NoteWidgetProvider.EXTRA_PATH, t.path)
            putExtra(NoteWidgetProvider.EXTRA_LINE, t.lineNumber)
            putExtra(NoteWidgetProvider.EXTRA_EXPECTED, t.originalMarkdown)
        })
        rv.setOnClickFillInIntent(R.id.task_text, Intent().apply {
            putExtra(NoteWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
            putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_OPEN_NOTE)
            putExtra(NoteWidgetProvider.EXTRA_PATH, t.path)
        })
        return rv
    }

    private fun queryInfoRow(q: QueryRows.Row): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.row_text)
        val s: CharSequence
        var top = 3
        var color = palette.faint
        when (q) {
            is QueryRows.Row.Group -> {
                s = SpannableString(q.text).apply {
                    setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (q.level == 0) setSpan(RelativeSizeSpan(1.05f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                color = palette.heading; top = 8
            }
            is QueryRows.Row.Warning -> {
                s = SpannableString("⚠ ${q.text}").apply {
                    setSpan(StyleSpan(Typeface.ITALIC), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                color = palette.muted
            }
            is QueryRows.Row.Count -> s = SpannableString(q.text).apply {
                setSpan(RelativeSizeSpan(0.85f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            else -> {
                s = SpannableString(context.getString(R.string.query_no_matches))
                color = palette.muted
            }
        }
        rv.setTextViewText(R.id.block_text, s)
        rv.setTextColor(R.id.block_text, color)
        rv.setTextViewTextSize(R.id.block_text, TypedValue.COMPLEX_UNIT_SP, fontSize.body)
        val pad = (3 * density).toInt()
        val indent = if (q is QueryRows.Row.Group) (q.level * 12 * density).toInt() else 0
        rv.setViewPadding(R.id.block_text, indent, (top * density).toInt(), 0, pad)
        rv.setOnClickFillInIntent(R.id.block_text, Intent().apply {
            putExtra(NoteWidgetProvider.EXTRA_WIDGET_ID, appWidgetId)
            putExtra(NoteWidgetProvider.EXTRA_ACTION, NoteWidgetProvider.ACT_EDIT)
        })
        return rv
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount() = 2
    override fun getItemId(position: Int) = position.toLong()
    override fun hasStableIds() = false
    override fun onDestroy() {}
}

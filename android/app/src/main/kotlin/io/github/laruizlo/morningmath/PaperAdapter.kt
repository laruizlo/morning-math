package io.github.laruizlo.morningmath

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

sealed interface Row {
    data class Heading(val date: LocalDate) : Row
    data class Entry(val paper: Paper) : Row
}

class PaperAdapter(
    private val context: Context,
    private val onOpen: (Paper) -> Unit,
    private val onShare: (Paper) -> Unit,
    private val onStar: (Paper, Boolean) -> Unit,
) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
    private val expanded = HashSet<String>()
    private var rows = emptyList<Row>()
    private var saved = emptySet<String>()

    fun show(rows: List<Row>, saved: Set<String>) {
        this.rows = rows
        this.saved = saved
        notifyDataSetChanged()
    }

    override fun getCount() = rows.size
    override fun getItem(position: Int) = rows[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getViewTypeCount() = 2
    override fun getItemViewType(position: Int) = if (rows[position] is Row.Heading) 0 else 1

    // Each row's views handle their own taps, so the list itself has nothing to select.
    override fun areAllItemsEnabled() = false
    override fun isEnabled(position: Int) = false

    override fun getView(position: Int, recycled: View?, parent: ViewGroup): View = when (val row = rows[position]) {
        is Row.Heading -> (recycled ?: inflater.inflate(R.layout.row_day, parent, false)).also {
            (it as TextView).text = row.date.format(dates)
        }
        is Row.Entry -> (recycled ?: inflater.inflate(R.layout.row_paper, parent, false)).also { bind(it, row.paper) }
    }

    private fun bind(view: View, paper: Paper) {
        view.setOnClickListener { onOpen(paper) }
        view.setOnLongClickListener { onShare(paper); true }
        view.findViewById<TextView>(R.id.title).text = plainTex(paper.title)
        view.findViewById<TextView>(R.id.byline).text = byline(paper)
        view.findViewById<TextView>(R.id.duplicate)
            .showIfAny(paper.duplicateOf?.let { context.getString(R.string.possible_duplicate, plainTex(it)) })
        view.findViewById<TextView>(R.id.summary).showIfAny(paper.summary?.let(::plainTex))

        val open = paper.link in expanded
        val toggle = view.findViewById<TextView>(R.id.toggle)
        toggle.showIfAny(paper.abstract?.let { context.getString(if (open) R.string.abstract_hide else R.string.abstract_show) })
        toggle.setOnClickListener {
            if (open) expanded -= paper.link else expanded += paper.link
            notifyDataSetChanged()
        }
        view.findViewById<TextView>(R.id.abstract_text).showIfAny(paper.abstract?.takeIf { open }?.let(::plainTex))

        val isSaved = paper.link in saved
        val star = view.findViewById<ImageButton>(R.id.star)
        star.setImageResource(if (isSaved) R.drawable.ic_star_filled else R.drawable.ic_star)
        star.contentDescription = context.getString(if (isSaved) R.string.unsave else R.string.save)
        star.setOnClickListener { onStar(paper, !isSaved) }
    }

    private fun byline(paper: Paper): String {
        val names = paper.authors.take(4).joinToString(", ")
        val authors = if (paper.authors.size > 4) context.getString(R.string.and_others, names) else names
        return listOf(authors, paper.source).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    private fun TextView.showIfAny(value: String?) {
        text = value
        visibility = if (value == null) View.GONE else View.VISIBLE
    }
}

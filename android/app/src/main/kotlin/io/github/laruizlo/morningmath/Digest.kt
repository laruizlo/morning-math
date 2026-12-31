package io.github.laruizlo.morningmath

import org.json.JSONArray
import org.json.JSONObject
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import java.time.LocalDate

data class Paper(
    val title: String,
    val link: String,
    val source: String,
    val authors: List<String>,
    val abstract: String?,
    val summary: String?,
    val duplicateOf: String?,
) {
    /** What [Search] looks in, as it is shown. Separate lines keep a phrase from running across two of them. */
    val searchable: String by lazy {
        (listOf(title) + authors + listOfNotNull(summary, abstract)).joinToString("\n") { searchable(plainTex(it)) }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("title", title)
        .put("link", link)
        .put("source", source)
        .put("authors", JSONArray(authors))
        .putOpt("abstract", abstract)
        .putOpt("summary", summary)
        .putOpt("duplicateOf", duplicateOf)

    companion object {
        fun fromJson(json: JSONObject): Paper {
            val authors = json.getJSONArray("authors")
            return Paper(
                title = json.getString("title"),
                link = json.getString("link"),
                source = json.getString("source"),
                authors = List(authors.length()) { authors.getString(it) },
                abstract = json.optional("abstract"),
                summary = json.optional("summary"),
                duplicateOf = json.optional("duplicateOf"),
            )
        }

        private fun JSONObject.optional(key: String) = if (has(key)) getString(key) else null
    }
}

data class Day(val date: LocalDate, val papers: List<Paper>)

/** Reads a day's file as Morning Math's `markdown` channel writes it: YAML front matter and no body. */
fun parseDay(date: LocalDate, text: String): Day {
    val frontMatter = text.removePrefix("---\n").substringBefore("\n---\n")
    val data = Load(LoadSettings.builder().build()).loadFromString(frontMatter) as Map<*, *>
    val items = data["items"] as? List<*> ?: emptyList<Any>()
    return Day(date, items.map { paper(it as Map<*, *>) })
}

private fun paper(item: Map<*, *>): Paper {
    fun text(key: String) = item[key]?.toString()?.takeIf { it.isNotBlank() }
    return Paper(
        title = requireNotNull(text("title")) { "an item has no title" },
        link = requireNotNull(text("link")) { "an item has no link" },
        source = text("source").orEmpty(),
        authors = (item["authors"] as? List<*>).orEmpty().map { it.toString() },
        abstract = text("abstract"),
        summary = text("summary"),
        duplicateOf = (item["duplicate_of"] as? Map<*, *>)?.get("title")?.toString(),
    )
}

package io.github.laruizlo.morningmath

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.common.FlowStyle
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.NodeEvent
import org.snakeyaml.engine.v2.exceptions.Mark
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode

/** What the app can change about a source. Its other settings are kept as they are. */
data class SourceSettings(
    val name: String,
    val type: String,
    val any: List<String> = emptyList(),
    val all: List<String> = emptyList(),
    val none: List<String> = emptyList(),
    val authors: List<String> = emptyList(),
    /** arXiv's `categories` or Hexagon's `feeds`; empty for other types. */
    val subjects: List<String> = emptyList(),
) {
    val subjectsKey get() = SUBJECTS_KEYS[type]

    companion object {
        private val SUBJECTS_KEYS = mapOf("arxiv" to "categories", "hexagon" to "feeds")

        /** The sources the app can add, with the name each gets and the subjects it starts with. */
        val NEW = listOf(
            SourceSettings("ePrint", "iacr-eprint"),
            SourceSettings("arXiv", "arxiv", subjects = listOf("cs.CR")),
            SourceSettings("Hexagon", "hexagon", subjects = listOf("all")),
        )
    }
}

/**
 * Morning Math's config file. Changes are made in the text itself, so that comments and settings the
 * app doesn't know stay. Only the sources that change are written anew, without the comments inside them.
 */
class DigestConfig(val text: String) {
    private val data = read(text)
    private val sourceMaps = (data["sources"] as List<*>).map { it.asMap() }

    /** `daily`, `weekly` or a cron string. */
    val schedule: String = data["schedule"]?.toString() ?: "daily"

    val sources: List<SourceSettings> = sourceMaps.map { source ->
        val filter = source["filter"].asMap()
        val keywords = filter["keywords"].asMap()
        val type = source["type"].toString()
        val settings = SourceSettings(
            name = source["name"].toString(),
            type = type,
            any = keywords["any"].asStrings(),
            all = keywords["all"].asStrings(),
            none = keywords["none"].asStrings(),
            authors = filter["authors"].asStrings(),
        )
        settings.copy(subjects = settings.subjectsKey?.let { source[it].asStrings() }.orEmpty())
    }

    fun withSchedule(schedule: String): DigestConfig {
        if (schedule == this.schedule) return this
        val old = root().value("schedule")
        val edit = if (old != null) {
            Edit(at(old.startMark.get()), at(old.endMark.get()), scalar(schedule))
        } else {
            val start = at(root().startMark.get())
            Edit(start, start, "schedule: ${scalar(schedule)}\n")
        }
        return edited(listOf(edit), data + ("schedule" to schedule))
    }

    /** Replaces the source with the same name. */
    fun withSource(settings: SourceSettings): DigestConfig {
        val position = positionOf(settings.name)
        if (sources[position] == settings) return this
        val updated = sourceMaps.toMutableList()
        updated[position] = updated[position].with(settings)
        return withSources(updated)
    }

    /** Adds a source to the channel of the first one. */
    fun plus(settings: SourceSettings): DigestConfig {
        require(sources.none { it.name == settings.name }) { "there already is a source named ${settings.name}" }
        val channel = sourceMaps.first()["channel"]
        val source = linkedMapOf<String, Any?>("name" to settings.name, "type" to settings.type, "channel" to channel)
        // arXiv's abstracts are free to republish. A channel that limits them has to name the source.
        return withSources(sourceMaps + source.with(settings)) { name, abstracts ->
            if (settings.type == "arxiv" && name == channel) abstracts + settings.name else abstracts
        }
    }

    fun minus(name: String): DigestConfig {
        require(sources.size > 1) { "a config needs at least one source" }
        // Channels may only name sources that exist.
        return withSources(sourceMaps.filterIndexed { i, _ -> i != positionOf(name) }) { _, abstracts -> abstracts - name }
    }

    private fun positionOf(name: String) =
        sources.indexOfFirst { it.name == name }.also { require(it >= 0) { "there is no source named $name" } }

    private fun withSources(
        updated: List<Map<String, Any?>>,
        abstractsFor: (channel: String, abstracts: List<String>) -> List<String> = { _, abstracts -> abstracts },
    ): DigestConfig {
        val list = root().value("sources") as SequenceNode
        require(list.flowStyle == FlowStyle.BLOCK) { "the sources are not written as a list with dashes" }
        val edits = mutableListOf<Edit>()

        // Sources can share a block: one marks it with &name, and others refer to it with *name.
        // When the one that marks it changes, the others get their own copy, so that they stay the same.
        val events = Parse(SETTINGS).parseString(text).toList()
        val marked = events.filter { it is NodeEvent && it !is AliasEvent && it.anchor.isPresent }.map { at(it.startMark.get()) }
        val references = events.filterIsInstance<AliasEvent>().map { at(it.startMark.get()) }
        val blocks = list.value.map { at(it.startMark.get()) until endOf(it) }
        val replacements = sources.map { source -> updated.find { it["name"].toString() == source.name } }
        val markLost = blocks.indices.any { i -> replacements[i] != sourceMaps[i] && marked.any { it in blocks[i] } }

        list.value.forEachIndexed { i, node ->
            val start = blocks[i].first
            val end = blocks[i].last + 1
            val new = replacements[i]
            if (new == null) {
                edits += Edit(startWithComments(start), minOf(end + 1, text.length), "")
            } else if (new != sourceMaps[i] || markLost && references.any { it in blocks[i] }) {
                edits += Edit(start, end, write(new, node.startMark.get().column))
            }
        }
        val last = list.value.last()
        for (new in updated.filter { source -> sources.none { it.name == source["name"].toString() } }) {
            val column = last.startMark.get().column
            val dash = " ".repeat(column - 2) + "- "
            edits += Edit(endOf(last), endOf(last), "\n\n" + dash + write(new, column))
        }

        val channels = data["channels"].asMap().mapValues { (name, value) ->
            val channel = value.asMap()
            if (channel["abstracts"] == null) return@mapValues value
            val old = channel["abstracts"].asStrings()
            val new = abstractsFor(name, old)
            if (new != old) {
                val node = ((root().value("channels") as MappingNode).value(name) as MappingNode).value("abstracts")!!
                edits += Edit(at(node.startMark.get()), endOf(node), flow(new))
            }
            channel + ("abstracts" to new)
        }
        return edited(edits, data + ("sources" to updated) + ("channels" to channels))
    }

    private class Edit(val start: Int, val end: Int, val text: String)

    /** Makes the edits, and checks that the result says what it should before anyone uses it. */
    private fun edited(edits: List<Edit>, expected: Map<String, Any?>): DigestConfig {
        val result = StringBuilder(text)
        for (edit in edits.sortedByDescending { it.start }) result.replace(edit.start, edit.end, edit.text)
        check(read(result.toString()) == expected) { "the config could not be changed safely" }
        return DigestConfig(result.toString())
    }

    private fun root() = Compose(SETTINGS).composeString(text).get() as MappingNode

    private fun MappingNode.value(key: String): Node? =
        value.find { (it.keyNode as? ScalarNode)?.value == key }?.valueNode

    /** Marks count code points, and strings count UTF-16 units. */
    private fun at(mark: Mark) = text.offsetByCodePoints(0, mark.index)

    /** Where a node's own text ends. YAML counts the blank lines and comments after a block as part of it. */
    private fun endOf(node: Node): Int {
        var end = at(node.endMark.get())
        while (true) {
            val lineStart = text.lastIndexOf('\n', end - 1) + 1
            val line = text.substring(lineStart, end).trim()
            if (line.isNotEmpty() && !line.startsWith("#") || lineStart == 0) return end
            end = lineStart - 1
        }
    }

    /** Where a list item's line starts, or the comment lines right above it. */
    private fun startWithComments(item: Int): Int {
        var start = text.lastIndexOf('\n', item - 1) + 1
        while (start > 0) {
            val above = text.lastIndexOf('\n', start - 2) + 1
            if (!text.substring(above, start).trim().startsWith("#")) break
            start = above
        }
        return start
    }

    private companion object {
        val SETTINGS: LoadSettings = LoadSettings.builder().build()
        const val LINE = 100

        /** Words that need no quotes. Some of them would still be read as something else, so those get quotes. */
        val PLAIN = Regex("[A-Za-z][\\w./*+’-]*( [\\w./*+’-]+)*")
        val SPECIAL = setOf("true", "false", "yes", "no", "on", "off", "y", "n", "null")

        fun read(text: String): Map<String, Any?> = Load(SETTINGS).loadFromString(text).asMap()

        fun Any?.asMap(): Map<String, Any?> = (this as? Map<*, *>).orEmpty().entries.associate { it.key.toString() to it.value }

        fun Any?.asStrings(): List<String> = (this as? List<*>).orEmpty().map { it.toString() }

        fun Map<String, Any?>.with(settings: SourceSettings): Map<String, Any?> {
            val filter = this["filter"].asMap()
            val keywords = mapOf("any" to settings.any, "all" to settings.all, "none" to settings.none)
                .filterValues { it.isNotEmpty() }
            return this
                .put(settings.subjectsKey, settings.subjects)
                .put("filter", filter.put("keywords", keywords).put("authors", settings.authors))
        }

        /** Sets a value, or takes it out when it is empty. */
        private fun Map<String, Any?>.put(key: String?, value: Any): Map<String, Any?> = when {
            key == null -> this
            value is Collection<*> && value.isEmpty() || value is Map<*, *> && value.isEmpty() -> this - key
            else -> this + (key to value)
        }

        /** Writes a mapping whose first line is already indented. */
        fun write(map: Map<*, *>, indent: Int): String = map.entries.joinToString("\n" + " ".repeat(indent)) { (key, value) ->
            val inner = indent + 2
            val newLine = "\n" + " ".repeat(inner)
            "${scalar(key)}:" + when {
                value is Map<*, *> && value.isNotEmpty() -> newLine + write(value, inner)
                value is List<*> && value.isNotEmpty() && flow(value).length > LINE ->
                    value.joinToString("") { "$newLine- ${scalar(it)}" }
                value is Map<*, *> -> " {}"
                value is List<*> -> " " + flow(value)
                else -> " " + scalar(value)
            }
        }

        fun flow(list: List<*>) = list.joinToString(", ", "[", "]") { scalar(it) }

        fun scalar(value: Any?): String {
            if (value == null || value is Number || value is Boolean) return value.toString()
            val text = value.toString()
            require(text.none { it.isISOControl() }) { "text can't contain line breaks" }
            return if (PLAIN.matches(text) && text.lowercase() !in SPECIAL) text else "'${text.replace("'", "''")}'"
        }
    }
}

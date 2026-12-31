package io.github.laruizlo.morningmath

import java.text.Normalizer

/**
 * Finds the papers that have every keyword in their title, authors, summary or abstract. Capitals,
 * accents and hyphens don't matter, and a keyword matches the start of a word, so `latt` finds
 * lattices. Words in quotes must follow each other.
 */
class Search(query: String) {
    private val keywords = KEYWORD.findAll(query)
        .map { searchable(it.groupValues[1].ifEmpty { it.value }) }
        .filter { it.isNotBlank() }
        .toList()

    fun matches(paper: Paper) = keywords.all { it in paper.searchable }

    private companion object {
        /** A phrase in quotes, where the closing quote may not be typed yet, or a word. */
        val KEYWORD = Regex("""["“”]([^"“”]+)["“”]?|[^\s"“”]+""")
    }
}

/** Lowercase words without accents, each after one space, so that a space marks where a word starts. */
fun searchable(text: String): String =
    " " + Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "").lowercase().replace(SEPARATORS, " ").trim()

private val MARKS = Regex("""\p{M}+""")
private val SEPARATORS = Regex("""[^\p{L}\p{N}]+""")

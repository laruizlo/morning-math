package io.github.laruizlo.morningmath

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchTest {
    private val paper = Paper(
        title = "Post-Quantum Signatures from \$\\mathbb{Z}_q\$ Lattices",
        link = "https://eprint.iacr.org/2026/1",
        source = "ePrint",
        authors = listOf("Ana Pérez", "Bo Li"),
        abstract = "We show a string bound of \$O(\\log n)\$.",
        summary = "A shorter proof.",
        duplicateOf = null,
    )

    private fun check(matches: Boolean, vararg queries: String) =
        queries.forEach { assertEquals(it, matches, Search(it).matches(paper)) }

    @Test
    fun findsKeywordsInEveryPart() = check(true, "signatures", "li", "shorter", "bound", "log n", "Z_q")

    @Test
    fun needsEveryKeywordInAnyOrder() {
        check(true, "lattices perez proof")
        check(false, "lattices isogeny")
    }

    @Test
    fun ignoresCapitalsAccentsAndHyphens() = check(true, "LATTICES", "perez", "Pérez", "post quantum", "post-quantum")

    @Test
    fun matchesTheStartOfWords() {
        check(true, "latt")
        check(false, "ring", "attices")
    }

    @Test
    fun keepsPhrasesTogether() {
        check(true, "\"quantum signatures\"", "“quantum signatures”", "\"quantum sig")
        check(false, "\"signatures quantum\"", "signatures-quantum", "\"perez bo\"")
    }

    @Test
    fun showsEverythingWithoutKeywords() = check(true, "", "  ", "\"", "\"\"", "-")
}

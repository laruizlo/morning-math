package io.github.laruizlo.morningmath

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** What Morning Math's `markdown` channel writes, including the quoting that its YAML writer picks. */
val DAY = """
    ---
    title: Morning Math, 24 December 2026
    date: 2026-12-24
    items:
    - title: Fully Homomorphic Encryption from Reed–Muller LPN
      link: https://eprint.iacr.org/2026/3557
      source: ePrint
      authors:
      - Ana Pérez
      - Bo Li
    - title: 'Lattices: what''s new'
      link: https://arxiv.org/abs/2612.38191
      source: arXiv
      authors: []
      abstract: 'We show: ${'$'}q^8${'$'} is enough.'
      summary: A shorter proof.
      score: 8
      duplicate_of:
        title: Lattices
        link: https://eprint.iacr.org/2026/1
    ---

""".trimIndent()

class DigestTest {
    private val day = parseDay(LocalDate.of(2026, 12, 24), DAY)

    @Test
    fun readsEveryField() {
        assertEquals(2, day.papers.size)
        val (first, second) = day.papers
        assertEquals("Fully Homomorphic Encryption from Reed–Muller LPN", first.title)
        assertEquals(listOf("Ana Pérez", "Bo Li"), first.authors)
        assertNull(first.abstract)
        assertEquals("Lattices: what's new", second.title)
        assertEquals("We show: \$q^8\$ is enough.", second.abstract)
        assertEquals("A shorter proof.", second.summary)
        assertEquals("Lattices", second.duplicateOf)
    }
}

class TexTest {
    private fun check(expected: String, tex: String) = assertEquals(expected, plainTex(tex))

    @Test
    fun convertsMath() {
        check("needs O(n log n) gates", "needs \$O(n \\log n)\$ gates")
        check("over ℤ/qℤ and 𝔽₂", "over \$\\mathbb{Z}/q\\mathbb{Z}\$ and \$\\mathbb{F}_2\$")
        check("2⁻¹²⁸ or x^(a/b)", "\$2^{-128}\$ or \\(x^{\\frac{a}{b}}\\)")
        check("λ ≤ √(n+1)", "\$\\lambda \\leq \\sqrt{n+1}\$")
        check("αx", "\$\\alpha x\$")
        check("unknowncommand", "\$\\unknowncommand\$")
        check("{0,1}ⁿ", "\$\\{0,1\\}^n\$")
    }

    @Test
    fun leavesOtherTextAlone() {
        for (text in listOf("from \$5 to \$10", "L[1/2, 2] and N=2^10", "a_b \\ c", "one \$ sign", "\$ x \$")) check(text, text)
    }

    @Test
    fun survivesBrokenTex() {
        for (tex in listOf("\$\\frac{a\$", "\$x^\$", "\$}{\$", "\$\\sqrt\$", "\$a\\\$")) plainTex(tex)
    }
}

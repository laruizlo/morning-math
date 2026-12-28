package io.github.laruizlo.morningmath

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Has what makes editing hard: comments, a shared filter, and settings the app doesn't know. */
val CONFIG = """
    # What the page shows.
    schedule: daily

    channels:
      # Only arXiv allows abstracts.
      site: { type: markdown, path: _morning_math, abstracts: [arXiv] }

    sources:
      - name: ePrint
        type: iacr-eprint
        channel: site
        filter: &topics
          keywords: { any: [lattice, FHE], none: [survey] }

      - name: arXiv
        type: arxiv
        categories: [cs.CR]
        channel: site
        filter: *topics

      # Hexagon has no cryptography section 𝔽.
      - name: Hexagon
        type: hexagon
        feeds: [all]
        channel: site
        filter:
          interest: "new attacks: all"
          min_score: 4
          keywords:
            any:
              # cryptography
              - cryptograph*
              - Shor’s algorithm # not plain "Shor"

    # The end.

""".trimIndent()

class DigestConfigTest {
    private val config = DigestConfig(CONFIG)
    private val eprint = config.sources[0]
    private val hexagon = config.sources[2]

    @Test
    fun readsTheSources() {
        assertEquals("daily", config.schedule)
        assertEquals(listOf("ePrint", "arXiv", "Hexagon"), config.sources.map { it.name })
        assertEquals(listOf("lattice", "FHE"), config.sources[1].any)
        assertEquals(listOf("cs.CR"), config.sources[1].subjects)
        assertEquals(listOf("cryptograph*", "Shor’s algorithm"), hexagon.any)
    }

    @Test
    fun changesOnlyTheSource() {
        val changed = config.withSource(hexagon.copy(any = listOf("Grover"), subjects = listOf("quant-ph")))
        val start = CONFIG.indexOf("- name: Hexagon")
        assertEquals(CONFIG.substring(0, start), changed.text.substring(0, start))
        assertTrue(changed.text.endsWith("\n\n# The end.\n"))
        assertTrue("min_score: 4" in changed.text && "interest: 'new attacks: all'" in changed.text)
        assertEquals(listOf("Grover"), changed.sources[2].any)
    }

    @Test
    fun aSharedFilterIsSplit() {
        val changed = config.withSource(eprint.copy(any = listOf("SNARK"), authors = listOf("Dan O'Neil")))
        assertEquals(listOf("SNARK"), changed.sources[0].any)
        assertEquals(listOf("Dan O'Neil"), changed.sources[0].authors)
        assertEquals(config.sources.drop(1), changed.sources.drop(1))
        assertFalse("topics" in changed.text)
        assertTrue("# not plain" in changed.text)
    }

    @Test
    fun keepsWordsThatYamlReadsAsSomethingElse() {
        val words = listOf("no", "On", "2026", "1e3", "a: b", "a #b", "*x", "[x]", "it's", "\"q\"", "- x", "~", "ε-net", "x,y")
        val changed = config.withSource(eprint.copy(any = words, none = words.map { "$it and a long ending that fills the line" }))
        assertEquals(words, changed.sources[0].any)
        assertEquals(changed.sources, DigestConfig(changed.text).sources)
    }

    @Test
    fun canClearAFilter() {
        val changed = config.withSource(eprint.copy(any = emptyList(), none = emptyList()))
        assertTrue(changed.sources[0].any.isEmpty())
        assertEquals(listOf("survey"), changed.sources[1].none)
    }

    @Test
    fun removesAndAddsSources() {
        val without = config.minus("arXiv")
        assertEquals(listOf("ePrint", "Hexagon"), without.sources.map { it.name })
        assertTrue("abstracts: []" in without.text && "# Hexagon has no" in without.text)

        val again = without.plus(SourceSettings.NEW[1].copy(any = listOf("lattice")))
        assertEquals(listOf("ePrint", "Hexagon", "arXiv"), again.sources.map { it.name })
        assertTrue("abstracts: [arXiv]" in again.text && again.text.endsWith("\n\n# The end.\n"))

        assertFalse("# Hexagon has no" in config.minus("Hexagon").text)
        assertThrows(IllegalArgumentException::class.java) { without.minus("ePrint").minus("Hexagon") }
    }

    @Test
    fun changesTheSchedule() {
        val changed = config.withSchedule("0 6 * * 1-5")
        assertEquals(CONFIG.replace("schedule: daily", "schedule: '0 6 * * 1-5'"), changed.text)
        assertEquals("weekly", DigestConfig(CONFIG.replace("schedule: daily\n", "")).withSchedule("weekly").schedule)
        assertSame(config, config.withSchedule("daily"))
    }
}

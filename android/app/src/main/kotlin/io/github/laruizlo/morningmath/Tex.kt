package io.github.laruizlo.morningmath

/**
 * Turns the TeX in titles and abstracts into plain text: `$O(\log n)$` becomes `O(log n)`.
 * Only text between dollar signs or `\(` and `\)` changes. It covers what is common in abstracts,
 * and leaves the name of any command it doesn't know.
 */
fun plainTex(text: String): String =
    MATH.replace(text) { match -> convert(match.groupValues.drop(1).first { it.isNotEmpty() }).trim() }

// As in Pandoc, a dollar sign next to a space, or before a digit, is money and not math.
private val MATH = Regex("""\$\$(.+?)\$\$|\$(?=\S)([^$]*[^$\s])\$(?!\d)|\\\((.+?)\\\)|\\\[(.+?)\\]""")

private fun convert(tex: String): String {
    val out = StringBuilder()
    var i = 0

    /** Reads what a command or script applies to: a group in braces, a command, or one character. */
    fun argument(): String {
        while (i < tex.length && tex[i] == ' ') i++
        if (i >= tex.length) return ""
        val start = i
        if (tex[i] == '{') {
            var depth = 0
            while (i < tex.length) {
                if (tex[i] == '{') depth++
                if (tex[i] == '}' && --depth == 0) break
                i++
            }
            val group = tex.substring(start + 1, i)
            i++
            return convert(group)
        }
        i++
        if (tex[start] == '\\') while (i < tex.length && tex[i].isAsciiLetter()) i++
        return convert(tex.substring(start, i))
    }

    while (i < tex.length) {
        val c = tex[i++]
        when (c) {
            '{', '}' -> {}
            '~' -> out.append(' ')
            '^' -> out.append(script(argument(), SUPERSCRIPTS, '^'))
            '_' -> out.append(script(argument(), SUBSCRIPTS, '_'))
            '\\' -> {
                val start = i
                while (i < tex.length && tex[i].isAsciiLetter()) i++
                if (i == start) {
                    if (i < tex.length) out.append(if (tex[i] in ",;: ") " " else if (tex[i] == '!') "" else tex[i])
                    i++
                    continue
                }
                when (val name = tex.substring(start, i)) {
                    "frac", "tfrac", "dfrac" -> out.append(grouped(argument())).append('/').append(grouped(argument()))
                    "sqrt" -> out.append('√').append(grouped(argument()))
                    "mathbb" -> out.append(argument().map { DOUBLE_STRUCK[it] ?: it.toString() }.joinToString(""))
                    in WRAPPERS -> out.append(argument())
                    in IGNORED -> {}
                    else -> {
                        out.append(SYMBOLS[name] ?: name)
                        // In "\alpha x" the space only ends the name, but "\log n" needs it.
                        if (name in GREEK && tex.getOrNull(i) == ' ' && tex.getOrNull(i + 1)?.isLetterOrDigit() == true) i++
                    }
                }
            }
            else -> out.append(c)
        }
    }
    return out.toString()
}

private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

private fun grouped(text: String) = if (text.length > 1 && !text.all { it.isLetterOrDigit() }) "($text)" else text

private fun script(text: String, letters: Map<Char, Char>, mark: Char) = when {
    text.isEmpty() -> ""
    text.all { it in letters } -> text.map { letters.getValue(it) }.joinToString("")
    else -> "$mark${grouped(text)}"
}

private fun pairs(from: String, to: String) = from.zip(to).toMap()

private val SUPERSCRIPTS = pairs("0123456789+-=()niabcdefghjklmoprstuvwxyz", "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱᵃᵇᶜᵈᵉᶠᵍʰʲᵏˡᵐᵒᵖʳˢᵗᵘᵛʷˣʸᶻ") + ('*' to '*') + ('′' to '′')
private val SUBSCRIPTS = pairs("0123456789+-=()aehijklmnoprstuvx", "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ")
private val DOUBLE_STRUCK = mapOf(
    'C' to "ℂ", 'F' to "𝔽", 'G' to "𝔾", 'H' to "ℍ", 'N' to "ℕ", 'P' to "ℙ", 'Q' to "ℚ", 'R' to "ℝ", 'Z' to "ℤ",
)
private val WRAPPERS = setOf("mathrm", "mathsf", "mathcal", "mathbf", "mathfrak", "mathit", "mathtt", "mathscr", "text", "textsf", "textrm", "textbf", "textit", "texttt", "operatorname", "boldsymbol", "bm")
private val IGNORED = setOf("left", "right", "big", "Big", "bigl", "bigr", "Bigl", "Bigr", "displaystyle", "limits")
private val GREEK = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ",
    "eta" to "η", "theta" to "θ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ",
    "pi" to "π", "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ",
    "omega" to "ω", "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π",
    "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω", "ell" to "ℓ", "infty" to "∞", "partial" to "∂",
)
private val SYMBOLS = GREEK + mapOf(
    "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠", "approx" to "≈", "equiv" to "≡",
    "sim" to "∼", "cong" to "≅", "ll" to "≪", "gg" to "≫", "times" to "×", "cdot" to "·", "pm" to "±", "oplus" to "⊕",
    "otimes" to "⊗", "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "cup" to "∪", "cap" to "∩",
    "to" to "→", "rightarrow" to "→", "mapsto" to "↦", "sum" to "∑", "prod" to "∏", "int" to "∫", "forall" to "∀",
    "exists" to "∃", "ldots" to "…", "dots" to "…", "cdots" to "⋯", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈",
    "rceil" to "⌉", "langle" to "⟨", "rangle" to "⟩", "mid" to "|", "setminus" to "∖", "circ" to "∘", "star" to "*",
    "ast" to "*", "prime" to "′", "quad" to " ", "qquad" to " ",
)

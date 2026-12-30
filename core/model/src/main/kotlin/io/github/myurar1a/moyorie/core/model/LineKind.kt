package io.github.myurar1a.moyorie.core.model

/** Coarse line category used for map line styling (JR / Shinkansen / other). */
enum class LineKind {
    JR,
    SHINKANSEN,
    OTHER,
}

/**
 * Classifies a line for map styling. Deliberately conservative: a false
 * JR/Shinkansen hit recolors a private line, while a miss only keeps the
 * default style, so ambiguous names fall back to [LineKind.OTHER].
 *
 * Rules (first match wins):
 * 1. Line name contains 「新幹線」 -> [LineKind.SHINKANSEN].
 * 2. Company is a JR group company (「JR…」, 「…旅客鉄道」, 「日本貨物鉄道」)
 *    -> [LineKind.JR].
 * 3. Line name starts with 「JR」/「ＪＲ」 (e.g. JR山手線, JR函館本線)
 *    -> [LineKind.JR].
 * 4. Otherwise [LineKind.OTHER]. In particular a bare conventional-line
 *    name such as 「東海道本線」 or 「山手線」 without company information
 *    is NOT guessed as JR.
 */
fun classifyLineKind(lineName: String, companyName: String?): LineKind {
    val line = lineName.trim()
    if (line.contains("新幹線")) return LineKind.SHINKANSEN

    val company = companyName?.trim().orEmpty()
    if (company.isNotEmpty()) {
        val normalizedCompany = normalizeJrPrefix(company)
        if (normalizedCompany == "JR" ||
            normalizedCompany.startsWith("JR") ||
            company.contains("旅客鉄道") ||
            company == "日本貨物鉄道"
        ) {
            return LineKind.JR
        }
    }

    if (normalizeJrPrefix(line).startsWith("JR")) return LineKind.JR
    return LineKind.OTHER
}

/** Folds full-width ＪＲ and letter case so prefix checks are stable. */
private fun normalizeJrPrefix(text: String): String =
    text.replace("Ｊ", "J").replace("Ｒ", "R").replace("ｊ", "j").replace("ｒ", "r")
        .uppercase()

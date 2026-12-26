package com.hongguo.i18n

import java.util.Locale

/**
 * Display-time translation. Chinese is the source and default language: the app keeps
 * building and comparing Chinese strings, and only what is shown on screen is translated.
 * English entries live in resources/i18n/en.tsv as "Chinese<TAB>English";
 * {0}, {1}... stand for runtime values and may be reordered in the English text.
 */
object Translator {
    private class Template(val regex: Regex, val slots: List<Int>, val english: String, val weight: Int)

    private val exact = HashMap<String, String>()
    private val templates = ArrayList<Template>()
    private val cache = object : LinkedHashMap<String, String>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > 600
    }
    private val slot = Regex("\\{(\\d)\\}")
    private val number = Regex("[0-9.,:]+")
    private val largeNumber = Regex("([0-9]+(?:\\.[0-9]+)?) ?([万亿])(.*)", RegexOption.DOT_MATCHES_ALL)
    private val separator = Regex("\\s*·\\s*")
    private val chinese = Regex("[\\u4e00-\\u9fff，。（）《》「」；]")

    init {
        val stream = Translator::class.java.classLoader?.getResourceAsStream("i18n/en.tsv")
        stream?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
            lines.forEach { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) add(unescape(line.substring(0, tab)), unescape(line.substring(tab + 1)))
            }
        }
        templates.sortByDescending { it.weight }
    }

    private fun unescape(text: String) =
        Regex("\\\\(.)").replace(text) { if (it.groupValues[1] == "n") "\n" else it.groupValues[1] }

    private fun add(source: String, english: String) {
        val matches = slot.findAll(source).toList()
        if (matches.isEmpty()) {
            exact[source] = english
            return
        }
        val pattern = StringBuilder()
        var last = 0
        var weight = 0
        matches.forEach { match ->
            val literal = source.substring(last, match.range.first)
            weight += literal.trim().length
            if (literal.isNotEmpty()) pattern.append(Regex.escape(literal))
            pattern.append("(.*?)")
            last = match.range.last + 1
        }
        val tail = source.substring(last)
        weight += tail.trim().length
        if (tail.isNotEmpty()) pattern.append(Regex.escape(tail))
        templates += Template(
            Regex(pattern.toString(), RegexOption.DOT_MATCHES_ALL),
            matches.map { it.groupValues[1].toInt() },
            english,
            weight,
        )
    }

    val isEnglish: Boolean get() = Locale.getDefault().language == "en"

    fun translate(text: String): String {
        if (!isEnglish || !chinese.containsMatchIn(text)) return text
        return synchronized(cache) { cache[text] ?: lookup(text, 0).also { cache[text] = it } }
    }

    private fun lookup(text: String, depth: Int): String {
        exact[text]?.let { return it }
        if (depth > 3 || !chinese.containsMatchIn(text)) return text
        largeNumber.matchEntire(text)?.let { match ->
            val (value, unit, rest) = match.destructured
            var amount = value.toDouble() * if (unit == "亿") 1e8 else 1e4
            val suffix = when {
                amount >= 1e9 -> "B".also { amount /= 1e9 }
                amount >= 1e6 -> "M".also { amount /= 1e6 }
                else -> "K".also { amount /= 1e3 }
            }
            val shown = String.format(Locale.US, "%.1f", amount).removeSuffix(".0")
            val tail = lookup(rest, depth + 1)
            return shown + suffix + if (tail.firstOrNull()?.isLetter() == true) " " + tail.lowercase(Locale.US) else tail
        }
        for (template in templates) {
            val values = template.regex.matchEntire(text)?.groupValues?.drop(1) ?: continue
            // A one-character template such as "{0}集" must not rewrite drama titles.
            if (template.weight <= 1 && values.any { !number.matches(it) && it !in exact }) continue
            if (template.weight <= 3 && values.any { '·' in it }) continue
            return slot.replace(template.english) { placeholder ->
                val index = template.slots.indexOf(placeholder.groupValues[1].toInt())
                if (index < 0) "" else lookup(values[index], depth + 1)
            }
        }
        // Lines assembled from several labels, e.g. "真人剧 · 全 80 集".
        val parts = text.split(separator)
        if (parts.size > 1) return parts.joinToString(" · ") { lookup(it, depth + 1) }
        return text
    }
}

/** Translates [text] for display; returns it unchanged unless the device language is English. */
@Suppress("UNCHECKED_CAST")
fun <T : String?> tr(text: T): T = (text?.let { Translator.translate(it) }) as T

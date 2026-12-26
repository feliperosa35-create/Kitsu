package com.example.procam

/**
 * Pure Kotlin catalog: no Android context or static initialization required by the
 * default Portuguese UI. Regex uses ICU-compatible literal braces (both escaped).
 */
internal class TranslationCatalog(entries: Map<String, String>) {
    private val tokens = Regex("""\{(\d+)\}""")
    private val separator = Regex("""(\n|  ⌄|[ ]+[·•|×][ ]+|, )""")
    private data class Rule(val regex: Regex, val replacement: String, val groupIds: List<Int>, val prefix: String)
    private data class Catalog(val exact: Map<String,String>, val rules: List<Rule>, val fragments: List<Pair<String,String>>)
    private val data = build(entries)

    fun text(value: String): String = if (value.isEmpty()) value else translate(value, data, 0)

    private fun build(entries: Map<String, String>): Catalog {
        val exact = LinkedHashMap<String,String>()
        val rules = ArrayList<Rule>()
        for ((key, value) in entries) {
            val matches = tokens.findAll(key).toList()
            if (matches.isEmpty()) { exact[key] = value; continue }
            // Avoid catching arbitrary user strings with a template containing no meaningful words.
            val fixed = tokens.replace(key, "")
            if (fixed.count { it.isLetter() } < 3) continue
            val regex = StringBuilder("^")
            var end = 0
            val groups = ArrayList<Int>()
            for (match in matches) {
                regex.append(Regex.escape(key.substring(end,match.range.first))).append("([\\s\\S]*?)")
                groups.add(match.groupValues[1].toInt())
                end = match.range.last + 1
            }
            regex.append(Regex.escape(key.substring(end))).append("$")
            rules.add(Rule(Regex(regex.toString()),value,groups,key.substring(0,matches.first().range.first)))
        }
        rules.sortByDescending { it.prefix.length }
        // These phrases form compound live readouts. Only use meaningful phrase fragments,
        // preserving user labels and arbitrary identifiers wherever possible.
        val fragments = exact.entries.filter { (key,_) ->
            key.length >= 8 && (key.startsWith(" ") || key.endsWith(" ") ||
                    key.startsWith("\n") || key.endsWith(".") || key.endsWith("…"))
        }.sortedByDescending { it.key.length }.map{it.key to it.value}
        return Catalog(exact,rules,fragments)
    }

    private fun translate(value: String, data: Catalog, depth: Int): String {
        data.exact[value]?.let { return it }
        if (depth >= 3 || value.length > 8000 || value.none { it.isLetter() }) return value
        for (rule in data.rules) {
            if (!value.startsWith(rule.prefix)) continue
            val match = rule.regex.matchEntire(value) ?: continue
            return tokens.replace(rule.replacement) {
                val index = rule.groupIds.indexOf(it.groupValues[1].toInt()) + 1
                if (index > 0) translate(match.groupValues[index], data, depth+1) else it.value
            }
        }
        // Titles of compound panels and multiline status messages preserve punctuation.
        val parts = separator.split(value)
        if (parts.size > 1) {
            var index = 0
            val result = StringBuilder()
            for (sep in separator.findAll(value)) {
                result.append(translate(value.substring(index,sep.range.first),data,depth+1)).append(sep.value)
                index=sep.range.last+1
            }
            result.append(translate(value.substring(index),data,depth+1))
            val translated=result.toString()
            if(translated!=value) return translated
        }
        for ((key,english) in data.fragments) {
            if (value.startsWith(key) && value.length>key.length)
                return english + translate(value.substring(key.length),data,depth+1)
            if (value.endsWith(key) && value.length>key.length)
                return translate(value.dropLast(key.length),data,depth+1)+english
        }
        // Uppercase resource labels and lower-case variants of known UI words.
        val normalized=data.exact[value.replaceFirstChar { it.uppercase() }]
        if (normalized!=null && value.firstOrNull()?.isLowerCase()==true)
            return normalized.replaceFirstChar { it.lowercase() }
        return value
    }
}

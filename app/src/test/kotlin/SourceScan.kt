import java.io.File

/**
 * Reads the app's own source, so a table that describes commands is compared with the code that
 * runs them. Unit tests run from the module or the repository root.
 */
internal object SourceScan {
    private val module = sequenceOf(File("."), File("app")).first { File(it, "src/main/kotlin").isDirectory }
    private val files = File(module, "src/main/kotlin").walkTopDown().filter { it.extension == "kt" }
        .associate { it.name to it.readText() }
    fun source(name: String) = files.getValue(name)
    fun all(): Map<String, String> = files
    fun resource(name: String) = File(module, "src/main/res/$name").readText()
    fun manifest() = File(module, "src/main/AndroidManifest.xml").readText()
    fun embedded(name: String) = File(module, "../embedded/$name").readText()

    /** The text from [start] to the closing bracket of the first `{` after it. */
    fun block(text: String, start: Int): String {
        val open = text.indexOf('{', start)
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == '{') depth++
            if (text[i] == '}' && --depth == 0) return text.substring(open, i + 1)
        }
        error("Unclosed block")
    }
    fun block(file: String, marker: String): String = source(file).let { block(it, it.indexOf(marker).also { i -> check(i >= 0) { marker } }) }

    private val label = Regex("""((?:"[a-z_-]+"\s*,?\s*)+|\belse\s*)->""")
    private val word = Regex("\"([a-z_-]+)\"")
    /** Branches of the `when` whose block is [body], including those of a `when` nested in its `else`. */
    fun branches(body: String): Map<Set<String>, String> {
        val found = label.findAll(body).filter { depth(body, it.range.first) == 1 }.toList()
        return found.mapIndexed { i, m ->
            val end = found.getOrNull(i + 1)?.range?.first ?: body.length
            word.findAll(m.groupValues[1]).map { it.groupValues[1] }.toSet() to body.substring(m.range.last + 1, end)
        }.filter { it.first.isNotEmpty() }.toMap()
    }
    private fun depth(text: String, at: Int): Int {
        var depth = 0
        var quoted = false
        for (i in 0 until at) when (text[i]) {
            '"' -> if (text.getOrNull(i - 1) != '\\') quoted = !quoted
            '{' -> if (!quoted) depth++
            '}' -> if (!quoted) depth--
        }
        return depth
    }

    private class Function(val param: String, val body: String)
    private val functions: Map<String, List<Function>> by lazy {
        val found = mutableMapOf<String, MutableList<Function>>()
        val declaration = Regex("""fun (?:[\w.]+\.)?(\w+)\(([^)]*\b(\w+)\s*:\s*JsonObject\b[^)]*)\)""")
        for (text in files.values) for (m in declaration.findAll(text)) {
            val line = text.substring(m.range.last + 1).substringBefore('\n')
            val body = if (line.trimEnd().endsWith("{") || line.trimStart().startsWith("{") || line.contains("{") && !line.contains("}"))
                block(text, m.range.last + 1) else line
            found.getOrPut(m.groupValues[1]) { mutableListOf() }.add(Function(m.groupValues[3], named(m.groupValues[2], body)))
        }
        found
    }

    /** A helper that takes the argument's name with a default reads that default. */
    private fun named(params: String, body: String) = Regex("""(\w+)\s*:\s*String\s*=\s*("\w+")""").findAll(params)
        .fold(body) { text, m -> text.replace(Regex("""\b${m.groupValues[1]}\b"""), m.groupValues[2]) }

    /** Argument name to the type its reader implies, or null when the code only passes it on. */
    fun reads(body: String, param: String = "p", seen: MutableSet<String> = mutableSetOf()): Map<String, String?> {
        val out = mutableMapOf<String, String?>()
        fun add(key: String, type: String?) { out[key] = type ?: out[key] }
        val merged = Regex("""val (\w+)\s*=\s*entry\.deepCopy\(\)\.apply\s*\{\s*for\(\(k,v\) in $param\.entrySet\(\)\)""")
            .findAll(body).map { it.groupValues[1] }
        for (v in listOf(param) + merged) {
            for (m in Regex("""\bcap(String|Long|Number|Boolean|Name|Digest|TransferId|Files)\($v(?:,\s*"(\w+)")?\)(\.toInt\(\))?""").findAll(body)) {
                val (kind, key, whole) = m.destructured
                add(key.ifEmpty { mapOf("Name" to "name", "Digest" to "sha256", "TransferId" to "transfer_id", "Files" to "files").getValue(kind) },
                    if (whole.isNotEmpty()) "integer" else mapOf("Name" to "filename", "Files" to "array", "Digest" to "sha256", "Long" to "integer", "Number" to "number", "Boolean" to "boolean")[kind])
            }
            for (m in Regex("""\b$v(?:\??\.(?:get|has|getAsJsonArray|str|flag)\(|\[)\s*"(\w+)"\s*[)\]](?=([^;\n]{0,90}))""").findAll(body))
                add(m.groupValues[1], implied(m.value + m.groupValues[2].substringBefore("$v.")))
            for (m in Regex("""\bxy\("(\w+)","(\w+)"\)""").findAll(body)) { add(m.groupValues[1], "number"); add(m.groupValues[2], "number") }
            for (m in Regex("""\bstr\($v,\s*"(\w+)"\)""").findAll(body)) add(m.groupValues[1], null)
            for (m in Regex("""for\(key in listOf\(([^)]*)\)\) if\($v\.has\(key\)""").findAll(body))
                word.findAll(m.groupValues[1]).forEach { add(it.groupValues[1], null) }
            for (m in Regex("""\b(\w+)\(""").findAll(body)) {
                val name = m.groupValues[1]
                if (name.startsWith("cap") || name == "handle" || name !in functions || v !in passed(body, m.range.last)) continue
                if (seen.add(name)) functions.getValue(name).forEach { f -> reads(f.body, f.param, seen).forEach { (k, t) -> add(k, t) } }
            }
        }
        return out
    }
    /** The top-level arguments of the call whose bracket is at [open]. */
    private fun passed(text: String, open: Int): List<String> {
        val out = mutableListOf(StringBuilder())
        var depth = 0
        for (i in open until text.length) {
            val c = text[i]
            if (c in "({[") { if (depth++ == 0) continue }
            if (c in ")}]" && --depth == 0) break
            if (c == ',' && depth == 1) out.add(StringBuilder()) else out.last().append(c)
        }
        return out.map { it.trim().toString() }
    }
    private fun implied(use: String): String? {
        val read = Regex("""\.as(Int|Long|Float|Double|Boolean)\b""").find(use)?.groupValues?.get(1)
        return when {
            ".flag(" in use -> "boolean"
            ".getAsJsonArray(" in use -> "array"
            read == "Int" || read == "Long" -> "integer"
            read == "Float" || read == "Double" -> "number"
            read == "Boolean" || ".isBoolean" in use -> "boolean"
            else -> null
        }
    }
}

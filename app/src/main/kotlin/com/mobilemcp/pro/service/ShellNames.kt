package com.mobilemcp.pro.service

/*
 * The programs a shell text starts, for the owner's screen. The same rules as embedded/work.cjs: arguments can hold
 * private words, so only a tool's own verb (git push) and a script's file name stay.
 */
private val VERBS = setOf("git", "gh", "npm", "npx", "pnpm", "yarn", "gradle", "gradlew", "docker", "systemctl", "apt", "apt-get", "pip", "pip3",
    "cargo", "go", "pm", "am", "cmd", "svc", "settings", "dumpsys", "adb", "uv", "rustup", "tmux")
private val RUNNERS = setOf("node", "nodejs", "python", "python3", "bash", "sh", "zsh", "perl", "ruby", "java")
private val WRAPPERS = setOf("sudo", "nohup", "env", "timeout", "nice", "ionice", "setsid", "stdbuf", "exec", "command", "time", "then", "do", "else", "if", "while", "until", "!", "{")
private val QUIET = setOf("cd", "export", "set", "unset", "source", ".", "echo", "printf", "true", "false", ":", "test", "[", "[[", "sleep", "read", "local",
    "umask", "trap", "wait", "fi", "done", "esac", "}", "pwd", "for", "case", "in", "shift", "return", "exit", "alias", "type", "which")
private val HERE = Regex("<<-?\\s*(['\"]?)(\\w+)\\1([^\\n]*)\\n[\\s\\S]*?(?:\\n\\s*\\2(?=\\s|$)|$)")
private val PLAIN = Regex("[A-Za-z0-9_][\\w.+-]{0,39}")
private val SCRIPT = Regex(".*\\.(py|sh|js|cjs|mjs|ts|pl|rb|jar)")

/** The commands in it, each as its words. Quoted separators and here-documents do not split it. */
private fun commands(source: String): List<List<String>> {
    val text = source.take(20_000).replace(HERE, " $3\n").replace("\\\n", " ")
    val out = ArrayList<List<String>>(); var list = ArrayList<String>(); var word: StringBuilder? = null; var quote: Char? = null
    fun cut() { word?.let { list.add(it.toString()) }; word = null }
    fun end() { cut(); if (list.isNotEmpty()) out += list; list = ArrayList() }
    fun add(c: Char) { word = (word ?: StringBuilder()).append(c) }
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            quote != null -> if (c == quote) quote = null else if (c == '\\' && quote == '"' && i + 1 < text.length) add(text[++i]) else add(c)
            c == '\'' || c == '"' -> { quote = c; word = word ?: StringBuilder() }
            c == '\\' && i + 1 < text.length -> add(text[++i])
            c == '#' && word == null -> { while (i < text.length && text[i] != '\n') i++; end() }
            c in "\n;&|()" && !(c == '&' && word?.lastOrNull().let { it == '<' || it == '>' }) -> end()
            c.isWhitespace() -> cut()
            else -> add(c)
        }
        i++
    }
    end(); return out
}

private class Named(val name: String?, val quiet: String? = null, val more: List<String> = emptyList())
private fun named(words: List<String>, depth: Int): Named {
    var i = 0
    while (i < words.size) {
        val w = words[i]
        if (Regex("\\w+\\+?=.*", RegexOption.DOT_MATCHES_ALL).matches(w) || w.substringAfterLast('/') in WRAPPERS || i > 0 && (w.startsWith("-") || Regex("\\d+[smhd]?").matches(w))) { i++; continue }
        if (Regex("\\d*[<>].*").matches(w)) { i += if (w.last() in "<>&") 2 else 1; continue }
        break
    }
    if (i >= words.size) return Named(null)
    val name = words[i].substringAfterLast('/'); val rest = words.drop(i + 1)
    if (depth < 4 && Regex("(ba|z|da)?sh").matches(name)) rest.indexOfFirst { Regex("-\\w*c").matches(it) }.takeIf { it >= 0 }?.let { return Named(null, more = programsIn(rest.getOrElse(it + 1) { "" }, depth + 1)) }
    if (!PLAIN.matches(name)) return Named(null)
    if (name in QUIET) return Named(null, name)
    val first = rest.firstOrNull { !it.startsWith("-") }
    if (name in RUNNERS) return Named(first?.takeIf { SCRIPT.matches(it) }?.substringAfterLast('/')?.takeIf(PLAIN::matches) ?: name)
    return Named(if (name in VERBS && first != null && Regex("[a-z][a-z-]{1,23}").matches(first)) "$name $first" else name)
}

/** The first three different programs, in order. A text that only waits is called by that. */
internal fun programsIn(text: String, depth: Int = 0): List<String> {
    val all = commands(text).map { named(it, depth) }; val names = all.flatMap { it.more + listOfNotNull(it.name) }.distinct().take(3)
    return names.ifEmpty { listOfNotNull(all.firstNotNullOfOrNull { it.quiet }).filter { it == "sleep" } }
}

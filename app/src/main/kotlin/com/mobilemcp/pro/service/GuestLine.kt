package com.mobilemcp.pro.service

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedReader
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The app's own short questions to Debian, answered one after another by one process that keeps
 * its login. A process and a login for each kept Debian's processor awake and filled its journal.
 * A process that answers late or not at all is ended, so no answer is taken for another question.
 */
internal class GuestLine(private val start: () -> Process) {
    private class Open(val process: Process, val answers: BufferedReader)
    private companion object { val readers = Executors.newCachedThreadPool { r -> Thread(r, "poco-guest-line").apply { isDaemon = true } } }
    @Volatile private var closed = false
    @Volatile private var open: Open? = null

    @Synchronized fun ask(question: JsonObject): JsonObject {
        RequestDeadline.checkTime()
        val line = open?.takeIf { it.process.isAlive } ?: begin() ?: return failed()
        var answer: JsonObject? = null
        try {
            line.process.outputStream.apply { write((question.toString() + "\n").toByteArray()); flush() }
            val reading = readers.submit<String?> { line.answers.readLine() }
            val end = RequestDeadline.value()
            answer = (if (end == null) reading.get() else reading.get(RequestDeadline.remaining(Long.MAX_VALUE), TimeUnit.MILLISECONDS))
                ?.let { JsonParser.parseString(it).asJsonObject }
        } catch (e: TimeoutException) { throw e
        } catch (e: java.io.IOException) { // It ended before it could be asked.
        } catch (e: ExecutionException) { // It was ended while it was being read.
        } finally { if (answer == null) end(line) }
        return answer ?: failed()
    }

    /** For good, and at once: a question that still waits is given up. */
    fun close() { closed = true; open?.let(::end) }

    private fun begin(): Open? {
        if (closed) return null
        val process = start()
        val line = Open(process, process.inputStream.bufferedReader())
        open = line
        if (closed) { end(line); return null }
        return line
    }
    private fun end(line: Open) {
        if (open === line) open = null
        line.process.destroyForcibly()
        line.process.waitFor(1, TimeUnit.SECONDS)
    }
    private fun failed() = JsonObject().apply { addProperty("error", "NODE_PROCESS_FAILED") }
}

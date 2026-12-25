import com.google.gson.JsonObject
import com.mobilemcp.pro.service.GuestLine
import com.mobilemcp.pro.service.RequestDeadline
import java.util.concurrent.TimeoutException
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** The app asks Debian every ten seconds. One process answers all of it, and none is left behind. */
class GuestLineTest {
    private val started = mutableListOf<Process>()
    private fun line(script: String) = GuestLine { ProcessBuilder("/bin/sh", "-c", script).also { it.redirectErrorStream(false) }.start().also { started.add(it) } }
    private fun question(n: Int) = JsonObject().apply { addProperty("n", n) }
    @After fun end() = started.forEach { it.destroyForcibly() }

    @Test fun oneProcessAnswersEveryQuestion() {
        val line = line("while read -r q; do echo \"\$q\"; done")
        for (n in 1..5) assertEquals(n, line.ask(question(n))["n"].asInt)
        assertEquals(1, started.size)
        line.close()
    }
    @Test fun lateAnswerIsNeverTakenForTheNextOne() {
        val line = line("read -r q; sleep 1; echo \"\$q\"; read -r q; echo \"\$q\"")
        assertThrows(TimeoutException::class.java) { RequestDeadline.run(System.currentTimeMillis() + 200) { line.ask(question(1)) } }
        assertFalse(started[0].isAlive)
        val next = line("read -r q; echo \"\$q\"")
        assertEquals(2, next.ask(question(2))["n"].asInt)
        next.close(); line.close()
    }
    @Test fun aProcessThatEndedIsReplaced() {
        val line = line("read -r q; test \$q = '{\"n\":1}' && exit 1; echo \"\$q\"; sleep 30")
        assertEquals("NODE_PROCESS_FAILED", line.ask(question(1))["error"].asString)
        assertEquals(2, line.ask(question(2))["n"].asInt)
        assertEquals(2, started.size)
        line.close()
    }
    @Test fun closingEndsTheProcessAndStartsNoOther() {
        val line = line("while read -r q; do echo \"\$q\"; done")
        line.ask(question(1)); line.close()
        assertTrue(started[0].waitFor(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals("NODE_PROCESS_FAILED", line.ask(question(2))["error"].asString)
        assertEquals(1, started.size)
    }
    /** Disconnecting has to end a question that is still waiting, not wait for it. */
    @Test fun closingDoesNotWaitForAnAnswer() {
        val line = line("read -r q; exec sleep 30")
        val asking = Thread { runCatching { line.ask(question(1)) } }.apply { start() }
        while (started.isEmpty()) Thread.sleep(5)
        Thread.sleep(100)
        val from = System.nanoTime(); line.close(); asking.join(3000)
        assertFalse(asking.isAlive); assertTrue(System.nanoTime() - from < 3_000_000_000)
    }
    /** What the app asks on its own goes over the line; a client's request keeps its own process and can take its time. */
    @Test fun onlyTheAppsOwnQuestionsUseTheLine() {
        val own = SourceScan.block("VmStartup.kt", "@Synchronized fun observe(")
        assertTrue("EmbeddedRdc.ask(" in own); assertFalse("EmbeddedRdc.handle(" in own)
        assertTrue("EmbeddedRdc.ask(" in SourceScan.block("VmStartup.kt", "private fun syncAdbEndpoint("))
        assertTrue("EmbeddedRdc.ask(" in SourceScan.source("GuestAdbRestore.kt"))
        assertTrue("host.invoke(p)" in SourceScan.block("EmbeddedRdc.kt", "fun handle("))
        assertTrue("line.close()" in SourceScan.block("NodePayload.kt", "fun cancelActive()"))
        assertTrue("payload?.hangUp()" in SourceScan.block("EmbeddedRdc.kt", "@Synchronized fun detach("))
    }
}

package com.mobilemcp.pro.service

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mobilemcp.pro.model.FailureCode
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Where updates come from: what went wrong there, and what is kept from it. */
class ReleaseSourceTest {
    private fun obj(s: String): JsonObject = JsonParser.parseString(s).asJsonObject
    private fun refused(work: () -> Unit) = assertThrows(Refusal::class.java) { work() }

    @Test fun aSourceThatAnswersNoSaysWhichNo() {
        ReleaseHttp.accept(200, "github.com")
        val gone = refused { ReleaseHttp.accept(404, "github.com") }
        assertEquals(FailureCode.SOURCE_NOT_FOUND, gone.code)
        assertEquals("source", gone.argument)
        assertTrue(gone.message!!, "github.com" in gone.message!! && " 404" in gone.message!!)
        assertEquals(FailureCode.SOURCE_NOT_FOUND, refused { ReleaseHttp.accept(410, "x") }.code)
        val limit = refused { ReleaseHttp.accept(403, "api.github.com", "0") }
        assertEquals(FailureCode.SOURCE_REFUSED, limit.code)
        assertTrue(limit.message!!, "rate limit" in limit.message!!)
        assertFalse("rate limit" in refused { ReleaseHttp.accept(403, "api.github.com", "58") }.message!!)
        assertEquals(FailureCode.SOURCE_REFUSED, refused { ReleaseHttp.accept(502, "x") }.code)
    }
    @Test fun noNetworkIsNotAnUncertainOutcome() {
        for (e in listOf(UnknownHostException("a.b"), ConnectException(), SocketTimeoutException(), javax.net.ssl.SSLHandshakeException("x"), java.io.EOFException())) {
            val r = refused { ReleaseHttp.reading("a.b") { throw e } }
            assertEquals(FailureCode.NETWORK_UNAVAILABLE, r.code)
            assertTrue(r.message!!, "a.b" in r.message!! && e.javaClass.simpleName in r.message!!)
        }
        assertEquals(FailureCode.SOURCE_REFUSED, refused { ReleaseHttp.reading("a.b") { JsonParser.parseString("<html>").asJsonObject } }.code)
        // A full disk is not the network, and time running out keeps its own word.
        assertThrows(java.io.IOException::class.java) { ReleaseHttp.reading("a.b") { throw java.io.IOException("No space left on device") } }
        assertThrows(java.util.concurrent.TimeoutException::class.java) { ReleaseHttp.reading("a.b") { throw java.util.concurrent.TimeoutException() } }
        assertEquals(5, ReleaseHttp.reading("a.b") { 5 })
    }

    @Test fun apksAttachedToAGitLabTextAreFound() {
        val text = "**v4**\n[App-4.apk](/uploads/551ebd2299b8146144a3a3907c46c0ee/App-4.apk)\n[notes](/uploads/06a9c43e6c4c33e6d2e190a398af2b7c/notes.txt) " +
            "[mirror](https://dl.example.org/App-4-mirror.apk) ![shot](/uploads/06a9c43e6c4c33e6d2e190a398af2b7c/shot.png)"
        assertEquals(listOf("App-4.apk" to "https://gitlab.com/-/project/69/uploads/551ebd2299b8146144a3a3907c46c0ee/App-4.apk",
            "App-4-mirror.apk" to "https://dl.example.org/App-4-mirror.apk"), linkedPackages(text, "https://gitlab.com", "69"))
        assertEquals(emptyList<Pair<String, String>>(), linkedPackages("no files", "https://gitlab.com", "69"))
    }

    @Test fun theSameReleaseIsKeptUnderTheSameName() {
        val url = "https://f-droid.org/repo/a_7.apk"
        fun name(digest: String?, version: String?) = preparedName("a_7.apk", url, digest, version)
        val sha = "0123456789abcdef".repeat(4)
        assertEquals("0123456789abcdef01234567-a_7.apk", name("sha256:$sha", "7"))
        assertEquals(name(null, "7"), name(null, "7"))
        assertNotEquals(name(null, "7"), name(null, "8"))
        assertNotEquals(name(null, "7"), preparedName("a_7.apk", "$url?x", null, "7"))
        assertEquals("one link, one file", name(null, null), name(null, null))
        assertTrue(capValidFilename(name(null, "7")))
    }
    @Test fun aKeptFileIsReusedOnlyForThatRelease() {
        val seven = obj("""{"package":"a","version_code":7}""")
        assertTrue(samePackage(seven, "a", 7L)); assertTrue(samePackage(seven, "a", null))
        assertFalse(samePackage(seven, "a", 8L)); assertFalse(samePackage(seven, "b", 7L))
        assertFalse(samePackage(obj("""{"format":"xapk"}"""), "a", 7L))
    }

    @Test fun theCheckKeepsOnlyWhatItNamed() {
        val folder = kotlin.io.path.createTempDirectory("cache").toFile()
        try {
            for (n in listOf("new.apk", "part.apk", "old.apk")) File(folder, n).writeText("x")
            val results = obj("""{"results":[{"package":"a","name":"new.apk","archive_parts":{"files":[{"name":"part.apk"}]}}]}""")
            keepOnlyNamed(folder, obj("""{"results":[{"package":"a","error":"x"}]}"""))
            assertEquals("a failed check clears nothing", 3, folder.list()!!.size)
            keepOnlyNamed(folder, results)
            assertEquals(setOf("new.apk", "part.apk"), folder.list()!!.toSet())
        } finally { folder.deleteRecursively() }
    }

    // Stopping the schedule while it looks must not replace what the last look found.
    @Test fun aStoppedCheckRecordsNothing() {
        val found = obj("""{"results":[]}""")
        assertEquals(found, checkResult({ false }) { found }!!)
        assertNull(checkResult({ true }) { found })
        assertNull(checkResult({ false }) { throw InterruptedException() })
        assertNull(checkResult({ true }) { throw java.io.InterruptedIOException() })
        assertEquals("x", checkResult({ false }) { throw IllegalStateException("x") }!!["error"].asString)
    }
}

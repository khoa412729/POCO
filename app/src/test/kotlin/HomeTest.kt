import com.google.gson.JsonParser
import com.mobilemcp.pro.home.*
import com.mobilemcp.pro.service.Readiness
import com.mobilemcp.pro.service.Signals
import org.junit.Assert.*
import org.junit.Test

/** The home screen says in plain words what readiness measured, and its drawing stays inside its limits. */
class HomeTest {
    private val well = Signals(service = "RUNNING", remotePhase = "connected", accessibilityEnabled = true,
        accessibilityBound = true, adb = true, debianConfigured = true, debian = "ready")
    private fun state(s: Signals) = HomeState(Readiness(s))
    private fun home(s: Signals, job: JobLine? = null) = state(s).home(job)
    private fun job(text: String) = JobLine(JsonParser.parseString(text).asJsonObject)

    @Test fun eachStateHasItsWordsAndItsButton() {
        assertEquals("Sẵn sàng" to Act.TERMINAL, home(well).run { title to first })
        assertEquals("Đã ngắt" to Act.RECONNECT, home(well.copy(service = "STOPPED")).run { title to first })
        assertNull(home(well.copy(service = "SHUTTING_DOWN")).first)
        assertEquals("Đang nối", home(well.copy(service = "STARTING")).title)
        assertEquals("Đang nối lại", home(well.copy(remotePhase = "retry_wait")).title)
        assertEquals("Đang làm", home(well.copy(remoteProcesses = 1)).title)
        assertEquals("Cần bạn" to Act.ACCESSIBILITY, home(well.copy(accessibilityEnabled = false, accessibilityBound = false)).run { title to first })
        assertTrue(home(well.copy(accessibilityEnabled = false, accessibilityBound = false)).sub.endsWith("Ba đường còn lại vẫn thông."))
    }
    @Test fun aMissingDebianIsNotAFault() {
        val s = state(well.copy(debianConfigured = false, debian = "idle"))
        assertFalse(s.off(Way.DEBIAN)); assertEquals("Chưa cài", s.mark(Way.DEBIAN)); assertEquals("Sẵn sàng", s.home(null).title)
        assertTrue(s.home(null).sub.startsWith("AI vào được máy qua ba đường."))
    }
    @Test fun everyWayExplainsItself() {
        for (s in listOf(well, well.copy(adb = false), well.copy(remotePhase = "retry_wait"), well.copy(debian = "probe_failed"), well.copy(accessibilityEnabled = false)))
            for (w in Way.values()) state(s).way(w).run { assertTrue(title.isNotBlank() && sub.isNotBlank()); assertNotNull(first); assertEquals(Act.BACK, second) }
    }
    @Test fun aRunningJobTakesTheHeadline() {
        val named = job("""{"job_id":"a","state":"RUNNING","next_step":2,"total":6,"title":"Gửi báo cáo","sender":"Claude"}""")
        assertEquals("Gửi báo cáo" to "Bước 3 trong 6. Claude gửi việc này.", home(well.copy(jobs = 1), named).run { title to sub })
        assertEquals(Act.STOP_JOB to Act.STEPS, home(well.copy(jobs = 1), named).run { first to second })
        val plain = job("""{"job_id":"a","state":"RUNNING","next_step":0,"total":4,"title":null}""")
        assertEquals("Đang làm" to "Bước 1 trong 4.", home(well, plain).run { title to sub })
    }
    @Test fun finishedJobsTellTheirEnd() {
        assertEquals("Xong cả 3 bước sau 12 giây. AI không gửi tên cho việc này.", job("""{"job_id":"a","state":"DONE","next_step":3,"total":3,"elapsed_ms":12100}""").result)
        assertEquals("Đã dừng ở bước 2 trong 3.", job("""{"job_id":"a","state":"CANCELLED","next_step":1,"total":3,"title":"T"}""").result)
        assertEquals("2 phút 5 giây", JobLine.span(125_000)); assertEquals("chưa tới 1 giây", JobLine.span(200))
    }
    @Test fun everyMetalHasEverySoundAtEveryLength() {
        val root = listOf(java.io.File("src/main/assets"), java.io.File("app/src/main/assets")).first { it.isDirectory }; val want = HashSet<String>()
        for (tone in Tone.values()) for (ringing in Ringing.values()) for ((name, n) in HomeFeel.SOUNDS) for (k in 0 until n) want += "${HomeFeel.folder(tone, ringing)}/${name}_$k.ogg"
        assertEquals(want, java.io.File(root, "feel").walk().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet())
        assertEquals(252, want.size)
    }
    @Test fun aFrameNeverOutgrowsItsBuffer() {
        val scene = PearlScene(); scene.glyphs = Array(4) { FloatArray(400) { (it % 40).toFloat() } }
        for (shape in listOf(Shape(Kind.SPHERE), Shape(Kind.DUST), Shape(Kind.GLYPH, Way.ADB), Shape(Kind.EMBLEM, petals = 24, done = 3, current = 3), Shape(Kind.EMBLEM, petals = 6, done = 2, broken = true, small = true)))
            for (closed in listOf(false, true)) {
                scene.off.fill(closed); scene.shape = shape; scene.touching = true; scene.pulse(6f)
                repeat(90) { scene.move(0.5f) }; scene.draw()
                assertTrue(scene.used in PearlScene.N..PearlScene.QUADS - 1)
                for (q in 0 until scene.used * PearlScene.STRIDE step 5) assertTrue(Float.fromBits(scene.data[q]).isFinite() && Float.fromBits(scene.data[q + 1]).isFinite())
            }
    }
}

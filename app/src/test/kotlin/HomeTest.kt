import com.google.gson.JsonParser
import com.mobilemcp.pro.home.*
import com.mobilemcp.pro.service.Readiness
import com.mobilemcp.pro.service.Signals
import com.mobilemcp.pro.service.LiveWork
import com.mobilemcp.pro.service.Where
import com.mobilemcp.pro.service.Work
import com.mobilemcp.pro.service.WorkWords
import org.junit.Assert.*
import org.junit.Test

/** The home screen says in plain words what readiness measured, and its drawing stays inside its limits. */
class HomeTest {
    private val well = Signals(service = "RUNNING", remotePhase = "connected", accessibilityEnabled = true,
        accessibilityBound = true, adb = true, debianConfigured = true, debian = "ready")
    private fun state(s: Signals) = HomeState(Readiness(s))
    private fun home(s: Signals, vararg jobs: JobLine) = state(s).home(Doing.of(jobs.toList(), emptyList()))
    private fun job(text: String) = JobLine(JsonParser.parseString(text).asJsonObject)

    @Test fun eachStateHasItsWordsAndItsButton() {
        assertEquals("Sẵn sàng" to Act.TERMINAL, home(well).run { title to first })
        assertEquals("Đã ngắt" to Act.RECONNECT, home(well.copy(service = "STOPPED")).run { title to first })
        assertNull(home(well.copy(service = "SHUTTING_DOWN")).first)
        assertEquals("Đang nối", home(well.copy(service = "STARTING")).title)
        assertEquals("Đang nối lại", home(well.copy(remotePhase = "retry_wait")).title)
        assertEquals("Đang làm", home(well.copy(remoteProcesses = 1)).title)
        assertEquals("Trợ năng đang tắt" to Act.ACCESSIBILITY, home(well.copy(accessibilityEnabled = false, accessibilityBound = false)).run { title to first })
        assertTrue(home(well.copy(accessibilityEnabled = false, accessibilityBound = false)).sub.endsWith(" Các thành phần còn lại vẫn có trạng thái riêng."))
        // Two ways down: the headline names the one only the owner can put right, and each button puts one right.
        val two = home(well.copy(remotePhase = "authorization", adb = false, debianConfigured = false, debian = "idle"))
        assertEquals("Từ xa chưa nối", two.title); assertEquals(Act.PAIR to Act.WIRELESS, two.first to two.second)
        assertTrue(two.sub, two.sub.endsWith(" ADB cũng chưa dùng được."))
    }
    /** Disconnecting powers Debian off, and what runs in it ends there. The owner reads that before, during and after. */
    @Test fun disconnectingSaysWhatHappensToDebian() {
        val alone = well.copy(debianConfigured = false, debian = "idle")
        assertTrue("Debian" in home(well.copy(service = "SHUTTING_DOWN")).sub)
        assertFalse("Debian" in home(alone.copy(service = "SHUTTING_DOWN")).sub)
        assertTrue("Debian đã tắt" in home(well.copy(service = "STOPPED", debian = "idle", debianStop = "poweroff_ssh_closed")).sub)
        // A stop that Debian did not confirm is not told as one.
        for (result in listOf("", "not_configured", "poweroff_not_verified", "ssh_unavailable"))
            assertFalse(result, "Debian đã tắt" in home(well.copy(service = "STOPPED", debian = "idle", debianStop = result)).sub)
        assertTrue("Debian" in home(well.copy(service = "STOPPED", debian = "idle", debianStop = "poweroff_not_verified")).sub)
        assertEquals("Ngắt và tắt Debian", state(well).cut)
        assertEquals("Ngắt kết nối", state(alone).cut)
        assertTrue("Bấm Ngắt" in state(well).works(Way.DEBIAN))
        // The notification and the pages use the same words.
        assertTrue("told.cut" in SourceScan.source("ConnectionForegroundService.kt"))
        for (page in listOf("ToolsPage.kt", "JobsPage.kt")) assertTrue(page, "stoppedWords" in SourceScan.source(page))
    }
    /** One name for one thing: on the home screen, in its headline and in Android's own settings. */
    @Test fun theWayToTheScreenIsCalledByItsAndroidName() {
        assertEquals("Trợ năng", state(well).way(Way.SCREEN).title)
        assertEquals("Trợ năng đang tắt", state(well.copy(accessibilityEnabled = false, accessibilityBound = false)).way(Way.SCREEN).title)
        val layout = SourceScan.resource("layout/activity_main.xml")
        for (name in HomeState.NAMES.values) assertTrue(name, "android:text=\"$name\"" in layout)
    }
    @Test fun `a part with one row does not say its name twice`() {
        val page = SourceScan.source("ToolsPage.kt")
        assertTrue("section(\"Tệp\")" in page)
        assertFalse("kit.row(R.drawable.ic_files, \"Tệp\"" in page)
    }

    /** The AI still reads pictures with image_ocr; the owner has no use for a button. */
    @Test fun readingPicturesHasNoButton() {
        val pages = SourceScan.all().filterKeys { it.endsWith("Page.kt") || it == "MainActivity.kt" }
        assertTrue(pages.size > 5)
        for ((file, text) in pages) assertFalse(file, "chữ trong ảnh" in text)
        assertFalse("android.intent.action.SEND" in SourceScan.manifest())
        assertTrue("\"image_ocr\"->" in SourceScan.source("NativeCapabilities.kt"))
    }
    /** Android keeps a notification entry until the app deletes it, so a removed feature would stay in the owner's settings. */
    @Test fun removedFeaturesLeaveNoNotificationEntry() {
        val start = SourceScan.block("ConnectionForegroundService.kt", "private fun createNotificationChannel()")
        assertTrue("notificationManager.deleteNotificationChannel(" in start)
        for (id in listOf("production_vision", "projection_lab")) {
            assertTrue(id, "\"$id\"" in start)
            assertEquals(id, 1, SourceScan.all().values.sumOf { it.split("\"$id\"").size - 1 })
        }
    }
    @Test fun aMissingDebianIsNotAFault() {
        val s = state(well.copy(debianConfigured = false, debian = "idle"))
        assertFalse(s.off(Way.DEBIAN)); assertEquals("Chưa cài", s.mark(Way.DEBIAN)); assertEquals("Sẵn sàng", s.home().title)
        assertEquals("Hạ tầng Android sẵn sàng. Trạng thái agent được kiểm tra riêng." to null, s.home().run { sub to first })
    }
    @Test fun everyWayExplainsItself() {
        for (s in listOf(well, well.copy(adb = false), well.copy(remotePhase = "retry_wait"), well.copy(debian = "probe_failed"), well.copy(accessibilityEnabled = false)))
            for (w in Way.values()) state(s).way(w).run { assertTrue(title.isNotBlank() && sub.isNotBlank()); assertNotNull(first); assertEquals(Act.BACK, second) }
    }
    @Test fun aRunningJobTakesTheHeadline() {
        val named = job("""{"job_id":"a","state":"RUNNING","next_step":2,"total":6,"title":"Gửi báo cáo","sender":"Claude","active_action":"click"}""")
        assertEquals("Gửi báo cáo" to "Bước 3 trong 6: chạm. Do Claude gửi.", home(well.copy(jobs = 1), named).run { title to sub })
        assertEquals(Act.STOP_JOB to Act.STEPS, home(well.copy(jobs = 1), named).run { first to second })
        val plain = job("""{"job_id":"a","state":"RUNNING","next_step":0,"total":4,"title":null}""")
        assertEquals("Tiến trình 4 bước" to "Bước 1 trong 4.", home(well, plain).run { title to sub })
    }
    @Test fun finishedJobsTellTheirEnd() {
        assertEquals("Xong cả 3 bước sau 12 giây.", job("""{"job_id":"a","state":"DONE","next_step":3,"total":3,"elapsed_ms":12100}""").result)
        assertEquals("Đã dừng ở bước 2 trong 3.", job("""{"job_id":"a","state":"CANCELLED","next_step":1,"total":3,"title":"T"}""").result)
        assertEquals("2 phút 5 giây", JobLine.span(125_000)); assertEquals("chưa tới 1 giây", JobLine.span(200))
    }
    @Test fun aCommandIsToldInPlainWords() {
        fun told(command: String, params: String = "{}") = WorkWords.of(command, JsonParser.parseString(params).asJsonObject) { if (it == "com.facebook.orca") "Messenger" else it }
        assertEquals("Mở Messenger" to Where.SCREEN, told("ui_open", """{"package":"com.facebook.orca"}"""))
        assertEquals("Chạm trong Messenger" to Where.SCREEN, told("ui_act", """{"action":"click","package":"com.facebook.orca"}"""))
        // What is typed never reaches the screen, and a question about the state is not work.
        assertEquals("Gõ chữ trong Messenger" to Where.SCREEN, told("ui_act", """{"action":"set_text","text":"mật khẩu","package":"com.facebook.orca"}"""))
        assertNull(told("status")); assertNull(told("capability", """{"op":"catalog"}""")); assertNull(told("capability", """{"op":"computing"}"""))
        assertEquals("Đẩy mã lên GitHub", WorkWords.programs(listOf("cat", "git push", "gh pr"))); assertEquals("Chạy foo, bar.py", WorkWords.programs(listOf("foo", "bar.py"))); assertEquals("Xem tệp", WorkWords.programs(listOf("ls", "cat")))
        assertEquals("git push, gh pr", WorkWords.tools(listOf("git push", "gh pr"))); assertNull(WorkWords.tools(listOf("foo"))); assertNull(WorkWords.tools(listOf("claude")))
       ; assertEquals("Claude Code", WorkWords.programs(listOf("claude")))
    }
    @Test fun oneCommandFromAfarIsShownOnce() {
        val here = Work("Chạy lệnh shell", Where.SHELL, 5); val afar = Work("Chạy dumpsys", Where.SHELL, 4, "từ xa"); val push = WorkWords.work(listOf("git push", "gh pr"), Where.DEBIAN, 3, "từ xa")
        val guest = listOf(WorkWords.work(listOf("gh pr"), Where.DEBIAN, 3), Work("Claude Code", Where.DEBIAN, 1), WorkWords.work(listOf("Runner.Worker"), Where.DEBIAN, 2, doing = "gradle"))
        assertEquals(listOf("Chạy dumpsys", "Đẩy mã lên GitHub", "Claude Code", "GitHub dựng app"), LiveWork.join(listOf(here), listOf(afar, push), guest).map { it.title })
        val now = Snapshot(state(well), emptyList(), Doing.of(emptyList(), LiveWork.join(emptyList(), listOf(push), guest)), emptyList())
        assertEquals(listOf("Đẩy mã lên GitHub", "GitHub dựng app"), now.doing.map { it.title }); assertEquals(listOf("Claude Code"), now.waiting.map { it.title })
        assertEquals("git push, gh pr · Trong Debian · gửi từ xa", now.doing[0].about); assertEquals("Trong Debian · đang dựng ứng dụng", now.doing[1].about)
        assertEquals("Đẩy mã lên GitHub và 1 tiến trình nữa", now.line); assertTrue(now.used(Way.REMOTE) && now.used(Way.DEBIAN) && !now.used(Way.SCREEN))
    }
    @Test fun aCommandFromAfarIsRememberedWhenItEnds() {
        val push = WorkWords.work(listOf("git push"), Where.DEBIAN, 1_000, "từ xa")
        LiveWork.remoteSeen(listOf(push), 2_000); LiveWork.remoteSeen(emptyList(), 5_000)
        val past = Past.of(emptyList(), LiveWork.recent(20_000)).first { it.title == "Đẩy mã lên GitHub" }
        assertEquals("git push · Trong Debian · gửi từ xa · đã kết thúc, chưa rõ kết quả", past.result); assertEquals(5_000L, past.at)
    }
    @Test fun aRepeatedCommandStaysOneLine() {
        repeat(3) { LiveWork.end(LiveWork.begin("Thử nhiều lần", Where.PHONE), it != 1) }
        val mine = LiveWork.now().filter { it.title == "Thử nhiều lần" }; assertEquals(1, mine.size); assertEquals(3, mine[0].times)
        assertTrue(LiveWork.recent().none { it.title == "Thử nhiều lần" }); assertEquals(1, LiveWork.recent(System.currentTimeMillis() + 60_000).count { it.title == "Thử nhiều lần" })
    }
    @Test fun everyMetalHasEverySoundAtEveryLength() {
        val root = listOf(java.io.File("src/main/assets"), java.io.File("app/src/main/assets")).first { it.isDirectory }; val want = HashSet<String>()
        for (tone in Tone.values()) for (ringing in Ringing.values()) for ((name, n) in HomeFeel.SOUNDS) for (k in 0 until n) want += "${HomeFeel.folder(tone, ringing)}/${name}_$k.ogg"
        assertEquals(want, java.io.File(root, "feel").walk().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet())
        assertEquals(252, want.size)
    }
    @Test fun aFrameNeverOutgrowsItsBuffer() {
        val scene = PearlScene(); scene.glyphs = Array(Sign.values().size) { FloatArray(400) { (it % 40).toFloat() } }
        for (shape in listOf(Shape(Kind.SPHERE), Shape(Kind.DUST), Shape(Kind.GLYPH, Way.ADB), Shape(Kind.EMBLEM, petals = 24, done = 3, current = 3), Shape(Kind.EMBLEM, petals = 6, done = 2, broken = true, small = true), Shape(Kind.GLYPH, page = Sign.FILES)))
            for (closed in listOf(false, true)) {
                scene.off.fill(closed); scene.shape = shape; scene.touching = true; scene.pulse(6f)
                repeat(90) { scene.move(0.5f) }; scene.draw()
                assertTrue(scene.used in PearlScene.N..PearlScene.QUADS - 1)
                for (q in 0 until scene.used * PearlScene.STRIDE step 5) assertTrue(Float.fromBits(scene.data[q]).isFinite() && Float.fromBits(scene.data[q + 1]).isFinite())
            }
    }

    @Test fun theSceneRestsWhenNothingHappensAndWakesAtOnce() {
        val scene = PearlScene(); val none = BooleanArray(Way.values().size); val one = none.copyOf().also { it[0] = true }
        fun wait(seconds: Int) = repeat(seconds * 30) { scene.move(2f) }
        assertEquals(0, scene.need); wait(5); assertEquals(30, scene.need)
        scene.wake(1.5f); assertEquals(0, scene.need); wait(2); assertEquals(30, scene.need)
        for (event in listOf<() -> Unit>({ scene.pulse(3f) }, { scene.shape = Shape(Kind.GLYPH, Way.ADB) }, { scene.ways(one, none) }, { scene.touching = true; scene.move(1f); scene.touching = false })) {
            event(); scene.move(1f); assertEquals(0, scene.need); wait(6); assertEquals(30, scene.need)
        }
        // A screen that shows one frame a second rests as soon as any other.
        scene.wake(); repeat(4) { scene.move(2.5f, seconds = 1f) }; assertEquals(30, scene.need)
        // Saying the same again is not news, and work under way keeps the scene smoother than plain rest.
        scene.shape = Shape(Kind.GLYPH, Way.ADB); scene.ways(one, none); assertEquals(30, scene.need)
        scene.ways(none, one); wait(5); assertEquals(60, scene.need)
    }

    @Test fun aFailureIsToldInPlainWords() {
        assertEquals("Chưa làm được. Máy đang không có mạng.", Failed.words("OUTCOME_UNCERTAIN", "UnknownHostException < GaiException Capability failed or outcome uncertain; inspect state"))
        assertEquals("App không chắc đã xong chưa. Xem lại kết quả trước khi thử lại.", Failed.words("OUTCOME_UNCERTAIN", "IOException"))
        assertEquals("Chưa làm được. ADB chưa nối.", Failed.words("ADB_NOT_CONNECTED", "Wireless ADB is not connected"))
        assertEquals("Chưa làm được. Mã lỗi: NO_TEXT.", Failed.words("NO_TEXT", "Nothing to copy"))
        assertEquals("Chưa làm được. Mã lỗi: IllegalStateException.", Failed.words(null, "IllegalStateException something in English"))
    }

    // An app that is already open is told to the owner as a sentence.
    @Test fun anAppAlreadyOpenIsToldInTheOwnersWords() {
        assertEquals("Chưa làm được. Ứng dụng này đang mở trên màn hình của bạn.", Failed.words("APP_ON_MAIN_SCREEN", "x is open on the owner's screen"))
    }
    @Test fun everyStepOfAJobHasAName() {
        for (action in com.mobilemcp.pro.service.jobActions) assertNotEquals(action, WorkWords.step(action))
    }
    @Test fun clearingTheSharedFolderIsToldAsDeleting() =
        assertEquals("Xoá tệp trong thư mục chung", WorkWords.of("capability", JsonParser.parseString("""{"op":"tree_remove"}""").asJsonObject) { it }!!.first)
}

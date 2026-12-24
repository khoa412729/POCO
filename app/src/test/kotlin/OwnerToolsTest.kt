import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.mobilemcp.pro.home.*
import com.mobilemcp.pro.service.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the owner does on the pages without the AI: jobs run again, Debian's own work, packages and versions. */
class OwnerToolsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun obj(s: String): JsonObject = JsonParser.parseString(s).asJsonObject
    private val id = "0123456789abcdef0123456789abcdef"
    private fun plan(first: String = """{"action":"click","target":{"package":"a.b","label":"Gửi","display_id":23},"post":{"package":"a.b","label":"Đã gửi","display_id":23}}""") =
        obj("""{"job_id":"$id","title":"Gửi lời chào","sender":"Claude","budget_ms":9000,"steps":[$first,
            {"action":"set_text","text":"chào","target":{"package":"a.b","view_id":"box","display_id":23},"post":{"package":"a.b","view_id":"box","text_equals":"chào","display_id":23}}]}""")

    // Jobs kept to run again.
    @Test fun whatAJobTypesReachesTheDiskOnlyWhenTheOwnerSavesIt() {
        val saved = SavedJobs(folder.root); saved.hold(plan())
        assertEquals(0, folder.root.walk().count { it.isFile }); assertTrue(saved.holds(id))
        val kept = saved.save(id, "Chào buổi sáng", 5)!!
        assertEquals("Chào buổi sáng", kept.name); assertTrue("chào" in folder.root.walk().filter { it.isFile }.single().readText())
        assertEquals(listOf("Chào buổi sáng"), SavedJobs(folder.root).all().map { it.name })
        assertEquals("a.b", kept.app); assertEquals(2, kept.total)
        saved.rename(kept.id, "Chào"); assertEquals("Chào", saved.all().single().name)
        saved.remove(kept.id); assertEquals(0, saved.all().size); assertEquals(0, folder.root.walk().count { it.isFile })
    }
    @Test fun aJobNoLongerInMemoryCannotBeSaved() {
        val saved = SavedJobs(folder.root); assertNull(saved.save(id, "x", 5)); assertFalse(saved.holds(id))
        saved.hold(plan()); repeat(40) { n -> saved.hold(plan().apply { addProperty("job_id", "%032x".format(n)) }) }
        assertFalse("the oldest makes room", saved.holds(id)); assertTrue(saved.holds("%032x".format(39)))
    }
    @Test fun aSavedJobRunsOnTheHiddenScreenThereIsNow() {
        val saved = SavedJobs(folder.root); saved.hold(plan()); val again = saved.save(id, "Chào", 5)!!.again("f".repeat(32), "bạn")
        assertEquals("f".repeat(32), again["job_id"].asString); assertEquals("Chào", again["title"].asString); assertEquals("bạn", again["sender"].asString); assertEquals(9000, again["budget_ms"].asInt)
        assertFalse("a display that may be gone is not asked for", "display_id" in again.toString())
        assertEquals(2, jobValidate(again).size)
    }
    @Test fun theOwnersOwnScreenStaysTheOwnersOwnScreen() {
        val saved = SavedJobs(folder.root); saved.hold(JsonParser.parseString(plan().toString().replace("\"display_id\":23", "\"display_id\":0")).asJsonObject)
        val kept = saved.save(id, "Chào", 5)!!
        assertEquals(4, Regex("\"display_id\":0").findAll(kept.again("f".repeat(32), "bạn").toString()).count())
        assertEquals("a.b" to 0, kept.opens)
    }
    @Test fun theAppIsOpenedFirstWhenTheJobDoesNotDoIt() {
        val saved = SavedJobs(folder.root); saved.hold(plan()); assertEquals("a.b" to null, saved.save(id, "x", 5)!!.opens)
        saved.hold(plan("""{"action":"open","package":"a.b","post":{"package":"a.b","label":"Trò chuyện"}}""")); assertNull(saved.save(id, "x", 6)!!.opens)
    }
    @Test fun aSavedJobShowsWhatItWillType() {
        val saved = SavedJobs(folder.root); saved.hold(plan()); assertEquals(listOf("Chạm “Gửi”", "Gõ “chào”"), saved.save(id, "x", 5)!!.steps { "App" })
        saved.hold(plan("""{"action":"open","package":"a.b","post":{"package":"a.b","label":"Trò chuyện"}}""")); assertEquals("Mở App", saved.save(id, "x", 6)!!.steps { "App" }[0])
    }

    // Debian's own work.
    @Test fun aJobInDebianIsToldInPlainWords() {
        fun job(rest: String) = GuestJob(obj("""{"id":"1224-101500-ab12","title":null,"command":"npm test\nxong","cwd":"/home/droid","created":"2026-12-24T03:15:00Z","runs":1,"repeat":0,$rest}"""))
        val run = job(""""state":"running""""); assertTrue(run.running); assertEquals("Cài hoặc chạy gói Node", run.title); assertEquals(1_798_082_100_000L, run.created)
        assertEquals("Xong sau 2 phút", job(""""state":"done","exit_code":0,"signal":null,"ended":"2026-12-24T03:17:00Z"""").result)
        val bad = job(""""state":"done","exit_code":2,"signal":null,"ended":"2026-12-24T03:17:00Z""""); assertEquals("Lỗi sau 2 phút, mã 2", bad.result); assertFalse(bad.fine)
        assertEquals("Bị ngắt giữa chừng sau 2 phút", job(""""state":"done","exit_code":null,"signal":"KILL","ended":"2026-12-24T03:17:00Z"""").result)
        assertEquals("Đã dừng sau 2 phút", job(""""state":"stopped","exit_code":null,"signal":"TERM","ended":"2026-12-24T03:17:00Z"""").result)
        assertEquals("Đứt giữa chừng vì Debian tắt", job(""""state":"cut","reason":"debian_stopped"""").result); assertEquals("Đứt giữa chừng, có thể do máy thiếu bộ nhớ", job(""""state":"cut","reason":"killed"""").result)
        assertEquals("Không chạy được: không có quyền", job(""""state":"failed","error":"không có quyền"""").result)
    }
    @Test fun aJobWithoutANameIsCalledByWhatItDoes() {
        fun job(command: String) = GuestJob(JsonObject().apply { addProperty("id", "a"); addProperty("command", command); addProperty("state", "running") })
        val sent = job("export POCO_ANDROID_SOCKET='/tmp/poco-android.8y1Va94t/android.sock' NOVA_ANDROID_SOCKET='/tmp/poco-android.8y1Va94t/android.sock';\ncd ~/x; git push -q origin main")
        assertEquals("Đẩy mã lên GitHub", sent.title); assertEquals("the way back to Android is not the sender's", "cd ~/x; git push -q origin main", sent.command)
        val look = job("ls -la ~/ra; wc -l ~/ra/*.py"); assertEquals("Xem tệp", look.title); assertEquals("ls, wc", look.tools); assertEquals("Chạy lệnh", job("read word; printf x").title)
    }
    @Test fun aCommandGivesUpTheNamesOfItsPrograms() {
        assertEquals(listOf("device_ui.py"), programsIn("sudo timeout 60 python3 -u tests/device_ui.py --key hunter"))
        assertEquals(listOf("cat", "ls"), programsIn("cat <<EOF > /tmp/x\npassword hunter\nEOF\nls")); assertEquals(listOf("sleep"), programsIn("sleep 20"))
        assertEquals(listOf("git push", "gh pr"), programsIn("bash -lc 'cd x && git push && A=1 gh pr view \"a;b\"'")); assertEquals(listOf("python3"), programsIn("python3 -m unittest 2>&1"))
        assertEquals(listOf("poco-job", "head"), programsIn("poco-job list 2>/dev/null | head -4 # note; rm x")); assertEquals(emptyList<String>(), programsIn("cd x"))
    }
    @Test fun debiansJobsPutWhatRunsFirst() {
        fun line(id: String, state: String, at: String) = """{"id":"$id","title":"$id","command":"x","created":"2026-12-24T0$at:00:00Z","state":"$state"}"""
        val jobs = Guest.jobs(listOf(line("a", "done", "1"), line("b", "running", "2"), line("c", "done", "3"), "not json").joinToString("\n"))
        assertEquals(listOf("b", "c", "a"), jobs.map { it.id })
    }
    @Test fun oneJobInDebianIsShownOnce() {
        val job = GuestJob(obj("""{"id":"a","title":"Kiểm tra","command":"python3 -m unittest","created":"2026-12-24T03:15:00Z","state":"running"}""")); val at = job.created
        fun d(where: Where, since: Long, afar: Boolean = false) = Doing("Python", "", since, where, afar = afar)
        val (left, jobs) = Guest.once(listOf(d(Where.DEBIAN, at + 1500), d(Where.DEBIAN, at - 60_000), d(Where.PHONE, at)), listOf(job))
        assertEquals(listOf(at - 60_000, at), left.map { it.since }); assertEquals(listOf(false), jobs.map { it.second })
        assertEquals(listOf(true), Guest.once(listOf(d(Where.DEBIAN, at, true)), listOf(job)).second.map { it.second })
        assertEquals("mới đây", Past.since(at, at + 5000)); assertEquals("5 phút trước", Past.since(at, at + 300_000))
    }
    @Test fun anAssistantInDebianSaysHowItIs() {
        fun told(active: String, sub: String = "running", procs: String = "3", load: String = "loaded") = Guest.helper("LoadState=$load\nActiveState=$active\nSubState=$sub\nActiveEnterTimestamp=@1798106048\n$procs")
        assertEquals(1_798_106_048_000L, told("active").since); assertEquals(HelperHere.ON, told("active").state)
        assertEquals("the wrapper waits alone for a network", HelperHere.NO_NETWORK, told("active", procs = "1").state)
        assertEquals(HelperHere.STARTING, told("activating", "auto-restart").state); assertEquals(HelperHere.OFF, told("failed", "failed").state); assertEquals(HelperHere.OFF, told("inactive", "dead", "").state)
        assertEquals(HelperHere.ABSENT, told("inactive", "dead", "", "not-found").state)
        assertEquals(listOf("poco-claude-remote.service", "poco-codex-remote.service"), Helper.values().map { it.service })
        for (h in Helper.values()) { assertTrue(h.service in h.look); assertEquals("sudo -n systemctl restart ${h.service}", h.restart) }
    }
    @Test fun aPairingCodeIsReadFromTheLastLine() {
        val code = Guest.pairing("note\n{\"pairingCode\":\"${"1".repeat(78)}\",\"manualPairingCode\":\"ABCD-E12F\",\"environmentId\":\"x\",\"expiresAt\":1798130760}\n")
        assertEquals("ABCD-E12F", code.first); assertEquals(1_798_130_760_000L, code.second)
        assertTrue(runCatching { Guest.pairing("") }.isFailure); assertTrue(runCatching { Guest.pairing("{\"expiresAt\":1}") }.isFailure)
    }

    // What the owner clears away.
    @Test fun clearingTheRecordLeavesWhatRunsAndWhatWasSaved() {
        val journal = folder.newFolder("journal"); val other = "f".repeat(32); val saved = SavedJobs(folder.newFolder("saved")); saved.hold(plan()); saved.save(id, "Chào", 5)
        for (name in listOf("$id.json", "$id.json.bak", "$other.json", "notes.txt")) java.io.File(journal, name).writeText("{}")
        assertEquals(1, forgetJobs(journal, setOf(other)))
        assertEquals(setOf("$other.json", "notes.txt"), journal.list()!!.toSet()); assertEquals(1, saved.all().size)
        assertEquals("one that runs stays", 0, forgetJobs(journal, setOf(other), other)); assertEquals(1, forgetJobs(journal, emptySet(), other))
        assertEquals(0, forgetJobs(journal, emptySet(), "../saved/$id")); assertEquals(1, saved.all().size)
        assertEquals(0, forgetJobs(java.io.File(folder.root, "none"), emptySet()))
    }
    @Test fun clearingTheLastCommandsLeavesWhatIsUnderWay() {
        val under = LiveWork.begin("Đang làm dở", Where.PHONE); LiveWork.end(LiveWork.begin("Đã xong rồi", Where.PHONE), true)
        LiveWork.forget(); assertEquals(0, LiveWork.recent(System.currentTimeMillis() + 60_000).size)
        assertTrue(LiveWork.now().any { it.title == "Đang làm dở" }); LiveWork.end(under, true)
    }
    @Test fun debianIsAskedToForgetByName() { assertEquals("poco-job remove 'a-1'", Guest.forget("a-1")) }
    @Test fun aFolderInDebianIsReadFoldersFirst() {
        val f = Guest.folder("""{"path":"/home/droid/AI-Workspace","parent":"/home/droid","items":[{"name":"b.txt","size":5,"at":2},{"name":"a.txt","size":9,"at":3},{"name":"Zed","dir":true}]}""")
        assertEquals(listOf("Zed", "a.txt", "b.txt"), f.items.map { it.name }); assertEquals("/home/droid", f.parent); assertEquals("/home/droid/AI-Workspace/a.txt", f.at("a.txt"))
        assertEquals("""'it'\''s'""", Guest.quote("it's"))
    }
    @Test fun aNameAlreadyTakenGetsANumber() {
        assertEquals("a.txt", freeName("a.txt", emptySet())); assertEquals("a (2).txt", freeName("a.txt", setOf("a.txt"))); assertEquals("a (3)", freeName("a", setOf("a", "a (2)")))
    }

    // Packages.
    @Test fun aPackageOfPartsHasOneBase() {
        assertEquals("splits/base-master.apk", baseEntry(listOf("splits/base-master.apk", "splits/base-vi.apk"), null)); assertEquals("base.apk", baseEntry(listOf("config.vi.apk", "base.apk"), null))
        assertEquals("org.x.apk", baseEntry(listOf("config.arm64_v8a.apk", "org.x.apk"), "org.x")); assertEquals("only.apk", baseEntry(listOf("only.apk"), null)); assertNull(baseEntry(listOf("a.apk", "b.apk"), null))
    }
    @Test fun aLinkGivesTheFileItsName() {
        assertEquals("App 1.2.apk", packageName("https://a.b/x/App%201.2.apk?token=1#x")); assertEquals("App.xapk", packageName("https://a.b/App.xapk")); assertEquals("goi-tu-a.b.apk", packageName("https://a.b/download?id=7"))
    }
    @Test fun androidsReasonIsToldInPlainWords() {
        assertEquals("Bản này cũ hơn bản trong máy, Android không cho cài đè.", installWhy("INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected"))
        assertEquals("Bản trong máy do người khác ký, Android không cho cài đè. Phải gỡ bản cũ trước.", installWhy("INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package a.b signatures do not match"))
        assertEquals("Android chưa cho app này cài ứng dụng.", installWhy("Android installation source permission required"))
        assertEquals("Máy không đủ chỗ trống.", installWhy("INSTALL_FAILED_INSUFFICIENT_STORAGE")); assertEquals("Gói này không hợp với máy.", installWhy("INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract"))
        assertEquals("Thiếu một phần của gói cài.", installWhy("INSTALL_FAILED_MISSING_SPLIT: Missing split")); assertEquals("Android không cài được bản này.", installWhy(null))
    }

    @Test fun anAppNotYetInThePhoneIsStillInstalledWhenTheOwnerAsks() {
        fun file(json: String) = firstInstall(JsonParser.parseString(json).asJsonObject)
        assertEquals("a.apk", file("""{"state":"NOT_VISIBLE_OR_NOT_INSTALLED","name":"a.apk"}"""))
        assertNull(file("""{"state":"SAME_VERSION","name":"a.apk"}""")); assertNull(file("""{"state":"OLDER_VERSION","name":"a.apk"}""")); assertNull(file("""{"state":"NOT_VISIBLE_OR_NOT_INSTALLED"}"""))
    }

    // Versions and sources.
    @Test fun theChosenFileIsFoundAgainInTheNextVersion() {
        val p = Regex(assetPattern("App-v1.2.3-arm64-v8a(beta).apk")); assertTrue(p.containsMatchIn("App-v1.10-arm64-v8a(beta).apk")); assertFalse(p.containsMatchIn("App-v1.10-x86.apk")); assertFalse(p.containsMatchIn("Other-App-v1.2-arm64-v8a(beta).apk"))
        assertFalse("the kind of processor is part of the name, not of the version", Regex(assetPattern("App-1.0-arm64-v8a.apk")).containsMatchIn("App-1.0-arm64-v9a.apk"))
        assertTrue(Regex(assetPattern("app-x86_64-20251224.apk")).containsMatchIn("app-x86_64-20260101.apk"))
    }
    @Test fun everySourceListsItsVersionsTheSameWay() {
        fun tags(kind: String, json: String) = releaseRows(kind, JsonParser.parseString(json)).map { it["tag"].asString + (if (it["prerelease"]?.asBoolean == true) "*" else "") }
        assertEquals(listOf("v2*", "v1"), tags("github", """[{"tag_name":"v3","draft":true},{"tag_name":"v2","prerelease":true,"published_at":"2026-01-02T00:00:00Z"},{"tag_name":"v1","prerelease":false}]"""))
        assertEquals(listOf("v2"), tags("gitlab", """[{"tag_name":"v2","released_at":"2026-01-02T00:00:00Z","upcoming_release":false}]"""))
        assertEquals(listOf("2.0", "1.9"), tags("fdroid", """{"packageName":"a.b","suggestedVersionCode":20,"packages":[{"versionName":"1.9","versionCode":19},{"versionName":"2.0","versionCode":20}]}"""))
        assertEquals("2026-01-02T00:00:00Z", releaseRows("gitlab", JsonParser.parseString("""[{"tag_name":"v2","released_at":"2026-01-02T00:00:00Z"}]"""))[0]["published_at"].asString)
    }
    @Test fun aPastedLinkIsASource() {
        assertEquals("https://gitlab.com/a/b", sourceLink(" gitlab.com/a/b ")); assertEquals("https://f-droid.org/packages/a.b/", sourceLink("https://f-droid.org/packages/a.b/"))
        assertNull(sourceLink("Obtainium")); assertNull(sourceLink("trình duyệt web")); assertNull(sourceLink("org.fdroid.fdroid"))
    }
    @Test fun aDailyUpdateDownloadsOnlyWhatIsNew() {
        fun settled(s: String) = settled(obj(s))
        assertTrue(settled("""{"state":"SAME_VERSION"}""")); assertTrue(settled("""{"state":"NOT_VISIBLE_OR_NOT_INSTALLED"}""")); assertTrue(settled("""{"state":"TRACK_ONLY"}"""))
        assertTrue(settled("""{"state":"APK_INSPECTION_REQUIRED","latest_version_normalized":"1.2","installed_version_normalized":"1.2"}"""))
        assertFalse(settled("""{"state":"APK_INSPECTION_REQUIRED","latest_version_normalized":"1.3","installed_version_normalized":"1.2"}""")); assertFalse(settled("""{"state":"UPDATE_AVAILABLE"}"""))
        assertFalse(settled("""{"state":"APK_INSPECTION_REQUIRED","latest_version_normalized":null,"installed_version_normalized":null}"""))
    }

    // The hidden screen.
    @Test fun onlyAppsOnAHiddenScreenAreShown() {
        fun w(display: Int, app: String?, window: Int, on: Boolean = false) = HiddenWindow(display, app, window, on)
        val seen = hiddenApps(listOf(w(0, "a.owner", 1), w(181, "com.android.virtualization.terminal", 2), w(23, "a.b", 3), w(23, "a.b", 4, true), w(24, null, 5), w(25, "c.d", 6)))
        assertEquals(listOf(4 to "a.b", 6 to "c.d"), seen.map { it.window to it.app })
    }
}

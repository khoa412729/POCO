package com.mobilemcp.pro.service

import android.view.inputmethod.EditorInfo
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

/** The app does not refuse what Android and the screen allow. */
class OpenRuntimeTest {
    private fun obj(s: String): JsonObject = JsonParser.parseString(s).asJsonObject

    @Test fun aPageTooLongToReadWholeStillHasItsVisibleTargets() {
        val frame=obj("""{"package":"example.app","truncated":true,"sensitive_fields_omitted":true,
            "geometry":{"window_bounds_verified":true,"display_id":42},"nodes":[
              {"text":"Open","text_complete":true,"enabled":true,"clickable":true}]}""")
        assertEquals(1,jobMatching(frame,obj("""{"package":"example.app","label":"Open","display_id":42}"""),"click").size)
    }

    @Test fun aJobNeedNotDeclareAnEffectOrTheTextItReplaces() {
        val id="a".repeat(32);val editor=""""package":"example.app","view_id":"example.app:id/q""""
        jobValidate(obj("""{"job_id":"$id","steps":[
            {"action":"click","target":{$editor},"post":{$editor}},
            {"action":"set_text","text":"x","target":{$editor},"post":{$editor,"text_equals":"x"}}]}"""))
    }

    @Test fun everyKeyAndroidKnowsCanBeSent() {
        val android=mapOf("KEYCODE_DPAD_LEFT" to 21,"KEYCODE_DEL" to 67,"KEYCODE_ENTER" to 66,"KEYCODE_TAB" to 61,"KEYCODE_FORWARD_DEL" to 112)
        val code={ name: String -> android[name] ?: 0 }
        assertEquals(listOf(21,67,66,61,112),listOf("left","backspace","enter","KEYCODE_TAB","delete").map { editingKey(it,code) })
        assertNull(editingKey("no such key",code))
    }

    @Test fun theActionKeyDoesWhatTheEditorAsksFor() {
        assertEquals(EditorInfo.IME_ACTION_SEND,editorAction(0,EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI))
        assertEquals(EditorInfo.IME_ACTION_SEARCH,editorAction(0,EditorInfo.IME_ACTION_UNSPECIFIED))
        assertEquals(99,editorAction(99,EditorInfo.IME_ACTION_GO))
    }

    // Two slow presses are not a double tap to any app.
    @Test fun aDoubleTapIsQuickUnlessAskedOtherwise() {
        assertEquals(75L,gestureMillis("tap_xy"));assertEquals(75L,gestureMillis("double_tap_xy"))
        assertEquals(650L,gestureMillis("long_xy"));assertEquals(320L,gestureMillis("swipe_xy"))
    }

    // Selecting text opens small windows of the same app that never take input.
    @Test fun theWindowThatTakesInputIsTheOneRead() {
        fun chosen(vararg w:Pair<String,Boolean>)=inputWindow(w.toList()) { it.second }?.first
        assertEquals("app",chosen("toolbar" to false,"handle" to false,"app" to true))
        assertEquals("menu",chosen("menu" to true,"app" to false))
        assertEquals("app",chosen("app" to false))
        assertNull(chosen("one" to false,"two" to false))
        assertNull(chosen())
    }

    @Test fun aPhotoTurnedByTheCameraIsReadUpright() {
        assertEquals(Turn(0,false),turned(1));assertEquals(Turn(0,false),turned(0))
        assertEquals(Turn(180,false),turned(3));assertEquals(Turn(90,false),turned(6));assertEquals(Turn(270,false),turned(8))
        assertEquals(Turn(0,true),turned(2));assertEquals(Turn(180,true),turned(4));assertEquals(Turn(270,true),turned(5));assertEquals(Turn(90,true),turned(7))
        assertEquals(1080 to 1920,turned(6).size(1920,1080));assertEquals(1920 to 1080,turned(3).size(1920,1080))
    }

    @Test fun appNamesAreReadOnceUntilTheAppChanges() {
        val asked=mutableListOf<String>();val names=AppNames()
        fun name(key:String)=names.of(key) { asked+=key;"Tên "+key }
        assertEquals("Tên a|1|vi",name("a|1|vi"));name("a|1|vi");name("a|2|vi")
        assertEquals(listOf("a|1|vi","a|2|vi"),asked)
    }

    @Test fun aTransferThatNeverStartedSaysSo() {
        val folder=kotlin.io.path.createTempDirectory("transfer").toFile()
        try {
            val missing=assertThrows(StateMismatch::class.java) { transferNote(java.io.File(folder,"x.json")) }
            assertEquals("transfer_id",missing.argument)
            java.io.File(folder,"y.json").writeText("""{"name":"a"}""")
            assertEquals("a",transferNote(java.io.File(folder,"y.json"))["name"].asString)
        } finally { folder.deleteRecursively() }
    }
}

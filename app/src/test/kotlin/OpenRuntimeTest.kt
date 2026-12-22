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
}

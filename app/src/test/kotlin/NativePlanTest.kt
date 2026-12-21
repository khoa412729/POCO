package com.mobilemcp.pro.service

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class NativePlanTest {
    private fun obj(s:String) = JsonParser.parseString(s).asJsonObject

    @Test fun onlyObjectOrderIsIrrelevantToIdentity() {
        val plan=obj("""{"job_id":"a","steps":[{"b":2,"a":1},{"a":2}]}""")
        val equivalent=obj("""{"steps":[{"a":1,"b":2},{"a":2}],"job_id":"a"}""")
        val reordered=obj("""{"steps":[{"a":2},{"a":1,"b":2}],"job_id":"a"}""")
        assertEquals(jobDigest(plan),jobDigest(equivalent))
        assertNotEquals(jobDigest(plan),jobDigest(reordered))
        assertNotEquals(jobDigest(plan,true),jobDigest(equivalent,true))
    }

    @Test fun aTruncatedLabelCannotAuthorizeAnExactClick() {
        val frame=obj("""{"package":"example.app","truncated":false,"sensitive_fields_omitted":false,
            "geometry":{"window_bounds_verified":true,"display_id":42},"nodes":[
              {"text":"Open","text_complete":false,"enabled":true,"clickable":true}
            ]}""")
        val selector=obj("""{"package":"example.app","label":"Open","display_id":42}""")
        assertTrue(jobMatching(frame,selector,"click").isEmpty())
        frame.getAsJsonArray("nodes")[0].asJsonObject.addProperty("text_complete",true)
        assertEquals(1,jobMatching(frame,selector,"click").size)
        selector.addProperty("display_id",0)
        assertTrue(jobMatching(frame,selector,"click").isEmpty())
    }

    @Test fun managedTargetIsDistinctFromPhysicalReadback() {
        val plan=obj("""{"job_id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","steps":[
            {"action":"set_text","text":"T","expected_before":"",
             "target":{"package":"example.app","view_id":"example.app:id/text"},
             "post":{"package":"example.app","view_id":"example.app:id/text","text_equals":"T","display_id":0}}
        ]}""")
        assertThrows(IllegalArgumentException::class.java) { jobValidate(plan) }
        plan.getAsJsonArray("steps")[0].asJsonObject.getAsJsonObject("post").remove("display_id")
        assertEquals(1,jobValidate(plan).size)
    }

    @Test fun aSendClickNeedsNoSeparateConfirmation() {
        val plan=obj("""{"job_id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","steps":[
            {"action":"click","effect":"send",
             "target":{"package":"example.app","label":"Send"},
             "post":{"package":"example.app","label":"Sent"}}
        ]}""")
        assertEquals(1,jobValidate(plan).size)
    }

    @Test fun onlyAMovedTargetIsReobservedBeforeDispatch() {
        fun rejected(data: String?) = com.mobilemcp.pro.model.CommandResponse(
            null, false, data?.let { obj(it) }, "Node changed")
        val moved = rejected("""{"action_dispatched":false,"code":"UI_PRECONDITION_FAILED","stale_target":true}""")
        assertTrue(jobRetryStaleTarget("set_text", moved, 1000))
        assertTrue(jobRetryStaleTarget("click", moved, 1000))
        // Opening an app, too little time, or any other precondition is final.
        assertFalse(jobRetryStaleTarget("open", moved, 1000))
        assertFalse(jobRetryStaleTarget("set_text", moved, STALE_RETRY_MARGIN_MS))
        assertFalse(jobRetryStaleTarget("set_text",
            rejected("""{"action_dispatched":false,"code":"UI_PRECONDITION_FAILED"}"""), 1000))
        // Disabled, sensitive or invisible targets carry no stale flag; an uncertain
        // or acknowledged dispatch is never repeated, whatever its flags say.
        assertFalse(jobRetryStaleTarget("set_text", rejected("""{"stale_target":true}"""), 1000))
        assertFalse(jobRetryStaleTarget("set_text",
            rejected("""{"action_dispatched":true,"stale_target":true}"""), 1000))
        assertFalse(jobRetryStaleTarget("set_text",
            rejected("""{"action_dispatched":"false","stale_target":"true"}"""), 1000))
        assertFalse(jobRetryStaleTarget("set_text", rejected(null), 1000))
        assertFalse(jobRetryStaleTarget("set_text", com.mobilemcp.pro.model.CommandResponse(
            null, true, obj("""{"action_dispatched":false,"stale_target":true}""")), 1000))
    }
}

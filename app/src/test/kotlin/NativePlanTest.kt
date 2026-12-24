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
        // What Android had remembered of the node was old. The next look is fresh and has to match again.
        assertTrue(jobRetryStaleTarget("click", com.mobilemcp.pro.model.CommandResponse(
            null, false, obj("""{"action_dispatched":false}"""), "Node changed", code = "NODE_CHANGED"), 1000))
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

    private fun screen(nodes:String) = obj("""{"package":"example.app","geometry":{"window_bounds_verified":true,"display_id":42},"nodes":[$nodes]}""")
    private val wifi=obj("""{"package":"example.app","label":"Wi-Fi","display_id":42}""")
    private val label=""""text":"Wi-Fi","text_complete":true,"enabled":true"""
    private fun ids(frame:com.google.gson.JsonObject,kind:String?)=jobMatching(frame,wifi,kind).map { it["id"].asString }

    // A settings row is one pressable box around a label that is not pressable itself.
    @Test fun aLabelInsideARowPressesTheRow() {
        val row=""""id":"row","enabled":true,"clickable":true,"long_clickable":false,"bounds":[0,100,700,200]"""
        val text="""{"id":"label",$label,"clickable":false,"bounds":[80,120,300,160]}"""
        assertEquals(listOf("row"),ids(screen("{$row},$text"),"click"))
        assertEquals(listOf("label"),ids(screen("{$row},$text"),null))
        assertEquals("the row takes no long press",emptyList<String>(),ids(screen("{$row},$text"),"long_click"))
        assertEquals("a row that ends inside the label",emptyList<String>(),ids(screen("""{"id":"row","enabled":true,"clickable":true,"bounds":[0,100,200,200]},$text"""),"click"))
        assertEquals("a disabled row",emptyList<String>(),ids(screen("""{"id":"row","enabled":false,"clickable":true,"bounds":[0,100,700,200]},$text"""),"click"))
    }
    @Test fun nestedRowsPressTheInnermostAndOverlappingOnesNone() {
        val text="""{"id":"label",$label,"clickable":false,"bounds":[80,120,300,160]}"""
        val page="""{"id":"page","enabled":true,"clickable":true,"bounds":[0,0,700,900]}"""
        val row="""{"id":"row","enabled":true,"clickable":true,"bounds":[0,100,700,200]}"""
        val across="""{"id":"across","enabled":true,"clickable":true,"bounds":[60,0,400,900]}"""
        assertEquals(listOf("row"),ids(screen("$page,$row,$text"),"click"))
        assertEquals(emptyList<String>(),ids(screen("$row,$across,$text"),"click"))
    }
    @Test fun aPressableLabelIsStillPressedItself() {
        val row="""{"id":"row","enabled":true,"clickable":true,"bounds":[0,100,700,200]}"""
        assertEquals(listOf("label"),ids(screen("""$row,{"id":"label",$label,"clickable":true,"bounds":[80,120,300,160]}"""),"click"))
        val twice="""{"id":"a",$label,"clickable":false,"bounds":[80,120,300,160]},{"id":"b",$label,"clickable":false,"bounds":[80,130,300,150]}"""
        assertEquals("two labels name no single row",emptyList<String>(),ids(screen("$row,$twice"),"click"))
    }
    // The hint names an editor before and after something is typed into it.
    @Test fun anEditorKeepsItsNameOnceItHasText() {
        val box=obj("""{"package":"example.app","label":"Tìm kiếm","text_equals":"abc","display_id":42}""")
        val typed=screen("""{"id":"e","text":"abc","text_complete":true,"hint":"Tìm kiếm","hint_complete":true,"editable":true,"enabled":true}""")
        assertEquals(1,jobMatching(typed,box,null).size)
        typed.getAsJsonArray("nodes")[0].asJsonObject.addProperty("hint_complete",false)
        assertEquals(0,jobMatching(typed,box,null).size)
    }

    @Test fun aListIsScrolledByNameOrAsTheLargestOne() {
        val tabs="""{"id":"tabs","view_id":"example.app:id/tabs","enabled":true,"scrollable":true,"bounds":[0,0,700,100]}"""
        val list="""{"id":"list","view_id":"example.app:id/list","enabled":true,"scrollable":true,"bounds":[0,100,700,900]}"""
        val text="""{"id":"label",$label,"clickable":false,"bounds":[80,120,300,160]}"""
        val frame=screen("$tabs,$list,$text")
        assertEquals("list",jobList(frame,wifi)!!["id"].asString)
        assertEquals(listOf("tabs"),jobMatching(frame,obj("""{"package":"example.app","view_id":"example.app:id/tabs","display_id":42}"""),"scroll_forward").map { it["id"].asString })
        assertEquals("the list around a label",listOf("list"),ids(frame,"scroll_backward"))
        assertNull(jobList(screen(text),wifi))
        assertNull("another display",jobList(frame,obj("""{"package":"example.app","label":"x","display_id":7}""")))
    }
    @Test fun chainsCanScrollGoBackAndLongPress() {
        val post=""""post":{"package":"example.app","label":"Pin"}"""
        fun plan(step:String)=obj("""{"job_id":"${"a".repeat(32)}","steps":[$step]}""")
        fun wrong(step:String)=(assertThrows(InvalidArgument::class.java) { jobValidate(plan(step)) }).argument
        for(step in listOf("""{"action":"scroll_forward",$post}""","""{"action":"scroll_backward","target":{"package":"example.app","view_id":"x"},$post}""",
                """{"action":"back",$post}""","""{"action":"long_click","target":{"package":"example.app","label":"Pin"},$post}"""))
            assertEquals(1,jobValidate(plan(step)).size)
        assertEquals("steps[0].target",wrong("""{"action":"long_click",$post}"""))
        assertEquals("steps[0].target.view_id",wrong("""{"action":"scroll_forward","target":{"package":"example.app"},$post}"""))
        assertEquals("steps[0].post",wrong("""{"action":"back"}"""))
    }

    // An app the owner has open is refused before anything is sent, so the chain has no doubt to report.
    @Test fun aRefusalBeforeAndroidIsNotAnUncertainOutcome() {
        fun sent(code:String,data:String?=null,success:Boolean=false)=!jobNothingSent(com.mobilemcp.pro.model.CommandResponse(
            null,success,data?.let(::obj),"x",code=code))
        assertFalse(sent("APP_ON_MAIN_SCREEN"));assertFalse(sent("DISPLAY_UNAVAILABLE"))
        assertFalse(sent("NODE_CHANGED","""{"action_dispatched":false}"""))
        assertTrue(sent("EXECUTION_FAILED"));assertTrue(sent("ACTION_REJECTED"));assertTrue(sent("EXPIRED_DURING_EXECUTION"))
        assertTrue(sent("APP_ON_MAIN_SCREEN",success=true))
    }

    // Which step stopped, and whether it was its target or its result that was missing.
    private fun words(change:String)=jobStopWords(obj("""{"state":"FAILED","total":3,"active_step":1,"active_action":"click","phase":"PREPARED","reason":"DEADLINE"}""").apply {
        obj(change).entrySet().forEach { (k,v) -> add(k,v) } })
    @Test fun aStoppedChainSaysWhereAndWhy() {
        assertEquals("Step 2 of 3 (click) was not sent: no match for its target on screen",words("""{"matches":0}"""))
        assertEquals("Step 2 of 3 (click) was not sent: 4 matches for its target, one is needed",words("""{"matches":4}"""))
        assertEquals("Step 2 of 3 (click) was not sent: its target is on screen but does not take this action",words("""{"matches":1}"""))
        assertEquals("Step 2 of 3 (click) was not sent: the app's window could not be read",words("{}"))
        assertEquals("Step 2 of 3 (click) was not sent: the app's window could not be read (No isolated display session)",words("""{"unread":"No isolated display session"}"""))
        assertEquals("Step 2 of 3 (click) was sent, but the app's window could not be read (Screen is off)",words("""{"phase":"AWAITING_POST","unread":"Screen is off"}"""))
        assertEquals("Step 2 of 3 (click) was sent, but the expected result was not on screen in time",words("""{"phase":"AWAITING_POST","matches":0}"""))
        assertEquals("Step 2 of 3 (click) was sent, but the expected result matched 2 places, one is needed",words("""{"phase":"AWAITING_POST","matches":2}"""))
        assertEquals("Step 2 of 3 (assert) stopped: the expected result was not on screen in time",words("""{"active_action":"assert","matches":0}"""))
        assertEquals("Step 2 of 3 (scroll_forward) stopped: the expected result was not on screen in time",words("""{"active_action":"scroll_forward","matches":0}"""))
        assertEquals("Step 2 of 3 (click) stopped: Android rejected action",words("""{"reason":"ACTION_REJECTED","detail":"Android rejected action"}"""))
        assertEquals("Step 2 of 3 (click) stopped: EDITOR_BEFORE_CHANGED",words("""{"reason":"EDITOR_BEFORE_CHANGED"}"""))
        assertEquals("Step 2 of 3 (click) was cancelled",words("""{"reason":"CANCELLED","state":"CANCELLED"}"""))
        assertEquals("INTERRUPTED",jobStopWords(obj("""{"state":"INTERRUPTED"}""")))
    }
}

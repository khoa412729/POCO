package com.mobilemcp.pro.service

import org.junit.Assert.*
import org.junit.Test

class SecondaryDisplayTest {
    @Test fun explicitPhysicalModeAndImplicitIsolationRemainDistinct() {
        assertEquals(0,ManagedSecondaryDisplay.requestedDisplay(0,24))
        assertEquals(24,ManagedSecondaryDisplay.requestedDisplay(null,24))
        assertNull(ManagedSecondaryDisplay.requestedDisplay(null,null))
        assertEquals(73,ManagedSecondaryDisplay.requestedDisplay(73,24))
    }
    @Test fun primaryPackageIsNotTheSecondaryActivity() {
        val raw="Display #0 (activities from top to bottom):\n    topResumedActivity=ActivityRecord{abc u0 com.openai.chatgpt/.MainActivity t1}\nDisplay #24 (activities from top to bottom):\n    topResumedActivity=ActivityRecord{xyz u0 com.android.virtualization.terminal/.MainActivity t2}"
        assertEquals("com.openai.chatgpt",ManagedSecondaryDisplay.primaryPackage(raw))
        assertNull(ManagedSecondaryDisplay.primaryPackage(raw.substringAfter("Display #24").let { "Display #24"+it }))
    }
    @Test fun onlyPositiveDisplayReceiptAccepted() {
        assertEquals(24,ManagedSecondaryDisplay.parseId("DISPLAY_ID=24"))
        for (s in listOf("DISPLAY_ID=0","DISPLAY_ID=-1","DISPLAY_ID=24 extra","unrelated 24","DISPLAY_ID=999999999999999"))
            assertNull(ManagedSecondaryDisplay.parseId(s))
    }
    @Test fun anAppInFrontOfTheOwnerIsNamedAsTheReason() {
        ManagedSecondaryDisplay.notInFront("com.example.other","com.example.app")
        ManagedSecondaryDisplay.notInFront(null,"com.example.app")
        val e=assertThrows(Refusal::class.java) { ManagedSecondaryDisplay.notInFront("com.example.app","com.example.app") }
        assertEquals(com.mobilemcp.pro.model.FailureCode.APP_ON_MAIN_SCREEN,e.code)
        assertTrue("com.example.app" in e.message!!)
    }
}

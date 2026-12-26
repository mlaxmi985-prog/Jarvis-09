package com.jarvis.mobile

import com.jarvis.mobile.automation.MacroEngine
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroEngineTest {

    @Test
    fun parsesMultiStepWorkModeMacro() {
        val parsed = MacroEngine.parseVoiceMacro(
            "When I say Work Mode, turn off Wi-Fi, turn on Auto-Attend Calls, and set brightness to max"
        )
        assertNotNull(parsed)
        assertEquals("work mode", parsed!!.triggerPhrase)
        val arr = JSONArray(parsed.actionsJson)
        assertEquals(3, arr.length())
        assertEquals("wifi_panel", arr.getJSONObject(0).getString("type"))
        assertEquals("off", arr.getJSONObject(0).getString("value"))
        assertEquals("auto_attend", arr.getJSONObject(1).getString("type"))
        assertEquals("on", arr.getJSONObject(1).getString("value"))
        assertEquals("brightness", arr.getJSONObject(2).getString("type"))
        assertEquals("100", arr.getJSONObject(2).getString("value"))
    }

    @Test
    fun parsesHinglishMacro() {
        val parsed = MacroEngine.parseVoiceMacro(
            "Jab main bolu Night Mode, flashlight band karo aur Auto-Attend Calls on karo"
        )
        assertNotNull(parsed)
        assertEquals("night mode", parsed!!.triggerPhrase)
        assertTrue(parsed.actionsJson.contains("flashlight"))
    }
}

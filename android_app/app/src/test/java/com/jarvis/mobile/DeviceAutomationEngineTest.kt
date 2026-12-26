package com.jarvis.mobile

import com.jarvis.mobile.automation.DeviceAutomationEngine
import com.jarvis.mobile.automation.ParsedDeviceAction
import com.jarvis.mobile.automation.SystemNavType
import com.jarvis.mobile.automation.VolumeActionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAutomationEngineTest {

    @Test
    fun parsesOpenAppEnglishAndHinglish() {
        val en = DeviceAutomationEngine.parseCommand("Open WhatsApp")
        assertTrue(en is ParsedDeviceAction.OpenApp)
        assertEquals("whatsapp", (en as ParsedDeviceAction.OpenApp).appQuery)

        val hi = DeviceAutomationEngine.parseCommand("YouTube kholo")
        assertTrue(hi is ParsedDeviceAction.OpenApp)
        assertEquals("youtube", (hi as ParsedDeviceAction.OpenApp).appQuery)
    }

    @Test
    fun parsesTorchWithoutSubstringOnBug() {
        val offCmd = DeviceAutomationEngine.parseCommand("turn off phone torch")
        assertTrue(offCmd is ParsedDeviceAction.Flashlight)
        assertFalse((offCmd as ParsedDeviceAction.Flashlight).enable)

        val onCmd = DeviceAutomationEngine.parseCommand("torch on karo")
        assertTrue(onCmd is ParsedDeviceAction.Flashlight)
        assertTrue((onCmd as ParsedDeviceAction.Flashlight).enable)
    }

    @Test
    fun parsesCallVolumeAlarmAndSms() {
        val call = DeviceAutomationEngine.parseCommand("Rahul ko call lagao")
        assertEquals(ParsedDeviceAction.CallTarget("Rahul"), call)

        val vol = DeviceAutomationEngine.parseCommand("volume badhao")
        assertEquals(ParsedDeviceAction.Volume(VolumeActionType.UP), vol)

        val volFull = DeviceAutomationEngine.parseCommand("volume full")
        assertEquals(ParsedDeviceAction.Volume(VolumeActionType.UP), volFull)

        val mute = DeviceAutomationEngine.parseCommand("mute")
        assertEquals(ParsedDeviceAction.Volume(VolumeActionType.MUTE), mute)

        val alarm = DeviceAutomationEngine.parseCommand("shaam saat baje alarm lagao")
        assertTrue(alarm is ParsedDeviceAction.SetAlarm)
        assertEquals(19, (alarm as ParsedDeviceAction.SetAlarm).hour24)
        assertEquals(0, alarm.minute)

        val sms = DeviceAutomationEngine.parseCommand("send sms to +919876543210 saying Main raste me hoon")
        assertEquals(
            ParsedDeviceAction.SendSms("+919876543210", "Main raste me hoon"),
            sms
        )
    }

    @Test
    fun parsesLockSystemNavClickAndTelemetryStatus() {
        assertEquals(ParsedDeviceAction.LockScreen, DeviceAutomationEngine.parseCommand("lock screen"))
        assertEquals(ParsedDeviceAction.SystemNav(SystemNavType.HOME), DeviceAutomationEngine.parseCommand("go home"))
        assertEquals(ParsedDeviceAction.SystemNav(SystemNavType.BACK), DeviceAutomationEngine.parseCommand("back jao"))
        assertEquals(ParsedDeviceAction.SystemNav(SystemNavType.RECENTS), DeviceAutomationEngine.parseCommand("open recents"))
        assertEquals(
            ParsedDeviceAction.SystemNav(SystemNavType.NOTIFICATIONS),
            DeviceAutomationEngine.parseCommand("show notifications")
        )

        assertEquals(ParsedDeviceAction.ClickElement("Send"), DeviceAutomationEngine.parseCommand("click on Send"))
        assertEquals(ParsedDeviceAction.ClickElement("Submit"), DeviceAutomationEngine.parseCommand("Submit par click karo"))

        assertEquals(ParsedDeviceAction.DeviceStatus("battery"), DeviceAutomationEngine.parseCommand("battery status"))
        assertEquals(ParsedDeviceAction.DeviceStatus("ram"), DeviceAutomationEngine.parseCommand("ram kitni hai"))
        assertEquals(ParsedDeviceAction.DeviceStatus("cpu"), DeviceAutomationEngine.parseCommand("cpu status"))

        assertNull(DeviceAutomationEngine.parseCommand("Explain quantum entanglement in Hindi"))
    }
}

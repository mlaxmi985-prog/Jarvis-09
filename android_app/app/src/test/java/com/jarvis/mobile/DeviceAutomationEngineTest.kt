package com.jarvis.mobile

import com.jarvis.mobile.automation.DeviceAutomationEngine
import com.jarvis.mobile.automation.MediaCmd
import com.jarvis.mobile.automation.ParsedDeviceAction
import com.jarvis.mobile.automation.RingerModeType
import com.jarvis.mobile.automation.ScrollDirection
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

    @Test
    fun parsesChainedCommandsAndProtectsPayloads() {
        val chained = DeviceAutomationEngine.parseChainedCommands(
            "Torch band karo aur brightness kam karo, phir YouTube kholo"
        )
        assertEquals(3, chained.size)
        assertEquals(ParsedDeviceAction.Flashlight(false), chained[0])
        assertEquals(ParsedDeviceAction.SetBrightness(22), chained[1])
        assertEquals(ParsedDeviceAction.OpenApp("youtube"), chained[2])

        val protectedSms = DeviceAutomationEngine.parseChainedCommands(
            "send sms to +919876543210 saying Main raste me hoon aur late ho jaunga"
        )
        assertEquals(1, protectedSms.size)
        assertEquals(
            ParsedDeviceAction.SendSms("+919876543210", "Main raste me hoon aur late ho jaunga"),
            protectedSms[0]
        )
    }

    @Test
    fun parsesScrollSwipeScreenshotAndQuickSettings() {
        assertEquals(
            ParsedDeviceAction.ScrollGesture(ScrollDirection.DOWN),
            DeviceAutomationEngine.parseCommand("Niche scroll karo")
        )
        assertEquals(
            ParsedDeviceAction.ScrollGesture(ScrollDirection.UP),
            DeviceAutomationEngine.parseCommand("Upar jao")
        )
        assertEquals(
            ParsedDeviceAction.ScrollGesture(ScrollDirection.NEXT_REEL),
            DeviceAutomationEngine.parseCommand("Next reel")
        )
        assertEquals(
            ParsedDeviceAction.ScrollGesture(ScrollDirection.LEFT),
            DeviceAutomationEngine.parseCommand("Swipe left")
        )
        assertEquals(
            ParsedDeviceAction.ScrollGesture(ScrollDirection.RIGHT),
            DeviceAutomationEngine.parseCommand("Swipe right")
        )
        assertEquals(
            ParsedDeviceAction.ClickElement("Skip ad"),
            DeviceAutomationEngine.parseCommand("Skip ad")
        )
        assertEquals(
            ParsedDeviceAction.TakeScreenshot,
            DeviceAutomationEngine.parseCommand("Screenshot lo")
        )
        assertEquals(
            ParsedDeviceAction.SystemNav(SystemNavType.QUICK_SETTINGS),
            DeviceAutomationEngine.parseCommand("Quick settings kholo")
        )
    }

    @Test
    fun parsesDeepAppsMediaHardwareSpeakerCallsProtocolsAnd3dVideo() {
        assertEquals(
            ParsedDeviceAction.WhatsAppMessage("Rahul", "Main pahunch gaya"),
            DeviceAutomationEngine.parseCommand("WhatsApp par Rahul ko message bhejo Main pahunch gaya")
        )
        assertEquals(
            ParsedDeviceAction.YouTubeSearchPlay("Kesariya song"),
            DeviceAutomationEngine.parseCommand("YouTube par Kesariya song chalao")
        )
        assertEquals(
            ParsedDeviceAction.MediaControl(MediaCmd.NEXT),
            DeviceAutomationEngine.parseCommand("Next song")
        )
        assertEquals(
            ParsedDeviceAction.MediaControl(MediaCmd.PLAY_PAUSE),
            DeviceAutomationEngine.parseCommand("Play karo")
        )
        assertEquals(
            ParsedDeviceAction.NavigatePlace("India Gate"),
            DeviceAutomationEngine.parseCommand("India Gate ka rasta dikhao")
        )
        assertEquals(
            ParsedDeviceAction.OpenCamera(selfie = true),
            DeviceAutomationEngine.parseCommand("Selfie lo")
        )
        assertEquals(
            ParsedDeviceAction.SetBrightness(75),
            DeviceAutomationEngine.parseCommand("Brightness 75% karo")
        )
        assertEquals(
            ParsedDeviceAction.SetVolumePercent(60),
            DeviceAutomationEngine.parseCommand("Volume 60% karo")
        )
        assertEquals(
            ParsedDeviceAction.SetRingerMode(RingerModeType.SILENT),
            DeviceAutomationEngine.parseCommand("Phone silent mode")
        )
        assertEquals(
            ParsedDeviceAction.OpenConnectivityPanel("wifi"),
            DeviceAutomationEngine.parseCommand("Wi-Fi settings kholo")
        )
        assertEquals(
            ParsedDeviceAction.SetTimer(5),
            DeviceAutomationEngine.parseCommand("Timer lagao 5 minute ka")
        )
        assertEquals(
            ParsedDeviceAction.CallTarget("Amit", speakerOn = true),
            DeviceAutomationEngine.parseCommand("Speaker on karke Amit ko call lagao")
        )
        assertEquals(
            ParsedDeviceAction.CallLastMissed,
            DeviceAutomationEngine.parseCommand("Last missed call ko call karo")
        )
        assertEquals(
            ParsedDeviceAction.ProtocolActivate("stealth"),
            DeviceAutomationEngine.parseCommand("stealth")
        )
        assertEquals(
            ParsedDeviceAction.Create3dVideo("Sheru in Space"),
            DeviceAutomationEngine.parseCommand("3D animation video banao Sheru in Space")
        )
        assertEquals(
            ParsedDeviceAction.Create3dVideo("Sheru Space"),
            DeviceAutomationEngine.parseCommand("3D anime video banao Sheru Space")
        )
        assertEquals(
            ParsedDeviceAction.Create3dVideo("Cyber Jungle"),
            DeviceAutomationEngine.parseCommand("3d anime banao Cyber Jungle")
        )
    }
}


package com.jarvis.mobile.stability

data class PowerGuardState(
    val lowPowerMode: Boolean,
    val reasonHi: String
)

/**
 * Smart Battery & Thermal Guard:
 * Automatically switches 60 FPS GLSL Orb shader and studio presets into Low-Power Mode
 * whenever battery < 20% (and not charging) or battery/device thermal temperature >= 42°C.
 */
object ThermalBatteryGuard {

    fun evaluatePowerProfile(
        batteryPct: Int,
        isCharging: Boolean,
        tempCelsius: Double,
        autoGuardEnabled: Boolean = true
    ): PowerGuardState {
        if (!autoGuardEnabled) {
            return PowerGuardState(false, "Full Performance")
        }
        if (tempCelsius >= 42.0) {
            return PowerGuardState(
                lowPowerMode = true,
                reasonHi = "थर्मल गार्ड सक्रिय (${String.format(java.util.Locale.US, "%.1f", tempCelsius)}°C ≥ 42°C) — शेडर लो-पावर मोड में।"
            )
        }
        if (!isCharging && batteryPct in 1..19) {
            return PowerGuardState(
                lowPowerMode = true,
                reasonHi = "बैटरी सेवर गार्ड सक्रिय ($batteryPct% < 20%) — GPU व बैकग्राउंड लोड कम किया गया।"
            )
        }
        return PowerGuardState(false, "Optimal 60 FPS HUD")
    }
}

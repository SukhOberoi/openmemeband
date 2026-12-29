package club.touchtech.openmemeband.features

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class SmartLightsTest {

    @Test
    fun googleHomeLevelsBecomeBandPercentages() {
        // Matter levels run 0–254; the band shows 1–100 %.
        assertEquals(100, SmartLights.percentOf(254))
        assertEquals(50, SmartLights.percentOf(127))
        assertEquals(1, SmartLights.percentOf(1))
        // Zero is "as dim as it goes", never 0 %, which the band would show as a broken bar.
        assertEquals(1, SmartLights.percentOf(0))
    }

    @Test
    fun bandPercentagesBecomeGoogleHomeLevels() {
        assertEquals(254, SmartLights.levelOf(100))
        assertEquals(127, SmartLights.levelOf(50))
        // 1 % is 2.54, which rounds up: never level 0, which some bulbs treat as off.
        assertEquals(3, SmartLights.levelOf(1))
        assertEquals(254, SmartLights.levelOf(150))
    }

    @Test
    fun everyBandStepSurvivesTheRoundTrip() {
        // A step set on the band must come back as the same number once Google Home reports it.
        for (percent in 1..100) assertEquals(percent, SmartLights.percentOf(SmartLights.levelOf(percent)), "at $percent %")
    }
}

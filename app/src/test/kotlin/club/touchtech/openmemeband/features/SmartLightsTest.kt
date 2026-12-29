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
    fun whitesConvertBetweenKelvinAndMireds() {
        // A million over kelvin: 2700 K is 370.4 mireds, 6500 K is 153.8.
        assertEquals(370, SmartLights.miredsOf(2700))
        assertEquals(154, SmartLights.miredsOf(6500))
        assertEquals(6494, SmartLights.kelvinOf(154))
        assertEquals(2000, SmartLights.kelvinOf(500))
        // The band's 100 K steps come back within 30 K, so the label it shows doesn't jump.
        for (k in 2000..6500 step 100) {
            val back = SmartLights.kelvinOf(SmartLights.miredsOf(k))
            kotlin.test.assertTrue(kotlin.math.abs(back - k) <= 30, "$k K came back as $back K")
        }
    }

    @Test
    fun huesConvertBetweenDegreesAndGoogleHomeSteps() {
        // A full turn is 254 steps in Google Home (Matter), 360 degrees on the band.
        assertEquals(0, SmartLights.hueOf(0))
        assertEquals(85, SmartLights.hueOf(120)) // green
        assertEquals(169, SmartLights.hueOf(240)) // blue
        assertEquals(0, SmartLights.hueOf(360))
        assertEquals(120, SmartLights.degreesOf(85))
        // Step 254 is the full turn: red again, never 360.
        assertEquals(0, SmartLights.degreesOf(254))
        // Every degree lands within a step (1.4°) of where it started.
        for (d in 0..359) {
            val back = SmartLights.degreesOf(SmartLights.hueOf(d))
            val diff = minOf((back - d).mod(360), (d - back).mod(360))
            kotlin.test.assertTrue(diff <= 1, "$d° came back as $back°")
        }
    }

    @Test
    fun everyBandStepSurvivesTheRoundTrip() {
        // A step set on the band must come back as the same number once Google Home reports it.
        for (percent in 1..100) assertEquals(percent, SmartLights.percentOf(SmartLights.levelOf(percent)), "at $percent %")
    }
}

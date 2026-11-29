package com.example

import com.example.automation.CaptchaSolverEngine
import com.example.automation.DeviceProfileCatalog
import com.example.automation.NormalizedBox
import com.example.automation.TotpGenerator
import com.example.model.AutomationStep
import com.example.model.Country2Fa
import com.example.model.RunnerTabUiState
import com.example.model.TelegramChannelConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun `totp generates valid 6-digit RFC 6238 code`() {
        val secret = "JBSWY3DPEHPK3PXP"
        assertTrue(TotpGenerator.isValidBase32Secret(secret))
        val code = TotpGenerator.generateTotp(secret, nowMillis = 59_000L)
        assertEquals(6, code.length)
        assertTrue(code.all { it.isDigit() })
        assertEquals("287082", TotpGenerator.generateTotp("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", nowMillis = 59_000L))
    }

    @Test
    fun `all countries generate numeric national numbers`() {
        Country2Fa.entries.forEach { country ->
            val phone = country.generatePhone()
            assertTrue("${country.code} generated invalid phone: $phone", phone.length >= 8 && phone.all { it.isDigit() })
        }
    }

    @Test
    fun `telegram channel normalizes links and app uris`() {
        val normalized = TelegramChannelConfig.normalizeTelegramUrl("@rsmarketin")
        assertEquals("https://t.me/rsmarketin", normalized)
        assertEquals("tg://resolve?domain=rsmarketin", TelegramChannelConfig.buildTelegramAppUri(normalized))
    }

    @Test
    fun `runner tab ui state defaults to 4 isolated idle slots`() {
        val tabs = List(4) { idx -> RunnerTabUiState(tabIndex = idx, title = "Tab ${idx + 1}") }
        assertEquals(4, tabs.size)
        assertFalse(tabs.any { it.isRunning })
        assertEquals(AutomationStep.IDLE, tabs.first().currentStep)
    }

    @Test
    fun `captcha prompt extraction identifies expected labels`() {
        assertEquals("car", CaptchaSolverEngine.extractTargetLabel("Select all images with cars Click verify once there are none left"))
        assertEquals("traffic light", CaptchaSolverEngine.extractTargetLabel("Select all squares with traffic lights"))
        assertEquals("crosswalk", CaptchaSolverEngine.extractTargetLabel("Select all images with crosswalks"))
        assertEquals("bicycle", CaptchaSolverEngine.extractTargetLabel("Select all images with bicycles"))
    }

    @Test
    fun `captcha grid mapping maps normalized bounding boxes and centers accurately`() {
        val cells = CaptchaSolverEngine.computeGridCellsForNormalizedBoxes(
            boxes = listOf(NormalizedBox(0.36f, 0.36f, 0.62f, 0.62f, score = 0.9f)),
            rows = 3,
            cols = 3
        )
        assertEquals(listOf(4), cells)

        val (cx, cy) = CaptchaSolverEngine.computeCellCenterPoint(
            cellIndex = 4,
            gridLeft = 10f,
            gridTop = 100f,
            gridWidth = 300f,
            gridHeight = 300f,
            rows = 3,
            cols = 3
        )
        assertEquals(160f, cx, 0.01f)
        assertEquals(250f, cy, 0.01f)
    }

    @Test
    fun `muse checkpoint step sits between otp fill and waitlist check`() {
        val steps = AutomationStep.entries
        val otpIdx = steps.indexOf(AutomationStep.FILL_MUSE_CODE)
        val cpIdx = steps.indexOf(AutomationStep.MUSE_HUMAN_CHECKPOINT)
        val waitIdx = steps.indexOf(AutomationStep.WAITLIST_CHECK)
        assertTrue(otpIdx >= 0 && cpIdx == otpIdx + 1 && waitIdx == cpIdx + 1)
    }

    @Test
    fun `device catalog assigns disjoint rotating device profiles across all 4 tabs`() {
        for (rot in 0..10) {
            val profilesAtRot = (0..3).map { tab -> DeviceProfileCatalog.profileFor(tab, rot) }
            assertEquals(4, profilesAtRot.map { it.id }.toSet().size)
            assertEquals(4, profilesAtRot.map { it.model }.toSet().size)
        }
        val tab0Pool = (0..5).map { rot -> DeviceProfileCatalog.profileFor(0, rot).id }.toSet()
        val tab1Pool = (0..5).map { rot -> DeviceProfileCatalog.profileFor(1, rot).id }.toSet()
        val tab2Pool = (0..5).map { rot -> DeviceProfileCatalog.profileFor(2, rot).id }.toSet()
        val tab3Pool = (0..5).map { rot -> DeviceProfileCatalog.profileFor(3, rot).id }.toSet()
        assertEquals(6, tab0Pool.size)
        assertEquals(6, tab1Pool.size)
        assertEquals(6, tab2Pool.size)
        assertEquals(6, tab3Pool.size)
        assertTrue((tab0Pool intersect tab1Pool).isEmpty())
        assertTrue((tab2Pool intersect tab3Pool).isEmpty())
        assertNotEquals(DeviceProfileCatalog.profileFor(0, 0).id, DeviceProfileCatalog.profileFor(0, 1).id)
    }

    @Test
    fun `chrome version parsing and stealth ua generation omit webview marker`() {
        val rawWvUa = "Mozilla/5.0 (Linux; Android 15; Pixel 9 Build/AP3A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/134.0.6998.135 Mobile Safari/537.36"
        val (fullVer, majorVer) = DeviceProfileCatalog.parseChromeVersionFromUa(rawWvUa)
        assertEquals("134.0.6998.135", fullVer)
        assertEquals("134", majorVer)

        val profile = DeviceProfileCatalog.profileFor(0, 0)
        val ua = profile.buildUserAgent(fullVer)
        assertFalse(ua.contains("; wv"))
        assertTrue(ua.contains(profile.model))
        assertTrue(ua.contains("Chrome/134.0.6998.135"))

        val stealthJs = profile.buildDocumentStartStealthJs(fullVer, majorVer, sessionSeed = 4242)
        assertTrue(stealthJs.contains(profile.model))
        assertTrue(stealthJs.contains(profile.glRenderer))
        assertTrue(stealthJs.contains("userAgentData"))
    }
}

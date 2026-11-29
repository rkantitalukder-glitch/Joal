package com.example

import com.example.automation.TotpGenerator
import com.example.model.AutomationStep
import com.example.model.Country2Fa
import com.example.model.RunnerTabUiState
import com.example.model.TelegramChannelConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}

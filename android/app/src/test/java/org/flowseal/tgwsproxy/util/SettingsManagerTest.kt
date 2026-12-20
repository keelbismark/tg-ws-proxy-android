package org.flowseal.tgwsproxy.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsManagerTest {

    @Test
    fun decodeCfDomain_decodesCaesarEncodedDomains() {
        assertEquals("pclead.co.uk", SettingsManager.decodeCfDomain("virkgj.com"))
        assertEquals("noskomnadzor.co.uk", SettingsManager.decodeCfDomain("zaewayzmplad.com"))
        assertEquals("custom.example.org", SettingsManager.decodeCfDomain("custom.example.org"))
    }

    @Test
    fun parsePort_validatesBoundaries() {
        assertNull(SettingsManager.parsePort(""))
        assertNull(SettingsManager.parsePort("abc"))
        assertNull(SettingsManager.parsePort("-1"))
        assertNull(SettingsManager.parsePort("0"))
        assertEquals(1, SettingsManager.parsePort("1"))
        assertEquals(1443, SettingsManager.parsePort(" 1443 "))
        assertEquals(65535, SettingsManager.parsePort("65535"))
        assertNull(SettingsManager.parsePort("65536"))
    }

    @Test
    fun isValidDomain_acceptsValidAndRejectsMalformed() {
        assertTrue(SettingsManager.isValidDomain("google.com"))
        assertTrue(SettingsManager.isValidDomain("sub-1.example.co.uk"))
        assertFalse(SettingsManager.isValidDomain(""))
        assertFalse(SettingsManager.isValidDomain("localhost"))
        assertFalse(SettingsManager.isValidDomain("-bad.com"))
        assertFalse(SettingsManager.isValidDomain("bad-.com"))
        assertFalse(SettingsManager.isValidDomain("https://google.com"))
        assertFalse(SettingsManager.isValidDomain("a..b"))
    }

    @Test
    fun isValidSecret_checksPlainPaddedAndFakeTlsFormats() {
        assertTrue(SettingsManager.isValidSecret("0123456789abcdef0123456789abcdef"))
        assertTrue(SettingsManager.isValidSecret("dd0123456789abcdef0123456789abcdef"))
        assertTrue(SettingsManager.isValidSecret(SettingsManager.DEFAULT_SECRET))
        assertTrue(SettingsManager.isValidSecret("ee0123456789abcdef0123456789abcdef"))
        assertFalse(SettingsManager.isValidSecret(""))
        assertFalse(SettingsManager.isValidSecret("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"))
        assertFalse(SettingsManager.isValidSecret("ee0123456789abcdef0123456789abcde"))
        assertFalse(SettingsManager.isValidSecret("dd0123456789abcdef0123456789abcdef00"))
    }

    @Test
    fun buildTelegramProxyUri_formatsLocalLink() {
        val uri = SettingsManager.buildTelegramProxyUri(1443, "eeabcd")
        assertEquals("tg://proxy?server=127.0.0.1&port=1443&secret=eeabcd", uri)
        val fallbackPort = SettingsManager.buildTelegramProxyUri(0, "  eeabcd  ", "")
        assertEquals("tg://proxy?server=127.0.0.1&port=1443&secret=eeabcd", fallbackPort)
    }
}

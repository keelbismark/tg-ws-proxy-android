package org.flowseal.tgwsproxy.util

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LogFormatterTest {

    @Before
    fun setUp() {
        LogFormatter.reset()
    }

    @Test
    fun format_filtersNoiseAndEmptyLines() {
        assertNull(LogFormatter.format(""))
        assertNull(LogFormatter.format("   "))
        assertNull(LogFormatter.format("[Stats] Active: 2 | Total: 5"))
        assertNull(LogFormatter.format("======"))
        assertNull(LogFormatter.format("2026/12/20 15:00:00 [Proxy] Telegram link: tg://proxy?..."))
    }

    @Test
    fun format_translatesSecurityAndFailoverEvents() {
        val caLine = LogFormatter.format("2026/12/20 15:00:00 [Proxy] Loaded 142 system CA certificates")
        assertNotNull(caLine)
        assertTrue(caLine!!.contains("142"))

        val replayLine = LogFormatter.format("2026/12/20 15:00:01 [Proxy] Fake TLS replay detected -> redirecting")
        assertNotNull(replayLine)
        assertTrue(replayLine!!.contains("Повтор Fake TLS"))

        val failoverLine = LogFormatter.format("2026/12/20 15:00:02 [Proxy] Failover DC2: kws2.a.co.uk -> kws2.b.co.uk")
        assertNotNull(failoverLine)
        assertTrue(failoverLine!!.contains("Переключение шлюза"))
        assertTrue(failoverLine.contains("DC2"))
    }

    @Test
    fun format_deduplicatesStartupWithinWindow() {
        val first = LogFormatter.format("[Proxy] Ready on 127.0.0.1:1443 (Fake TLS: true, SNI: google.com)")
        val second = LogFormatter.format("[Proxy] Ready on 127.0.0.1:1443 (Fake TLS: true, SNI: google.com)")
        assertNotNull(first)
        assertNull(second)
        LogFormatter.reset()
        assertNotNull(LogFormatter.format("[Proxy] Ready on 127.0.0.1:1443 (Fake TLS: true, SNI: google.com)"))
    }
}

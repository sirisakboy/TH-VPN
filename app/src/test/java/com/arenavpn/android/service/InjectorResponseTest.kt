package com.arenavpn.android.service

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.PushbackInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class InjectorResponseTest {
    private fun input(text: String) = PushbackInputStream(ByteArrayInputStream(text.toByteArray()), 5)
    @Test fun directBannerIsPreservedExactly() {
        val stream = input("SSH-2.0-Test\r\n")
        InjectorResponse.read(stream)
        assertEquals("SSH-2.0-Test\r\n", stream.readBytes().toString(Charsets.UTF_8))
    }
    @Test fun httpUpgradeLeavesBannerIntact() {
        val stream = input("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n\r\nSSH-2.0-Test\r\n")
        InjectorResponse.read(stream)
        assertEquals("SSH-2.0-Test\r\n", stream.readBytes().toString(Charsets.UTF_8))
    }
    @Test fun connectSuccessLeavesBannerIntact() {
        val stream = input("HTTP/1.1 200 Connection established\r\n\r\nSSH-2.0-Test\r\n")
        InjectorResponse.read(stream)
        assertEquals("SSH-2.0-Test\r\n", stream.readBytes().toString(Charsets.UTF_8))
    }
    @Test(expected = IOException::class) fun rejectsForbidden() {
        InjectorResponse.read(input("HTTP/1.1 403 Forbidden\r\n\r\n"))
    }
    @Test(expected = IOException::class) fun rejectsTruncatedHeader() {
        InjectorResponse.read(input("HTTP/1.1 200 OK\r\n"))
    }
    @Test(expected = IOException::class) fun rejectsUnboundedHeader() {
        InjectorResponse.read(input("HTTP/1.1 200 OK\r\nX: " + "a".repeat(17_000)))
    }
}

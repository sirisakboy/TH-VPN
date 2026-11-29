package com.arenavpn.android.service

import java.io.IOException
import java.io.PushbackInputStream

/** Reads only the proxy header; never consumes the following SSH identification. */
object InjectorResponse {
    fun read(input: PushbackInputStream, log: (String) -> Unit = {}) {
        val prefix = ByteArray(5)
        for (i in prefix.indices) {
            val value = input.read()
            if (value < 0) throw IOException("EOF before injector response")
            prefix[i] = value.toByte()
        }
        if (String(prefix, Charsets.US_ASCII).startsWith("SSH-")) {
            input.unread(prefix)
            return
        }
        if (String(prefix, Charsets.US_ASCII) != "HTTP/") throw IOException("Invalid injector response")
        val header = StringBuilder("HTTP/")
        while (header.length < 16_384) {
            val value = input.read()
            if (value < 0) throw IOException("EOF before injector HTTP header completed")
            header.append(value.toChar())
            if (header.endsWith("\r\n\r\n")) {
                val status = header.lineSequence().first()
                val code = status.split(' ').getOrNull(1)?.toIntOrNull()
                if (code != 101 && code != 200) throw IOException("Injector rejected: $status")
                log("Payload response: $status")
                return
            }
        }
        throw IOException("Injector HTTP header too large")
    }
}

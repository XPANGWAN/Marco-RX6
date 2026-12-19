package com.marcorx6.library.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ConsoleFtpConfigTest {
    @Test
    fun acceptsTypicalConsoleFtpConfiguration() {
        val config = ConsoleFtpConfig(host = "192.168.1.20")
        config.validate()
        assertEquals(2121, config.port)
        assertEquals("anonymous", config.username)
    }

    @Test
    fun rejectsInvalidPortsAndTimeouts() {
        assertThrows(IllegalArgumentException::class.java) {
            ConsoleFtpConfig(host = "192.168.1.20", port = 0).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConsoleFtpConfig(host = "192.168.1.20", timeoutMillis = 500).validate()
        }
    }

    @Test
    fun rejectsControlCharactersInHostAndCredentials() {
        assertThrows(IllegalArgumentException::class.java) {
            ConsoleFtpConfig(host = "192.168.1.20\r\nQUIT").validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConsoleFtpConfig(host = "192.168.1.20", username = "user\r\nNOOP").validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConsoleFtpConfig(host = "192.168.1.20", password = "pass\nQUIT").validate()
        }
    }
}

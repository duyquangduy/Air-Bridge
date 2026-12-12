package com.wifitransfer.app

import com.wifitransfer.app.data.settings.SettingsValidator
import com.wifitransfer.app.data.storage.FileStorageRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsValidationTest {

    @Test
    fun deviceName_rejectsBlankControlCharsAndTooLong() {
        assertTrue(SettingsValidator.validateDeviceName("   ").isFailure)
        assertTrue(SettingsValidator.validateDeviceName("Galaxy\nS20").isFailure)
        assertTrue(SettingsValidator.validateDeviceName("a".repeat(41)).isFailure)
    }

    @Test
    fun deviceName_trimsAndAcceptsUnicode() {
        val result = SettingsValidator.validateDeviceName("  Galaxy A57 Của Quang  ")
        assertTrue(result.isSuccess)
        assertEquals("Galaxy A57 Của Quang", result.getOrThrow())
    }

    @Test
    fun execUrl_acceptsValidAppsScriptExecEndpoint() {
        val url = "https://script.google.com/macros/s/AKfycbx12345/exec"
        val result = SettingsValidator.validateExecUrl(url)
        assertTrue(result.isSuccess)
        assertEquals(url, result.getOrThrow())
    }

    @Test
    fun execUrl_rejectsHttpDevCredentialsAndTokens() {
        assertTrue(SettingsValidator.validateExecUrl("http://script.google.com/macros/s/abc/exec").isFailure)
        assertTrue(SettingsValidator.validateExecUrl("https://script.google.com/macros/s/abc/dev").isFailure)
        assertTrue(SettingsValidator.validateExecUrl("https://user:pass@script.google.com/macros/s/abc/exec").isFailure)
        assertTrue(SettingsValidator.validateExecUrl("https://evil.example.com/macros/s/abc/exec").isFailure)
        assertTrue(SettingsValidator.validateExecUrl("https://script.google.com/macros/s/abc/exec?token=secret").isFailure)
        assertTrue(SettingsValidator.validateExecUrl("https://script.google.com/macros/s/abc/exec?pin=123456").isFailure)
    }

    @Test
    fun resolveUniqueName_preservesExtensionAndIncrements() {
        val existing = setOf("photo.jpg", "photo (1).jpg")
        val next = FileStorageRepository.resolveUniqueName("photo.jpg") { it in existing }
        assertEquals("photo (2).jpg", next)

        val noExtExisting = setOf("README")
        val nextNoExt = FileStorageRepository.resolveUniqueName("README") { it in noExtExisting }
        assertEquals("README (1)", nextNoExt)
    }
}

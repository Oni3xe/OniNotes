package com.oni3xe.cybrnotes

import com.oni3xe.chromekit.theme.LAUNCHER_CERT_SHA256
import com.oni3xe.chromekit.theme.LAUNCHER_DEBUG_CERT_SHA256
import com.oni3xe.chromekit.theme.LauncherThemeContract
import com.oni3xe.chromekit.theme.LauncherTrust
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherSyncTest {
    @Test
    fun releaseDoesNotFollowADebugLauncher() {
        assertEquals(setOf(LAUNCHER_CERT_SHA256), LauncherTrust.acceptedPins(LAUNCHER_CERT_SHA256, allowDebug = false))
        val debugCert = hexBytes(LAUNCHER_DEBUG_CERT_SHA256)
        assertFalse(
            LauncherTrust.isTrusted(
                LauncherThemeContract.LAUNCHER_PACKAGE,
                listOf(debugCert),
                allowDebug = false,
            ),
        )
        assertTrue(
            LauncherTrust.isTrusted(
                LauncherThemeContract.LAUNCHER_PACKAGE,
                listOf(debugCert),
                allowDebug = true,
            ),
        )
    }

    /** The launcher has its own release key now: release trusts that pinned cert and never the box debug key. */
    @Test
    fun releaseTrustsOnlyThePinnedLauncherCert() {
        assertFalse(BuildConfig.TRUST_BOX_SIGNED_LAUNCHER)
        assertEquals("bc51dd8ea779083cd3daff1d0d37fecbeb469c31b04167f982e86e591f96c2fc", LAUNCHER_CERT_SHA256)
        assertEquals(BuildConfig.DEBUG, BuildConfig.DEBUG || BuildConfig.TRUST_BOX_SIGNED_LAUNCHER)
        assertTrue(
            LauncherTrust.isTrusted(
                LauncherThemeContract.LAUNCHER_PACKAGE,
                listOf(hexBytes(LAUNCHER_CERT_SHA256)),
                allowDebug = false,
            ),
        )
    }

    private fun hexBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

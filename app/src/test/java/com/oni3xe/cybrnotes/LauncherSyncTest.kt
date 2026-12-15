package com.oni3xe.cybrnotes

import com.oni3xe.chromekit.theme.LAUNCHER_CERT_SHA256
import com.oni3xe.chromekit.theme.LAUNCHER_DEBUG_CERT_SHA256
import com.oni3xe.chromekit.theme.LauncherThemeContract
import com.oni3xe.chromekit.theme.LauncherTrust
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherSyncTest {
    @Test
    fun releaseDoesNotFollowADebugLauncher() {
        assertTrue(LauncherTrust.acceptedPins(LAUNCHER_CERT_SHA256, allowDebug = false).isEmpty())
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

    /** Release builds are debug-key signed like the launcher, so the box-signed launcher must be trusted in them too. */
    @Test
    fun boxSignedLauncherIsTrustedInEveryBuild() {
        assertTrue(BuildConfig.TRUST_BOX_SIGNED_LAUNCHER)
        val allow = BuildConfig.DEBUG || BuildConfig.TRUST_BOX_SIGNED_LAUNCHER
        assertTrue(
            LauncherTrust.isTrusted(
                LauncherThemeContract.LAUNCHER_PACKAGE,
                listOf(hexBytes(LAUNCHER_DEBUG_CERT_SHA256)),
                allowDebug = allow,
            ),
        )
    }

    private fun hexBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

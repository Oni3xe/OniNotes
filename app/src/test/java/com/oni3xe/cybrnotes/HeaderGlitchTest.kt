package com.oni3xe.cybrnotes

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.performClick
import com.oni3xe.chromekit.HudButton
import com.oni3xe.chromekit.HudGlitch
import com.oni3xe.chromekit.LocalHudGlitch
import com.oni3xe.chromekit.LocalReduceMotion
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.cybrnotes.ui.GlitchHeader
import com.oni3xe.cybrnotes.ui.ProvideHudGlitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** ChromeKit 1.2 header: the app-name tap and kit buttons pulse the glitch; reduced motion has none. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HeaderGlitchTest {
    private val rule = createAndroidComposeRule<ComponentActivity>()

    /** Registers the host activity with Robolectric, so no test manifest is merged into the app. */
    @get:Rule val rules: TestRule = RuleChain.outerRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val app = RuntimeEnvironment.getApplication()
                val host = ComponentName(app, ComponentActivity::class.java)
                val pm = shadowOf(app.packageManager)
                pm.addActivityIfNotPresent(host)
                pm.addIntentFilterForActivity(
                    host,
                    IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
                )
                base.evaluate()
            }
        }
    }.around(rule)

    @Test fun titleTapAndKitButtonPulseTheHeaderGlitch() {
        val glitch = HudGlitch()
        var back = 0
        rule.setContent {
            CybrTheme {
                CompositionLocalProvider(LocalHudGlitch provides glitch) {
                    GlitchHeader("// TEST") { HudButton("Back") { back++ } }
                }
            }
        }
        rule.onNodeWithText("// TEST").performClick()
        rule.runOnIdle { assertEquals(1, glitch.pulses) }
        rule.onNodeWithText("BACK", substring = true, ignoreCase = true).performClick()
        rule.runOnIdle {
            assertEquals(2, glitch.pulses)
            assertEquals(1, back)
        }
    }

    @Test fun rowsAndScrimsDoNotPulse() {
        val glitch = HudGlitch()
        var taps = 0
        rule.setContent {
            CybrTheme {
                CompositionLocalProvider(LocalHudGlitch provides glitch) {
                    Column {
                        GlitchHeader("// TEST")
                        Text("ROW", Modifier.testTag("row").hudPress(rememberHudPress()) { taps++ })
                    }
                }
            }
        }
        rule.onNodeWithTag("row").performClick()
        rule.runOnIdle {
            assertEquals(1, taps)
            assertEquals(0, glitch.pulses)
        }
    }

    @Test fun windowProvidesOneGlitch() {
        var seen: HudGlitch? = null
        rule.setContent {
            CybrTheme { ProvideHudGlitch { seen = LocalHudGlitch.current } }
        }
        rule.runOnIdle { assertNotNull(seen) }
    }

    @Test fun reducedMotionKeepsOnlyTheScanlines() {
        var seen: HudGlitch? = HudGlitch()
        rule.setContent {
            CybrTheme {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ProvideHudGlitch { seen = LocalHudGlitch.current }
                    GlitchHeader("// TEST")
                }
            }
        }
        rule.runOnIdle { assertNull(seen) }
    }
}

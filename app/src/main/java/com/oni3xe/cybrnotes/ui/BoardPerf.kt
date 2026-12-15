package com.oni3xe.cybrnotes.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

/**
 * Board performance counters for the JVM benchmark (BoardPerfTest). Off in the app: when
 * [enabled] is false nothing is counted and no extra modifier is added.
 */
internal object BoardPerf {
    @JvmField var enabled = false
    @JvmField var cardCompositions = 0
    @JvmField var bodyCompositions = 0
    @JvmField var cardMeasures = 0

    fun reset() {
        cardCompositions = 0
        bodyCompositions = 0
        cardMeasures = 0
    }

    // Not skippable: counts every recomposition of the caller.
    @Composable
    @NonRestartableComposable
    @NonSkippableComposable
    fun CountCard() {
        if (enabled) SideEffect { cardCompositions++ }
    }

    @Composable
    @NonRestartableComposable
    @NonSkippableComposable
    fun CountBody() {
        if (enabled) SideEffect { bodyCompositions++ }
    }

}

/** Counts measure passes of the card it is on (only while [BoardPerf.enabled]). */
internal fun Modifier.boardPerfMeasured(): Modifier = if (!BoardPerf.enabled) this else layout { m, c ->
    BoardPerf.cardMeasures++
    val p = m.measure(c)
    layout(p.width, p.height) { p.place(0, 0) }
}

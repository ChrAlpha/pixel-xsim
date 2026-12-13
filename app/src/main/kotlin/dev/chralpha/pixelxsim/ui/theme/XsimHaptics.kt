package dev.chralpha.pixelxsim.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/** Semantic haptics; the platform honours the user's touch-feedback setting. */
@Stable
class XsimHaptics(
    private val feedback: HapticFeedback,
) {
    fun toggle(on: Boolean) =
        feedback.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

    fun confirm() = feedback.performHapticFeedback(HapticFeedbackType.Confirm)

    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)

    fun tick() = feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)

    fun press() = feedback.performHapticFeedback(HapticFeedbackType.ContextClick)
}

@Composable
fun rememberHaptics(): XsimHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { XsimHaptics(feedback) }
}

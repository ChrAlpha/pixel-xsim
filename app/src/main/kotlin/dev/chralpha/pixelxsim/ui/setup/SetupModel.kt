package dev.chralpha.pixelxsim.ui.setup

import dev.chralpha.pixelxsim.ui.AppUiState

/** The activation steps, in order. */
internal enum class SetupStep { PERMISSIONS, WIRELESS_DEBUGGING, PAIR, START }

internal enum class StepMark { DONE, CURRENT, UPCOMING }

/**
 * The mark of every step. A step is done only when the app can tell: permissions are granted, or Wireless
 * debugging is on because its connection service was found. Pairing leaves nothing the app can read and a started
 * daemon ends this screen, so those two never show as done. The first step that is not done is the current one.
 */
internal fun stepMarks(state: AppUiState): Map<SetupStep, StepMark> {
    val done =
        mapOf(
            SetupStep.PERMISSIONS to state.allPermissionsGranted,
            SetupStep.WIRELESS_DEBUGGING to (state.endpoint != null),
        )
    val current = SetupStep.entries.first { done[it] != true }
    return SetupStep.entries.associateWith { step ->
        when {
            done[step] == true -> StepMark.DONE
            step == current -> StepMark.CURRENT
            else -> StepMark.UPCOMING
        }
    }
}

package com.lamha.app.util

import android.view.HapticFeedbackConstants
import android.view.View

object Haptics {
    fun tap(view: View) {
        view.performHapticFeedback(
            HapticFeedbackConstants.CONTEXT_CLICK,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }
}

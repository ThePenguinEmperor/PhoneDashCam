package com.penguin.dashcam.ui

import android.view.View
import com.penguin.dashcam.RecorderService

/** One tab of the app. */
interface Screen {
    val view: View

    /** Called when the tab is on screen and the service is ready. */
    fun show(service: RecorderService)

    /** Called when the tab leaves the screen or the app goes to the background. */
    fun hide()
}

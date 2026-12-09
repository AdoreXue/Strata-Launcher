package io.github.adorexue.strata.launcher.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.SurfaceView
import android.view.WindowManager

/**
 * Owns the overlay window: one [SurfaceView] attached through WindowManager with
 * TYPE_APPLICATION_OVERLAY.
 *
 * No orientation is forced on the LayoutParams, so the overlay follows whatever orientation the
 * game holds; the SurfaceView simply fills the current window bounds.
 */
class OverlayWindowHost(context: Context) {

    private val appContext: Context = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val surfaceView = SurfaceView(appContext)

    private var renderer: OverlaySurfaceRenderer? = null
    private var attached: Boolean = false

    fun show() {
        if (attached) return

        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        val surfaceRenderer = OverlaySurfaceRenderer(surfaceView)
        val added = runCatching { windowManager.addView(surfaceView, layoutParams) }.isSuccess
        if (!added) {
            surfaceRenderer.stop()
            return
        }
        attached = true
        renderer = surfaceRenderer
        surfaceRenderer.start()
    }

    fun hide() {
        renderer?.stop()
        renderer = null
        if (attached) {
            runCatching { windowManager.removeView(surfaceView) }
            attached = false
        }
    }
}

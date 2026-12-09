package io.github.adorexue.strata.launcher.overlay

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView

/**
 * Draws a placeholder frame into the overlay SurfaceView on a dedicated thread.
 *
 * Deliberately low frequency: a frame is only produced when the Surface is created or resized.
 * The real game Surface belongs to the Strata runtime; this renderer exists so the overlay window
 * can be validated before the ABI handoff lands.
 *
 * TODO(strata): replace the placeholder drawing with the Surface handed to the Strata runtime.
 */
class OverlaySurfaceRenderer(private val surfaceView: SurfaceView) : SurfaceHolder.Callback {

    private val backgroundPaint = Paint().apply { color = Color.argb(180, 12, 14, 18) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(200, 120, 180, 255)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 36f
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    fun start() {
        surfaceView.holder.addCallback(this)
    }

    fun stop() {
        surfaceView.holder.removeCallback(this)
        quitWorker()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val worker = HandlerThread("strata-overlay-surface")
        worker.start()
        thread = worker
        val workerHandler = Handler(worker.looper)
        handler = workerHandler
        workerHandler.post { drawFrame(holder) }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        handler?.post { drawFrame(holder) }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        quitWorker()
    }

    private fun quitWorker() {
        handler = null
        thread?.quitSafely()
        thread = null
    }

    private fun drawFrame(holder: SurfaceHolder) {
        val canvas: Canvas = holder.lockCanvas() ?: return
        try {
            val width = canvas.width.toFloat()
            val height = canvas.height.toFloat()
            canvas.drawRect(0f, 0f, width, height, backgroundPaint)
            canvas.drawRect(8f, 8f, width - 8f, height - 8f, borderPaint)
            canvas.drawText(PLACEHOLDER_TEXT, 32f, height / 2f, textPaint)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    private companion object {
        const val PLACEHOLDER_TEXT = "Strata overlay surface"
    }
}

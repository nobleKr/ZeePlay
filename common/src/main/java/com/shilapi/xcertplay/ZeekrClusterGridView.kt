/*
 * ZeePlay — Zeekr cluster calibration grid. GPLv3 (see LICENSE).
 *
 * Drawn over the cluster stream in panel pixels, to see on a photo of the cluster which part of the
 * cluster display the car shows in each of its layouts: a 100 px grid with x/y labels, the stock side and
 * centre ("navi theme") map windows, and the stock car positions of both.
 */
package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.shilapi.xcertplay.hud.zeekr.ZeekrClusterPreset

internal class ZeekrClusterGridView(context: Context, private val preset: ZeekrClusterPreset?) : View(context) {
    private val thin = Paint().apply { color = Color.argb(160, 255, 255, 255); strokeWidth = 1f }
    private val thick = Paint().apply { color = Color.YELLOW; strokeWidth = 3f }
    private val side = Paint().apply { color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 4f }
    private val centre = Paint().apply { color = Color.CYAN; style = Paint.Style.STROKE; strokeWidth = 4f }
    private val text = Paint().apply { color = Color.WHITE; textSize = 22f; isAntiAlias = true }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.argb(110, 0, 0, 0))
        val w = width.toFloat()
        val h = height.toFloat()
        val sx = w / (preset?.panelWidth ?: width)
        val sy = h / (preset?.panelHeight ?: height)
        var x = 0
        while (x <= (preset?.panelWidth ?: width)) {
            val p = if (x % 500 == 0) thick else thin
            canvas.drawLine(x * sx, 0f, x * sx, h, p)
            if (x % 100 == 0) {
                canvas.drawText("$x", x * sx + 3, 24f, text)
                canvas.drawText("$x", x * sx + 3, h / 2 + 10, text)
                canvas.drawText("$x", x * sx + 3, h - 6, text)
            }
            x += 50
        }
        var y = 0
        while (y <= (preset?.panelHeight ?: height)) {
            canvas.drawLine(0f, y * sy, w, y * sy, if (y % 500 == 0) thick else thin)
            if (y % 100 == 0) for (lx in 0..((preset?.panelWidth ?: width) / 400)) {
                canvas.drawText("y$y", (lx * 400 + 40) * sx, y * sy - 4, text)
            }
            y += 50
        }
        val p = preset ?: return
        canvas.drawRect(p.windowLeft * sx, p.windowTop * sy, p.windowRight * sx, p.windowBottom * sy, side)
        mark(canvas, (p.arrowXFraction * p.panelWidth).toFloat() * sx, (p.arrowYFraction * p.panelHeight).toFloat() * sy, side)
        p.centerWindow?.let { c ->
            canvas.drawRect(c[0] * sx, c[1] * sy + 2, c[2] * sx, c[3] * sy - 2, centre)
            mark(canvas, (p.centerArrowXFraction * p.panelWidth).toFloat() * sx,
                (p.centerArrowYFraction * p.panelHeight).toFloat() * sy, centre)
        }
    }

    private fun mark(canvas: Canvas, x: Float, y: Float, paint: Paint) {
        canvas.drawCircle(x, y, 18f, paint)
        canvas.drawLine(x - 30, y, x + 30, y, paint)
        canvas.drawLine(x, y - 30, x, y + 30, paint)
    }
}

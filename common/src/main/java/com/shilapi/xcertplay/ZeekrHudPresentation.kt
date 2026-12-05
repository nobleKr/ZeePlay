/*
 * DiPlay — Zeekr adaptation. GPLv3 (see LICENSE).
 *
 * Minimal Presentation that shows a CarPlay HUD video stream on the Zeekr
 * windshield HUD display. It owns a SurfaceView and hands its Surface to the
 * caller (which registers it with the media sink for the HUD screen stream).
 * Unlike ClusterMapPresentation this carries no BYD/DiLink layout logic — the
 * HUD panel renders the stream 1:1. The rest of the panel stays black, which the
 * projector does not light up; ZeePlay draws nothing of its own on the HUD.
 * A black cover over the stream hides it while nothing is to be shown (no route), and briefly after the
 * content changes so the last frame of the other stream is not seen in the new window.
 * In a stock window the stream's edges fade to black over about the width the stock masks fade over
 * (12–25 px on the 753 px stock band), drawn here, so the window looks like the stock one.
 */
package com.shilapi.xcertplay

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import com.shilapi.xcertplay.hud.zeekr.ZeekrHudPreset

internal class ZeekrHudPresentation(
    context: Context,
    display: Display,
    private val onSurface: (Surface?) -> Unit,
) : Presentation(context, display) {
    /**
     * Where the CarPlay stream sits on the HUD panel. With [window] (a stock preset window, in the preset's
     * own [windowSpaceWidth] x [windowSpaceHeight] pixels) the stream fills that window, keeping its aspect
     * and centred; otherwise it is placed by the manual size and centre percentages.
     */
    data class Layout(
        val streamWidth: Int,
        val streamHeight: Int,
        val sizePercent: Int,
        val xPercent: Int,
        val yPercent: Int,
        val window: ZeekrHudPreset.Rect? = null,
        val windowSpaceWidth: Int = 0,
        val windowSpaceHeight: Int = 0,
    )

    private var root: FrameLayout? = null
    private var view: SurfaceView? = null
    private var cover: android.view.View? = null
    private val edges = ArrayList<android.view.View>(4)
    private var covered = true
    private val uncover = Runnable { cover?.visibility = android.view.View.GONE }

    /** Main thread. Hide the stream (black, unlit on the glass) or show it after a short settle. */
    fun setCovered(on: Boolean) {
        covered = on
        val c = cover ?: return
        c.removeCallbacks(uncover)
        c.visibility = android.view.View.VISIBLE
        if (!on) c.postDelayed(uncover, UNCOVER_DELAY_MS)
    }
    private var layout: Layout? = null
    private var placed: IntArray? = null

    /** Main thread. Re-places the stream; a no-op when nothing changed. */
    fun applyLayout(next: Layout) {
        layout = next
        place()
    }

    private fun place() {
        val frame = root ?: return
        val surface = view ?: return
        val l = layout ?: return
        val pw = frame.width
        val ph = frame.height
        if (pw <= 0 || ph <= 0 || l.streamWidth <= 0 || l.streamHeight <= 0) return
        val next = l.window?.takeIf { l.windowSpaceWidth > 0 && l.windowSpaceHeight > 0 }?.let { stock ->
            val r = stock.scaled(l.windowSpaceWidth, l.windowSpaceHeight, pw, ph)
            val scale = minOf(r.width.toFloat() / l.streamWidth, r.height.toFloat() / l.streamHeight)
            val w = (l.streamWidth * scale).toInt().coerceAtLeast(1)
            val h = (l.streamHeight * scale).toInt().coerceAtLeast(1)
            intArrayOf(r.left + (r.width - w) / 2, r.top + (r.height - h) / 2, w, h)
        } ?: run {
            val fit = minOf(pw.toFloat() / l.streamWidth, ph.toFloat() / l.streamHeight)
            val scale = fit * l.sizePercent.coerceIn(5, 300) / 100f
            val w = (l.streamWidth * scale).toInt().coerceAtLeast(1)
            val h = (l.streamHeight * scale).toInt().coerceAtLeast(1)
            intArrayOf((pw * l.xPercent.coerceIn(0, 100) / 100f - w / 2f).toInt(),
                (ph * l.yPercent.coerceIn(0, 100) / 100f - h / 2f).toInt(), w, h)
        }
        if (placed?.contentEquals(next) == true) return
        placed = next
        placeEdges(if (l.window != null) next else null, pw)
        // A new window means the other stream: keep the old frame out of sight until the new one arrives.
        if (!covered) setCovered(false)
        surface.layoutParams = FrameLayout.LayoutParams(next[2], next[3]).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = next[0]
            topMargin = next[1]
        }
        Log.i(TAG, "HUD layout ${next[2]}x${next[3]} at ${next[0]},${next[1]} on ${pw}x$ph " +
            "(stream ${l.streamWidth}x${l.streamHeight}${if (l.window != null) " stock window" else " size=${l.sizePercent}%"})")
    }

    /** Fade the stream's four edges to black inside [rect] (left, top, w, h); hidden without a rect. */
    private fun placeEdges(rect: IntArray?, panelWidth: Int) {
        if (edges.isEmpty()) return
        if (rect == null) { edges.forEach { it.visibility = android.view.View.GONE }; return }
        val fade = (panelWidth * EDGE_FADE_FRACTION).toInt().coerceIn(2, minOf(rect[2], rect[3]) / 4)
        val (x, y, w, h) = rect.toList()
        val boxes = listOf(
            intArrayOf(x, y, fade, h), intArrayOf(x + w - fade, y, fade, h),
            intArrayOf(x, y, w, fade), intArrayOf(x, y + h - fade, w, fade))
        edges.forEachIndexed { i, v ->
            val b = boxes[i]
            v.layoutParams = FrameLayout.LayoutParams(b[2], b[3]).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = b[0]
                topMargin = b[1]
            }
            v.visibility = android.view.View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val surfaceView = SurfaceView(context)
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                Log.i(TAG, "HUD surface created")
                onSurface(holder.surface)
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                Log.i(TAG, "HUD surface ${width}x$height")
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                Log.i(TAG, "HUD surface destroyed")
                onSurface(null)
            }
        })
        val frame = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        frame.addView(surfaceView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Edge fades (left, right, top, bottom), black at the border to clear inwards.
        val orientations = listOf(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT,
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP)
        for (o in orientations) {
            val v = android.view.View(context).apply {
                background = android.graphics.drawable.GradientDrawable(o, intArrayOf(Color.BLACK, Color.TRANSPARENT))
                visibility = android.view.View.GONE
            }
            frame.addView(v, FrameLayout.LayoutParams(1, 1))
            edges += v
        }
        // Views drawn after the SurfaceView cover its hole in the window.
        val blank = android.view.View(context).apply {
            setBackgroundColor(Color.BLACK)
            visibility = if (covered) android.view.View.VISIBLE else android.view.View.GONE
        }
        frame.addView(blank, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        cover = blank
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        root = frame
        view = surfaceView
        setContentView(frame)
        window?.decorView?.setBackgroundColor(Color.BLACK)
    }

    companion object {
        const val TAG = "Zeekr-HUD"
        private const val UNCOVER_DELAY_MS = 400L
        /** Edge fade width as a share of the HUD panel width: 16 px on the 1024 px panel. */
        private const val EDGE_FADE_FRACTION = 16f / 1024f
    }
}

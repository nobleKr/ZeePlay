/*
 * DiPlay — Zeekr adaptation. GPLv3 (see LICENSE).
 *
 * Host-side orchestrator for the Zeekr windshield HUD, mirroring the engine's
 * ZeekrHudBridge: shows the CarPlay HUD card/map stream on the HUD display,
 * keeps CarPlayNavigationState in step with the phone's guidance (opening the
 * wanted screen while the phone is actively guiding), and drives the AR-HUD
 * route feed over fdbus. It owns its own pump, so the host only needs start()
 * when a session's sink is ready and stop() when it ends.
 */
package com.shilapi.xcertplay

import android.app.Activity
import android.util.Log
import android.view.Surface
import com.shilapi.xcertplay.airplay.AirPlayInfoPlist
import com.shilapi.xcertplay.airplay.CarPlayNavigationState
import com.shilapi.xcertplay.airplay.HudScreen
import com.shilapi.xcertplay.hud.zeekr.ZeekrDisplayRouter
import com.shilapi.xcertplay.hud.zeekr.arhud.ZeekrArHudOutput
import com.shilapi.xcertplay.hud.zeekr.arhud.ZeekrArHudRoute
import com.shilapi.xcertplay.media.AndroidMediaSink
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class ZeekrHudHost(private val activity: Activity, private val sink: AndroidMediaSink) {
    private val arHud = ZeekrArHudOutput { tag, msg -> Log.i(TAG, "$tag: $msg") }
    private var presentation: ZeekrHudPresentation? = null
    @Volatile private var surface: Surface? = null
    private var ticker: ScheduledExecutorService? = null

    /** Show the HUD presentation and start the pump; no-op without a HUD display. */
    fun start() {
        val display = ZeekrDisplayRouter.hudDisplay(activity) ?: run {
            Log.i(TAG, "no HUD display; HUD host idle")
            return
        }
        activity.runOnUiThread {
            if (presentation == null) {
                val p = ZeekrHudPresentation(activity, display) { s -> activity.runOnUiThread { onSurface(s) } }
                p.setOnDismissListener { if (presentation === p) { presentation = null; onSurface(null) } }
                runCatching { p.show(); presentation = p; lastLayout = null }
                    .onFailure { Log.w(TAG, "HUD presentation failed: ${it.message}") }
            }
        }
        if (ticker == null) {
            ticker = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "zeekr-hud").apply { isDaemon = true }
            }.also { it.scheduleWithFixedDelay({ runCatching { tick() } }, 500, 700, TimeUnit.MILLISECONDS) }
        }
    }

    /** Supply the current CarPlay route geometry for the AR-HUD (null clears it). */
    fun setArRoute(route: ZeekrArHudRoute?) = arHud.setRoute(route)

    fun stop() {
        ticker?.shutdownNow()
        ticker = null
        runCatching { arHud.clear() }
        activity.runOnUiThread {
            onSurface(null)
            runCatching { presentation?.dismiss() }
            presentation = null
        }
        CarPlayNavigationState.reset()
    }

    private fun tick() {
        // Polled here so the HUD stays current while the CarPlay screen is in the background.
        CarPlayNavigationState.setTurnGuidance(com.shilapi.xcertplay.hud.BydNavigationOutputs.turnGuidanceNow())
        arHud.tick(CarPlayNavigationState.guiding)
        apply()
        CarPlayNavigationState.setHudNightMode(if (ZeekrHudSettings.darkEnabled(activity)) true else null)
        applyLayout()
    }

    private var lastLayout: ZeekrHudPresentation.Layout? = null
    private var preset: com.shilapi.xcertplay.hud.zeekr.ZeekrHudPreset? = null
    private var presetResolved = false
    private var lastPresetNote: String? = null

    /**
     * Placement, live: the stock navigation's window for this model (map or junction window, normal or AR,
     * see ZeekrHudPreset) while "Like the stock navigation" is on, else the manual sliders. No reconnect.
     */
    private fun applyLayout() {
        val mode = ZeekrHudSettings.mode(activity)
        val card = mode == ZeekrHudSettings.MODE_CARD
        val stream = if (card) AirPlayInfoPlist.CARD_WIDTH to AirPlayInfoPlist.CARD_HEIGHT
            else ZeekrHudSettings.mapStreamSize(activity)
        if (!presetResolved) {
            presetResolved = true
            preset = ZeekrHudSettings.stockPreset(activity)
        }
        val stock = if (ZeekrHudSettings.stockLayout(activity)) preset ?: ZeekrHudSettings.stockPreset(activity)?.also { preset = it } else null
        val hud = if (stock != null) ZeekrHudArMode.state(activity) else ZeekrHudArMode.State(ar = false, sr = false, side = 0)
        val window = stock?.let { if (card) it.crossWindow(hud.ar, hud.sr, hud.side) else it.mapWindow(hud.ar) }
        val note = "HUD preset: " + (stock?.let { "${it.describe()} -> ${if (card) "junction" else "map"} window ($hud)" }
            ?: if (ZeekrHudSettings.stockLayout(activity)) "none for this HUD display (manual placement)" else "off (manual placement)")
        if (note != lastPresetNote) { lastPresetNote = note; WheelKeyLog.note(note) }
        val next = ZeekrHudPresentation.Layout(
            stream.first, stream.second,
            ZeekrHudSettings.layoutSizePercent(activity, mode),
            ZeekrHudSettings.layoutXPercent(activity, mode),
            ZeekrHudSettings.layoutYPercent(activity, mode),
            window = window,
            windowSpaceWidth = stock?.displayWidth ?: 0,
            windowSpaceHeight = stock?.displayHeight ?: 0,
        )
        if (next == lastLayout) return
        lastLayout = next
        WheelKeyLog.note("HUD host: layout ${if (card) "card" else "map"} ${next.streamWidth}x${next.streamHeight} " +
            (window?.let { "window ${it.left}..${it.right} x ${it.top}..${it.bottom}" }
                ?: "size=${next.sizePercent}% x=${next.xPercent}% y=${next.yPercent}%"))
        activity.runOnUiThread { presentation?.applyLayout(next) }
    }

    private var lastState: String? = null

    private fun apply() {
        val guiding = CarPlayNavigationState.guiding
        // One HUD surface and one mode: the CarPlay map or the CarPlay turn card.
        val card = ZeekrHudSettings.cardEnabled(activity)
        val map = !card && ZeekrHudSettings.mapEnabled(activity)
        CarPlayNavigationState.setWanted(HudScreen.CARD, guiding && card)
        CarPlayNavigationState.setWanted(HudScreen.MAP, guiding && map)
        val state = "guiding=$guiding owns=${CarPlayNavigationState.phoneOwnsGuidance} " +
            "route=${CarPlayNavigationState.routeGuidanceActive} card=$card map=$map " +
            "sessions(card=${CarPlayNavigationState.hasSession(HudScreen.CARD)} " +
            "map=${CarPlayNavigationState.hasSession(HudScreen.MAP)}) surface=${surface != null}"
        if (state != lastState) { lastState = state; WheelKeyLog.note("HUD host: $state") }
    }

    private fun onSurface(s: Surface?) {
        val prev = surface
        surface = s
        if (s != null) {
            for (type in screenTypes()) sink.setSurface(type, s)
        } else if (prev != null) {
            // Release the gone surface from both HUD streams, not only the current mode's: a card/map stream
            // left holding the destroyed surface kept failing to configure its decoder and requesting keyframes.
            for (type in ALL_HUD_STREAM_TYPES) sink.clearSurface(type, prev)
        }
    }

    private fun screenTypes(): List<Int> = buildList {
        // Mutually exclusive on the single HUD surface; the turn card has priority over the map.
        if (ZeekrHudSettings.cardEnabled(activity)) add(AirPlayInfoPlist.STREAM_TYPE_CARD_SCREEN)
        else if (ZeekrHudSettings.mapEnabled(activity)) add(AirPlayInfoPlist.STREAM_TYPE_MAP_SCREEN)
    }

    companion object {
        private const val TAG = "Zeekr-HUD"
        private val ALL_HUD_STREAM_TYPES =
            listOf(AirPlayInfoPlist.STREAM_TYPE_CARD_SCREEN, AirPlayInfoPlist.STREAM_TYPE_MAP_SCREEN)
    }
}

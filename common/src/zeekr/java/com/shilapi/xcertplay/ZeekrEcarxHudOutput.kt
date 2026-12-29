package com.shilapi.xcertplay

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.hud.ClusterTurnGuidance
import com.shilapi.xcertplay.iap2.message.LaneGuidanceLane
import java.lang.reflect.Array as RArray
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Zeekr 001 HUD + cluster navigation output via the ECARX adaptapi (zeekr edition only).
 *
 * The 001 windshield HUD and the cluster TBT widget live on a QNX guest that is only
 * reachable through the vendor's sanctioned ECARX DimInteraction / INaviInteraction API
 * (the raw HAB camera channel a normal app cannot open). The stock Zeekr base map drives
 * them the same way we mirror here:
 *
 *   DimInteraction.create(context)  ->  getNaviInteraction()         (no permission, no focus call)
 *   per update:  notifyTurnByTurnStarted()  ->  updateNavigationInfo(info)
 *   on stop:     notifyTurnByTurnStopped()
 *
 * "info" is an INaviInteraction.INavigationInfo. The vendor impl reads it purely through
 * the interface getters and serialises them to JSON, so we satisfy it with a reflection
 * [Proxy] rather than a compile-time dependency on the vendor SDK (clean-room). The HUD
 * arrow is getNavigationTurnId(); we map our CarPlay maneuver to the ECARX id space via
 * [ZeekrEcarxTurnId]. Diagnostics go to the in-app report (WheelKeyLog) so the HUD can be
 * debugged on the car without a laptop.
 */
internal class ZeekrEcarxHudOutput(private val context: Context) : WindshieldHud {

    private val thread = HandlerThread("zeekr-ecarx-hud").apply { start() }
    private val handler = Handler(thread.looper)
    private val guidanceStatus = ZeekrEcarxGuidanceStatus(context)

    private var dim: Any? = null
    private var navi: Any? = null
    private var naviInfoCls: Class<*>? = null
    @Volatile private var connected = false
    private var released = false
    private var connecting = false
    private var tbtStarted = false
    private var announced = false
    private var lastTurnId = Int.MIN_VALUE
    private var guidanceStartMs = 0L
    private var lastLogMs = 0L

    // Cached INaviInteraction methods, resolved once the navi handle is obtained.
    private var mUpdateNavInfo: Method? = null
    private var mUpdateEtaInfo: Method? = null
    private var etaInfoCls: Class<*>? = null
    private var mUpdateLanes: Method? = null
    private var laneCls: Class<*>? = null
    private var mTbtStart: Method? = null
    private var mTbtStop: Method? = null

    override fun update(guidance: ClusterTurnGuidance?) {
        if (released) return
        if (!announced) { announced = true; WheelKeyLog.note("Ecarx HUD: guidance wired (guidance=${guidance != null})") }
        handler.post { lastGuidance = guidance; render(guidance) }
    }

    // The iPhone sends the route's time left only now and then: re-send the last guidance on a timer so the
    // time left (counted from the arrival time) keeps going down on the cluster and the HUD.
    private var lastGuidance: ClusterTurnGuidance? = null
    private val refresh = object : Runnable {
        override fun run() {
            if (released) return
            lastGuidance?.let { render(it) }
            handler.postDelayed(this, REFRESH_MS)
        }
    }
    init { handler.postDelayed(refresh, REFRESH_MS) }

    private var phoneLanes = emptyList<LaneGuidanceLane>()
    private var lastLanes = emptyList<Int>()
    /** On the iAP2 thread. */
    private val laneListener: (List<LaneGuidanceLane>) -> Unit = { lanes -> handler.post { phoneLanes = lanes; showLanes() } }
    init { CarPlayGlance.laneListener = laneListener }

    /** Sends the lanes when they change. null takes the old ones away, as in the stock navigation. */
    private fun showLanes() {
        val n = navi ?: return
        val type = laneCls ?: return
        val send = mUpdateLanes ?: return
        val pictures = if (tbtStarted && ZeekrInteractionSettings.clusterLanes(context)) ZeekrDimLanes.pictures(phoneLanes) else emptyList()
        if (pictures == lastLanes) return
        val lanes = if (pictures.isEmpty()) null else RArray.newInstance(type, pictures.size).also { array ->
            pictures.forEachIndexed { index, picture -> RArray.set(array, index, laneInfo(type, index, picture)) }
        }
        safe("lanes") {
            send.invoke(n, *arrayOf<Any?>(lanes))
            lastLanes = pictures
            WheelKeyLog.note("Ecarx HUD: lanes $pictures from ${phoneLanes.size}")
        }
    }

    private fun laneInfo(type: Class<*>, index: Int, picture: Int): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "getLaneNumber" -> index
                "getLaneBackIconId" -> picture
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "toString" -> "ZeekrLane($index, $picture)"
                else -> defaultFor(method.returnType)
            }
        }

    /** Route time left in seconds: from the iPhone's arrival time when it sent one, else its last time left. */
    private fun remainingSeconds(g: ClusterTurnGuidance): Long {
        val arrival = g.arrivalEpochSeconds
        if (arrival != null && arrival > 0) return (arrival - System.currentTimeMillis() / 1000L).coerceAtLeast(0)
        return g.remainingSeconds?.coerceAtLeast(0) ?: 0L
    }

    override fun release() {
        if (CarPlayGlance.laneListener === laneListener) CarPlayGlance.laneListener = null
        handler.post {
            released = true
            safe("guidanceStop") { guidanceStatus.setActive(false) }
            safe("tbtStop") { if (connected) mTbtStop?.invoke(navi) }
            safe("guidanceRelease") { guidanceStatus.release() }
            safe("disconnect") { dim?.let { it.javaClass.getMethod("disconnect").invoke(it) } }
            dim = null; navi = null; connected = false
        }
        thread.quitSafely()
    }

    private fun render(guidance: ClusterTurnGuidance?) {
        ensureConnecting()
        val n = navi ?: return
        if (guidance == null) {
            phoneLanes = emptyList()
            if (tbtStarted) {
                showLanes()
                safe("tbtStop") { mTbtStop?.invoke(n) }; tbtStarted = false; lastTurnId = Int.MIN_VALUE
                guidanceStatus.setActive(false)
                WheelKeyLog.note("Ecarx HUD: tbt stopped (no guidance)")
            }
            return
        }
        if (!tbtStarted) {
            safe("tbtStart") { mTbtStart?.invoke(n) }; tbtStarted = true
            guidanceStartMs = android.os.SystemClock.uptimeMillis()
        }
        val turnId = ZeekrEcarxTurnId.of(guidance)
        val remainSeconds = remainingSeconds(guidance)
        val remainMeters = guidance.remainingMeters?.coerceAtLeast(0) ?: 0L
        val info = buildInfo(turnId, guidance, remainSeconds, remainMeters)
        safe("navInfo") { mUpdateNavInfo?.invoke(n, info) }
        if (remainSeconds > 0) safe("etaInfo") {
            val arriveMs = System.currentTimeMillis() + remainSeconds * 1000L
            mUpdateEtaInfo?.invoke(n, etaInfo(remainSeconds, arriveMs, remainMeters))
        }
        showLanes()
        noteManeuver(guidance, turnId)
        // Windshield HUD: push the turn arrow + distance over ICarFunction (separate from the DIM).
        guidanceStatus.updateTurn(ZeekrEcarxTurnId.tla(guidance), guidance.distanceMeters, guidance.road,
            remainSeconds, remainMeters, ZeekrEcarxTurnId.tlaExit(guidance), ZeekrEcarxTurnId.tlaSecond(guidance))
        // Announce guidance (ICarFunction guidance status, the HUD/ZID "navigation running" gate) only after the
        // first arrow and time left have gone out, and once the iPhone has sent the time left (or after
        // ANNOUNCE_WAIT_MS): the HUD takes the finish time when navigation starts on it, so announcing first
        // left it without one until the HUD was switched off and on.
        if (!guidanceStatus.active && (remainSeconds > 0 ||
                android.os.SystemClock.uptimeMillis() - guidanceStartMs >= ANNOUNCE_WAIT_MS)) {
            guidanceStatus.setActive(true)
        }
        // Heartbeat log: on maneuver change or every ~3s, so the report shows whether guidance
        // actually keeps flowing (dist changing) or stalls, plus the raw icon vs mapped turnId.
        val now = android.os.SystemClock.uptimeMillis()
        if (turnId != lastTurnId || now - lastLogMs > 3000L) {
            lastTurnId = turnId; lastLogMs = now
            WheelKeyLog.note("Ecarx HUD: push icon=${guidance.icon} turnId=$turnId dist=${guidance.distanceMeters} road=${guidance.road} " +
                "remain=${remainSeconds}s/${remainMeters}m arrival=${guidance.arrivalEpochSeconds} phoneRemain=${guidance.remainingSeconds}")
        }
    }

    private var lastManeuverKey: String? = null

    /** On every new maneuver: what the iPhone sent and what went to the car, into the session log. */
    private fun noteManeuver(g: ClusterTurnGuidance, turnId: Int) {
        val key = "${g.appleType}|${g.icon}|${g.roundaboutExit}|${g.secondIcon}|${g.raw}"
        if (key == lastManeuverKey) return
        lastManeuverKey = key
        WheelKeyLog.note("Ecarx HUD: maneuver apple=${g.appleType} icon=${g.icon} exit=${g.roundaboutExit} " +
            "turnId=$turnId tla=${ZeekrEcarxTurnId.tla(g)} dist=${g.distanceMeters} second=${g.secondIcon} raw={${g.raw}}")
    }

    private fun etaInfo(remainSeconds: Long, arriveMs: Long, remainMeters: Long): Any {
        val cls = etaInfoCls!!
        return Proxy.newProxyInstance(cls.classLoader, arrayOf(cls)) { proxy, method, args ->
            when (method.name) {
                "getRemainTime" -> remainSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                "getArriveTime" -> arriveMs
                "getRemainDist" -> remainMeters.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                "toString" -> "ZeekrEtaInfo(remain=$remainSeconds arrive=$arriveMs dist=$remainMeters)"
                else -> defaultFor(method.returnType)
            }
        }
    }

    private fun ensureConnecting() {
        if (connected || released) return
        if (!connecting) {
            connecting = true
            runCatching {
                val dimCls = Class.forName("com.ecarx.xui.adaptapi.diminteraction.DimInteraction")
                val instance = dimCls.getMethod("create", Context::class.java)
                    .invoke(null, context.applicationContext) ?: return@runCatching
                dim = instance
                // Register a connect watcher as a fallback, then attempt the handle immediately
                // (the stock base map obtains it right after create(), without waiting).
                runCatching {
                    val watcherCls = Class.forName("com.ecarx.xui.adaptapi.binder.IConnectable\$IConnectWatcher")
                    val watcher = Proxy.newProxyInstance(watcherCls.classLoader, arrayOf(watcherCls)) { proxy, method, args ->
                        when (method.name) {
                            "onConnected" -> { handler.post { bindNavi() }; null }
                            "onDisConnected" -> { connected = false; null }
                            "toString" -> "ZeekrEcarxConnectWatcher"
                            "hashCode" -> System.identityHashCode(proxy)
                            "equals" -> proxy === args?.getOrNull(0)
                            else -> null
                        }
                    }
                    dimCls.getMethod("registerConnectWatcher", watcherCls).invoke(instance, watcher)
                    dimCls.getMethod("connect").invoke(instance)
                }
            }.onFailure {
                Log.w(TAG, "ECARX connect failed: ${it.message}")
                WheelKeyLog.note("Ecarx HUD: connect failed ${it.javaClass.simpleName}")
                connecting = false
            }
        }
        if (navi == null) bindNavi()
    }

    private fun bindNavi() {
        if (connected || dim == null) return
        val instance = dim ?: return
        runCatching {
            val n = instance.javaClass.getMethod("getNaviInteraction").invoke(instance) ?: return
            val naviCls = Class.forName("com.ecarx.xui.adaptapi.diminteraction.INaviInteraction")
            naviInfoCls = Class.forName("com.ecarx.xui.adaptapi.diminteraction.INaviInteraction\$INavigationInfo")
            mUpdateNavInfo = naviCls.getMethod("updateNavigationInfo", naviInfoCls)
            // The finish time on the HUD/cluster: the stock navigation sends it separately (updateETAInfo with
            // arriveTime in epoch ms, NaviControllerProxy); without it the HUD showed 2:00 (time 0) at best.
            runCatching {
                etaInfoCls = Class.forName("com.ecarx.xui.adaptapi.diminteraction.INaviInteraction\$IEtaInfo")
                mUpdateEtaInfo = naviCls.getMethod("updateETAInfo", etaInfoCls)
            }.onFailure { WheelKeyLog.note("Ecarx HUD: no updateETAInfo (${it.javaClass.simpleName})") }
            runCatching {
                val lane = Class.forName("com.ecarx.xui.adaptapi.diminteraction.INaviInteraction\$ILaneInfo")
                mUpdateLanes = naviCls.getMethod("updateLaneInfo", RArray.newInstance(lane, 0).javaClass)
                laneCls = lane
            }.onFailure { WheelKeyLog.note("Ecarx HUD: no updateLaneInfo (${it.javaClass.simpleName})") }
            mTbtStart = naviCls.getMethod("notifyTurnByTurnStarted")
            mTbtStop = naviCls.getMethod("notifyTurnByTurnStopped")
            navi = n
            connected = true
        }.onFailure {
            Log.w(TAG, "ECARX navi init failed: ${it.message}")
            WheelKeyLog.note("Ecarx HUD: navi init failed ${it.javaClass.simpleName}")
        }
        if (connected) {
            Log.i(TAG, "ECARX HUD connected, navi ready")
            WheelKeyLog.note("Ecarx HUD: connected, navi ready")
        }
    }

    /** INavigationInfo via reflection Proxy: the vendor impl reads it through getters only. */
    // getETA / getDistanceToDestination: the route's remaining seconds and meters, as the stock navigation
    // fills them (NaviInfoToDim.mETA = routeRemain.time, mDistanceToDest = routeRemain.dist).
    private fun buildInfo(turnId: Int, guidance: ClusterTurnGuidance, remainSeconds: Long, remainMeters: Long): Any {
        val cls = naviInfoCls!!
        return Proxy.newProxyInstance(cls.classLoader, arrayOf(cls)) { proxy, method, args ->
            if (method.declaringClass == Any::class.java) {
                return@newProxyInstance when (method.name) {
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "ZeekrNavInfo(turnId=$turnId)"
                    else -> null
                }
            }
            when (method.name) {
                "getNavigationTurnId" -> turnId
                "getNavigationTurnSVG" -> ""
                "getNextGuidancePointName" -> guidance.road
                "getDistanceToNextGuidancePoint" -> guidance.distanceMeters.toLong()
                "getNavigationStatus" -> 0          // stock leaves naviStatus at 0
                "getETA" -> remainSeconds
                "getDistanceToDestination" -> remainMeters
                "getSecondTurnId" -> ZeekrEcarxTurnId.second(guidance)
                "getSecondPointName" -> guidance.secondRoad
                else -> defaultFor(method.returnType)
            }
        }
    }

    private fun defaultFor(t: Class<*>): Any? = when {
        t == java.lang.Boolean.TYPE -> false
        t == java.lang.Integer.TYPE || t == java.lang.Short.TYPE ||
            t == java.lang.Byte.TYPE || t == Character.TYPE -> 0
        t == java.lang.Long.TYPE -> 0L
        t == java.lang.Float.TYPE -> 0f
        t == java.lang.Double.TYPE -> 0.0
        t == String::class.java -> ""
        t == Bundle::class.java -> Bundle()
        t.isArray -> RArray.newInstance(t.componentType, 0)
        else -> null
    }

    private inline fun safe(what: String, block: () -> Unit) {
        runCatching { block() }.onFailure { Log.w(TAG, "$what failed: ${it.message}") }
    }

    private companion object {
        private const val TAG = "Zeekr-EcarxHUD"
        private const val REFRESH_MS = 10_000L
        private const val ANNOUNCE_WAIT_MS = 3_000L
    }
}

// From yehn00/ZeePlay.
package com.shilapi.xcertplay

import android.content.Context
import android.os.IBinder
import android.util.Log
import com.shilapi.xcertplay.airplay.CarClimateCommand
import com.shilapi.xcertplay.airplay.CarClimateReading
import com.shilapi.xcertplay.airplay.CarClimateSwitch
import com.shilapi.xcertplay.airplay.CarClimateWriteBack
import com.shilapi.xcertplay.airplay.CarClimateZone
import com.shilapi.xcertplay.airplay.CarPlayClimate
import com.shilapi.xcertplay.airplay.CarPlayVehicleProfile
import com.shilapi.xcertplay.airplay.CarTemperature
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Bridges Zeekr's real HVAC services into CarPlay Ultra's [CarClimateReading] /
 * [CarPlayVehicleProfile] / [CarClimateWriteBack] contract.
 *
 * Read path combines [ZeekrHvacBinderClient] (direct `ZeekrHavcService` push watcher + initial read)
 * with [ZeekrHvacCarManagerReader] (reflective read-only `Car.getCarManager("hvac")` fallback).
 * Write path goes exclusively through [ZeekrHvacBinderClient] and never fakes success.
 *
 * Safe to instantiate and start on non-Zeekr devices and Robolectric: until at least one real
 * field is read, [reading] returns `null` and [profile] returns [CarPlayVehicleProfile.NONE].
 */
class ZeekrClimateBridge internal constructor(
    private val binder: ZeekrHvacBinderOps,
    private val reader: ZeekrHvacReaderOps,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
) : CarClimateWriteBack {

    constructor(context: Context) : this(
        binder = ZeekrHvacBinderClient(context),
        reader = ZeekrHvacCarManagerReader(context),
    )

    @Volatile
    var onChanged: ((CarClimateReading) -> Unit)? = null

    private val lock = Any()
    private val initialReadLock = Object()
    private var started = false
    private var binderConnected = false
    private var readerConnected = false
    private var executor: ScheduledExecutorService? = null
    private var pollTask: ScheduledFuture<*>? = null
    private val watchers = mutableListOf<IBinder>()

    private var binderReading: CarClimateReading = EMPTY_READING
    private var readerReading: CarClimateReading = EMPTY_READING
    private var lastPublished: CarClimateReading? = null

    private val watcherListener = object : ZeekrHvacBinderClient.HvacChangeListener {
        override fun onFunctionChanged(functionId: Int) {
            schedule { refreshBinderFunction(functionId) }
        }

        override fun onFunctionValueChanged(functionId: Int, zone: Int, value: Int) {
            if (functionId == ZeekrHvacBinderClient.HVAC_FUNC_TEMP) {
                // Float target temperatures are read back via getCustomizeFunctionZoneValue.
                schedule { refreshBinderTemp(zone) }
                return
            }
            val updated = applyBinderIntUpdate(functionId, zone, value)
            if (updated != null) {
                onChanged?.invoke(updated)
            }
            if (functionId == ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED && value == ZeekrHvacBinderClient.FAN_SPEED_LEVEL_AUTO) {
                schedule { refreshBinderFunction(ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING) }
            }
        }
    }

    /** Start connecting both HVAC sources on a single daemon background thread. Idempotent. */
    fun start() {
        val exec: ScheduledExecutorService
        synchronized(lock) {
            if (started) return
            started = true
            exec = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, THREAD_NAME).apply { isDaemon = true }
            }
            executor = exec
        }

        binder.onConnectionChanged = { connected ->
            synchronized(lock) { binderConnected = connected }
            UltraDiagnostics.updateClimate(binderConnected = connected)
            if (connected) {
                UltraDiagnostics.clearClimateError()
                schedule {
                    registerWatchers()
                    refreshAllFromBinder()
                }
            }
        }
        reader.onConnectionChanged = { connected ->
            synchronized(lock) { readerConnected = connected }
            UltraDiagnostics.updateClimate(readerConnected = connected)
            if (connected) {
                UltraDiagnostics.clearClimateError()
                schedule { refreshFromReader() }
            }
        }

        safeSubmit(exec) {
            try {
                val ok = binder.bind()
                if (!ok) {
                    UltraDiagnostics.updateClimate(error = "clim:bindFalse")
                }
            } catch (tr: Throwable) {
                UltraDiagnostics.updateClimate(error = "clim:bind_${tr.javaClass.simpleName}")
                Log.w(TAG, "Binder bind failed: ${tr.message}")
            }
            try {
                val ok = reader.connect()
                if (!ok) {
                    UltraDiagnostics.updateClimate(error = "clim:carFalse")
                }
            } catch (tr: Throwable) {
                UltraDiagnostics.updateClimate(error = "clim:car_${tr.javaClass.simpleName}")
                Log.w(TAG, "CarManager reader connect failed: ${tr.message}")
            }
            if (binder.isConnected()) {
                synchronized(lock) { binderConnected = true }
                UltraDiagnostics.updateClimate(binderConnected = true)
                registerWatchers()
                refreshAllFromBinder()
            }
            refreshFromReader()
        }

        if (pollIntervalMs > 0L) {
            val future = try {
                exec.scheduleWithFixedDelay(
                    { refreshFromReader() },
                    pollIntervalMs,
                    pollIntervalMs,
                    TimeUnit.MILLISECONDS,
                )
            } catch (_: Throwable) {
                null
            }
            synchronized(lock) {
                if (started) pollTask = future else future?.cancel(false)
            }
        }
    }

    /** Stop polling, unregister watchers, disconnect both sources, and clear cached readings. Idempotent. */
    fun stop() {
        val exec: ScheduledExecutorService?
        val task: ScheduledFuture<*>?
        val registeredWatchers: List<IBinder>
        synchronized(lock) {
            if (!started) return
            started = false
            binderConnected = false
            readerConnected = false
            task = pollTask
            pollTask = null
            exec = executor
            executor = null
            registeredWatchers = watchers.toList()
            watchers.clear()
            binderReading = EMPTY_READING
            readerReading = EMPTY_READING
            lastPublished = null
        }
        UltraDiagnostics.updateClimate(
            binderConnected = false,
            readerConnected = false,
            fields = 0,
            profileDeclared = false,
        )
        synchronized(initialReadLock) { initialReadLock.notifyAll() }

        binder.onConnectionChanged = null
        reader.onConnectionChanged = null
        task?.cancel(false)

        if (exec != null) {
            val cleanupDone = safeSubmit(exec) {
                cleanupSources(registeredWatchers)
            }
            exec.shutdown()
            if (!cleanupDone) {
                cleanupSources(registeredWatchers)
            }
        } else {
            cleanupSources(registeredWatchers)
        }
    }

    /**
     * Waits up to [timeoutMs] for an in-flight initial read after [start].
     * Returns immediately if a reading is already cached, [start] was not called, or [stop] ran.
     */
    fun awaitInitialRead(timeoutMs: Long) {
        if (timeoutMs <= 0L) return
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(initialReadLock) {
            while (true) {
                val done = synchronized(lock) { !started || mergeReadings(binderReading, readerReading) != null }
                if (done) return
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return
                try {
                    initialReadLock.wait(remaining)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
            }
        }
    }

    /** Latest merged real climate reading, or `null` if neither source has reported any field. */
    fun reading(): CarClimateReading? = synchronized(lock) {
        mergeReadings(binderReading, readerReading)
    }

    /**
     * Profile derived strictly from fields that have really been read:
     * - `climate = true` only when at least one non-seat climate field is non-null.
     * - `seatHeating = true` only when driver or passenger seat heating is non-null.
     * - `radio = false`.
     */
    fun profile(): CarPlayVehicleProfile = profileFor(reading())

    /** Apply one allow-listed [CarClimateCommand] via `ZeekrHavcService`. Returns `false` on any failure. */
    override fun apply(command: CarClimateCommand): Boolean {
        if (!binder.isConnected()) return false
        val ok = try {
            applyToBinder(binder, command)
        } catch (tr: Throwable) {
            runCatching { Log.w(TAG, "apply($command) failed: ${tr.message}") }
            false
        }
        if (ok) {
            // Confirm the real car state asynchronously instead of fabricating optimistic values.
            schedule { refreshAfterWrite(command) }
        }
        return ok
    }

    /** Visible for tests: merges a reader snapshot into state and notifies [onChanged] on change. */
    internal fun ingestReaderSnapshot(snapshot: ZeekrHvacCarManagerReader.HvacSnapshot?) {
        if (snapshot == null) return
        for ((key, value) in snapshot.rawByKeyArea) {
            if (REPORTED_READER_KEYS.any(key::startsWith) && value != null) raw["car $key"] = (value as? Number)?.toInt() ?: if (value == true) 1 else 0
        }
        val converted = fromReaderSnapshot(snapshot) ?: return
        val notify = updateState {
            readerReading = converted
        }
        if (notify != null) onChanged?.invoke(notify)
    }

    /** Visible for tests: applies one binder int/enum update and notifies [onChanged] on change. */
    internal fun ingestBinderInt(functionId: Int, zone: Int, rawValue: Int) {
        val notify = applyBinderIntUpdate(functionId, zone, rawValue)
        if (notify != null) onChanged?.invoke(notify)
    }

    /** Visible for tests: applies one binder float temperature update and notifies [onChanged] on change. */
    internal fun ingestBinderTemp(zone: Int, tempC: Float?) {
        val temp = sanitizeTempC(tempC?.toDouble()) ?: return
        val notify = updateState {
            binderReading = when (zone) {
                ZeekrHvacBinderClient.ZONE_ROW_1_LEFT -> binderReading.copy(driverTarget = temp)
                ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT -> binderReading.copy(passengerTarget = temp)
                else -> return@updateState
            }
        }
        if (notify != null) onChanged?.invoke(notify)
    }

    /** The last value of each function and zone as the car gave it, for the report. */
    private val raw = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** What the car has not given, or gave in a form that is not known, with the raw values; null when all is read. */
    fun unread(): String? {
        val read = reading() ?: return "nothing read"
        val missing = listOfNotNull(
            "power".takeIf { read.hvacOn == null }, "ac".takeIf { read.compressorOn == null },
            "maxAc".takeIf { read.maxAcOn == null }, "defrost".takeIf { read.maxDefrostOn == null },
            "auto".takeIf { read.autoClimateOn == null }, "recirculation".takeIf { read.recirculationOn == null },
            "sync".takeIf { read.zonesSynced == null }, "driverTemperature".takeIf { read.driverTarget == null },
            "passengerTemperature".takeIf { read.passengerTarget == null },
            "fan".takeIf { read.fanLevel == null && read.fanAuto != true && read.autoClimateOn != true },
            "driverSeat".takeIf { read.driverSeatHeating == null }, "passengerSeat".takeIf { read.passengerSeatHeating == null })
        return if (missing.isEmpty()) null else "$missing raw=${raw.toSortedMap()}"
    }

    private fun applyBinderIntUpdate(functionId: Int, zone: Int, rawValue: Int): CarClimateReading? =
        updateState {
            raw["0x%x@%d".format(functionId, zone)] = rawValue
            val next = applyBinderInt(binderReading, functionId, zone, rawValue) ?: return@updateState
            binderReading = next
        }

    private fun updateState(mutate: () -> Unit): CarClimateReading? {
        var profileDeclared = false
        var fieldCount = 0
        var hasNew = false
        val notify = synchronized(lock) {
            mutate()
            val merged = mergeReadings(binderReading, readerReading)
            val prof = profileFor(merged)
            profileDeclared = prof.climate || prof.seatHeating
            fieldCount = countFields(merged)
            if (merged != null) {
                hasNew = true
                if (merged != lastPublished) {
                    lastPublished = merged
                    merged
                } else {
                    null
                }
            } else {
                null
            }
        }
        if (hasNew) {
            UltraDiagnostics.updateClimate(fields = fieldCount, profileDeclared = profileDeclared)
            UltraDiagnostics.clearClimateError()
            synchronized(initialReadLock) { initialReadLock.notifyAll() }
        }
        return notify
    }

    private fun schedule(block: () -> Unit) {
        val exec = synchronized(lock) { if (started) executor else null } ?: return
        safeSubmit(exec, block)
    }

    private fun safeSubmit(exec: ScheduledExecutorService, block: () -> Unit): Boolean = try {
        exec.execute {
            try {
                block()
            } catch (tr: Throwable) {
                Log.w(TAG, "Background task failed: ${tr.message}")
            }
        }
        true
    } catch (_: Throwable) {
        false
    }

    private fun cleanupSources(registeredWatchers: List<IBinder>) {
        for (token in registeredWatchers) {
            try {
                binder.unregisterWatcher(token)
            } catch (_: Throwable) {
            }
        }
        try {
            binder.unbind()
        } catch (_: Throwable) {
        }
        try {
            reader.disconnect()
        } catch (_: Throwable) {
        }
    }

    private fun registerWatchers() {
        val isActive = synchronized(lock) { started }
        if (!isActive || !binder.isConnected()) return
        val existing = synchronized(lock) { watchers.isNotEmpty() }
        if (existing) return

        val registered = mutableListOf<IBinder>()
        for (funcId in WATCHED_FUNCTION_IDS) {
            val token = try {
                binder.registerWatcher(funcId, watcherListener)
            } catch (_: Throwable) {
                null
            }
            if (token != null) registered += token
        }
        synchronized(lock) {
            if (started) {
                watchers.addAll(registered)
            } else {
                for (token in registered) {
                    try {
                        binder.unregisterWatcher(token)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun refreshFromReader() {
        val isActive = synchronized(lock) { started }
        if (!isActive) return
        val snapshot = try {
            reader.readSnapshot()
        } catch (_: Throwable) {
            null
        }
        ingestReaderSnapshot(snapshot)
    }

    private fun refreshAllFromBinder() {
        if (!binder.isConnected()) return
        for (funcId in WATCHED_FUNCTION_IDS) {
            refreshBinderFunction(funcId)
        }
    }

    private fun refreshBinderFunction(functionId: Int) {
        if (!binder.isConnected()) return
        when (functionId) {
            ZeekrHvacBinderClient.HVAC_FUNC_TEMP -> {
                refreshBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT)
                refreshBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT)
            }
            ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED -> {
                // With the fan on automatic the car keeps no speed here: a 0 then is "nothing", not a fan that stands.
                // The speed itself, and a fan turned off, also come through the watcher.
                binder.getFunctionZoneValue(functionId, ZeekrHvacBinderClient.ZONE_ROW_1_ALL)
                    ?.takeIf { it != 0 || reading()?.hvacOn != true }
                    ?.let { ingestBinderInt(functionId, ZeekrHvacBinderClient.ZONE_ROW_1_ALL, it) }
            }
            ZeekrHvacBinderClient.HVAC_FUNC_POWER,
            ZeekrHvacBinderClient.HVAC_FUNC_AUTO,
            ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING -> {
                // The 001 gives these for the front and the rear row apart.
                val front = ZeekrHvacBinderClient.ZONE_ROW_1_ALL
                (binder.getFunctionZoneValue(functionId, front)
                    ?: binder.getFunctionZoneValue(functionId, ZeekrHvacBinderClient.ZONE_ALL)
                    ?: binder.getFunctionValue(functionId))?.let { ingestBinderInt(functionId, front, it) }
            }
            ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING -> {
                binder.getFunctionZoneValue(functionId, ZeekrHvacBinderClient.ZONE_ROW_1_LEFT)
                    ?.let { ingestBinderInt(functionId, ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, it) }
                binder.getFunctionZoneValue(functionId, ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT)
                    ?.let { ingestBinderInt(functionId, ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT, it) }
            }
            else -> {
                val value = binder.getFunctionZoneValue(functionId, ZeekrHvacBinderClient.ZONE_ALL)
                    ?: binder.getFunctionValue(functionId)
                if (value != null) {
                    ingestBinderInt(functionId, ZeekrHvacBinderClient.ZONE_ALL, value)
                }
            }
        }
    }

    private fun refreshBinderTemp(zone: Int) {
        if (!binder.isConnected()) return
        if (zone != ZeekrHvacBinderClient.ZONE_ROW_1_LEFT && zone != ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT) return
        val temp = try {
            binder.getCustomizeFunctionZoneValue(ZeekrHvacBinderClient.HVAC_FUNC_TEMP, zone)
        } catch (_: Throwable) {
            null
        }
        ingestBinderTemp(zone, temp)
    }

    private fun refreshAfterWrite(command: CarClimateCommand) {
        when (command) {
            is CarClimateCommand.Switch -> {
                refreshBinderFunction(switchFunctionId(command.function))
                scheduleCheck(command)
            }
            is CarClimateCommand.TargetTemperature -> refreshBinderTemp(zeekrZone(command.zone))
            is CarClimateCommand.FanLevel -> refreshBinderFunction(ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED)
            is CarClimateCommand.SeatHeating -> {
                val zone = zeekrZone(command.zone)
                binder.getFunctionZoneValue(ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING, zone)
                    ?.let { ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING, zone, it) }
            }
        }
    }

    /**
     * The car says yes to a switch it then leaves alone, for example where its own conditions are not met. One report
     * line with what it says of the function, if the value is not there [CHECK_AFTER_MS] later.
     */
    private fun scheduleCheck(command: CarClimateCommand.Switch) {
        val exec = synchronized(lock) { if (started) executor else null } ?: return
        runCatching {
            exec.schedule({ runCatching { notTaken(command)?.let { WheelKeyLog.note(it) } } }, CHECK_AFTER_MS, TimeUnit.MILLISECONDS)
        }
    }

    internal fun notTaken(command: CarClimateCommand.Switch): String? {
        val function = switchFunctionId(command.function)
        val zone = switchZone(command.function)
        val asked = switchValue(command)
        val now = binder.getFunctionZoneValue(function, zone)
        if (now == asked) return null
        return "Climate for CarPlay: the car left ${command.function} as it was: function=0x%x asked=%d now=%s status=%s"
            .format(function, asked, now, binder.isFunctionZoneSupported(function, zone))
    }

    companion object {
        private const val TAG = "ZeekrClimateBridge"
        private const val CHECK_AFTER_MS = 2_000L
        private const val THREAD_NAME = "ZeekrClimateBridge"
        private const val DEFAULT_POLL_INTERVAL_MS = 2_000L
        private const val TEMP_SANITY_MIN_C = 10.0
        private const val TEMP_SANITY_MAX_C = 35.0

        private val EMPTY_READING = CarClimateReading()
        private val REPORTED_READER_KEYS = listOf("hvac_fan_speed", "hvac_auto_mode", "hvac_power_on")
        private val REAR_ZONES = setOf(ZeekrHvacBinderClient.ZONE_ROW_2_LEFT, ZeekrHvacBinderClient.ZONE_ROW_2_RIGHT,
            ZeekrHvacBinderClient.ZONE_ROW_2_ALL)

        private val WATCHED_FUNCTION_IDS = intArrayOf(
            ZeekrHvacBinderClient.HVAC_FUNC_POWER,
            ZeekrHvacBinderClient.HVAC_FUNC_AUTO,
            ZeekrHvacBinderClient.HVAC_FUNC_AC,
            ZeekrHvacBinderClient.HVAC_FUNC_AC_MAX,
            ZeekrHvacBinderClient.HVAC_FUNC_DEFROST_FRONT_MAX,
            ZeekrHvacBinderClient.HVAC_FUNC_CIRCULATION,
            ZeekrHvacBinderClient.HVAC_FUNC_TEMP_DUAL,
            ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED,
            ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING,
            ZeekrHvacBinderClient.HVAC_FUNC_TEMP,
            ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING,
        )

        /** Map a [CarClimateCommand] to its exact `ZeekrHavcService` write call. */
        internal fun applyToBinder(binder: ZeekrHvacBinderOps, command: CarClimateCommand): Boolean =
            when (command) {
                is CarClimateCommand.Switch -> {
                    val funcId = switchFunctionId(command.function)
                    binder.setFunctionZoneValue(funcId, switchZone(command.function), switchValue(command))
                }
                is CarClimateCommand.TargetTemperature -> {
                    if (!command.celsius.isFinite() ||
                        command.celsius !in CarPlayClimate.TARGET_MIN_C..CarPlayClimate.TARGET_MAX_C
                    ) {
                        false
                    } else {
                        val stepped = ((command.celsius / CarPlayClimate.TARGET_STEP_C).roundToInt() *
                            CarPlayClimate.TARGET_STEP_C).toFloat()
                        binder.setCustomizeFunctionZoneValue(
                            ZeekrHvacBinderClient.HVAC_FUNC_TEMP,
                            zeekrZone(command.zone),
                            stepped,
                        )
                    }
                }
                is CarClimateCommand.FanLevel -> {
                    val enumVal = carPlayFanToZeekrEnum(command.level) ?: return false
                    binder.setFunctionZoneValue(
                        ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED,
                        ZeekrHvacBinderClient.ZONE_ROW_1_ALL,
                        enumVal,
                    )
                }
                is CarClimateCommand.SeatHeating -> {
                    val enumVal = carPlaySeatHeatingToZeekrEnum(command.level) ?: return false
                    binder.setFunctionZoneValue(
                        ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING,
                        zeekrZone(command.zone),
                        enumVal,
                    )
                }
            }

        internal fun switchFunctionId(function: CarClimateSwitch): Int = when (function) {
            CarClimateSwitch.AC -> ZeekrHvacBinderClient.HVAC_FUNC_AC
            CarClimateSwitch.MAX_AC -> ZeekrHvacBinderClient.HVAC_FUNC_AC_MAX
            CarClimateSwitch.RECIRCULATION -> ZeekrHvacBinderClient.HVAC_FUNC_CIRCULATION
            CarClimateSwitch.FRONT_DEFROST -> ZeekrHvacBinderClient.HVAC_FUNC_DEFROST_FRONT_MAX
            CarClimateSwitch.AUTO -> ZeekrHvacBinderClient.HVAC_FUNC_AUTO
            CarClimateSwitch.SYNC -> ZeekrHvacBinderClient.HVAC_FUNC_TEMP_DUAL
        }

        /** Automatic mode is each row's own; the others are the whole car's. */
        internal fun switchZone(function: CarClimateSwitch): Int =
            if (function == CarClimateSwitch.AUTO) ZeekrHvacBinderClient.ZONE_ROW_1_ALL else ZeekrHvacBinderClient.ZONE_ALL

        internal fun switchValue(command: CarClimateCommand.Switch): Int = when (command.function) {
            CarClimateSwitch.RECIRCULATION ->
                if (command.on) ZeekrHvacBinderClient.CIRCULATION_INNER else ZeekrHvacBinderClient.CIRCULATION_OUTSIDE
            // The car's function is "dual", the inverse of SYNC.
            CarClimateSwitch.SYNC -> if (command.on) 0 else 1
            else -> if (command.on) 1 else 0
        }

        internal fun zeekrZone(zone: CarClimateZone): Int = when (zone) {
            CarClimateZone.DRIVER -> ZeekrHvacBinderClient.ZONE_ROW_1_LEFT
            CarClimateZone.PASSENGER -> ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT
        }

        /** CarPlay 0..7 -> Zeekr level 0..9 (1 never drops to 0). Returns `null` if out of bounds. */
        internal fun carPlayFanToZeekrLevel(level: Int): Int? {
            if (level !in 0..CarPlayClimate.FAN_LEVEL_MAX) return null
            if (level == 0) return 0
            return (level.toDouble() * ZeekrHvacBinderClient.ZEEKR_FAN_MAX / CarPlayClimate.FAN_LEVEL_MAX)
                .roundToInt()
                .coerceIn(1, ZeekrHvacBinderClient.ZEEKR_FAN_MAX)
        }

        internal fun carPlayFanToZeekrEnum(level: Int): Int? {
            val zeekrLevel = carPlayFanToZeekrLevel(level) ?: return null
            return if (zeekrLevel == 0) 0 else ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1 + (zeekrLevel - 1)
        }

        /** The vehicle property itself: 0..9 is the fan by hand, 10..14 the automatic strengths. */
        private val VEHICLE_AUTO_FAN = 10..14

        /** The automatic fan's strength on CarPlay's scale; null for a value that is not one. */
        internal fun autoFanStrength(raw: Int): Int? = when (raw) {
            ZeekrHvacBinderClient.AUTO_FAN_SILENT -> 1
            ZeekrHvacBinderClient.AUTO_FAN_QUIETER -> 2
            ZeekrHvacBinderClient.AUTO_FAN_NORMAL -> 4
            ZeekrHvacBinderClient.AUTO_FAN_HIGH -> 6
            ZeekrHvacBinderClient.AUTO_FAN_HIGHER -> CarPlayClimate.FAN_LEVEL_MAX
            else -> (raw - ZeekrHvacBinderClient.AUTO_FAN_SPEED_LEVEL_1 + 1).takeIf { it in 1..ZeekrHvacBinderClient.ZEEKR_FAN_MAX }
                ?.let { CarPlayClimate.fanLevel(it, ZeekrHvacBinderClient.ZEEKR_FAN_MAX) }
        }

        /** Zeekr fan raw (enum or plain 0..9) -> CarPlay 0..7. Returns `null` for unknown values. */
        internal fun zeekrFanToCarPlay(raw: Int): Int? {
            val level = decodeZeekrLevel(
                raw = raw,
                enumBase = ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1,
                maxLevel = ZeekrHvacBinderClient.ZEEKR_FAN_MAX,
            ) ?: return null
            return CarPlayClimate.fanLevel(level, ZeekrHvacBinderClient.ZEEKR_FAN_MAX)
        }

        /** CarPlay 0..2 -> Zeekr seat heating 0..3 (0=off, 1=med(2), 2=high(3)). */
        internal fun carPlaySeatHeatingToZeekrLevel(level: Int): Int? {
            if (level !in 0..CarPlayClimate.SEAT_HEATING_MAX) return null
            if (level == 0) return 0
            return (level.toDouble() * ZeekrHvacBinderClient.ZEEKR_SEAT_HEATING_MAX / CarPlayClimate.SEAT_HEATING_MAX)
                .roundToInt()
                .coerceIn(1, ZeekrHvacBinderClient.ZEEKR_SEAT_HEATING_MAX)
        }

        internal fun carPlaySeatHeatingToZeekrEnum(level: Int): Int? {
            val zeekrLevel = carPlaySeatHeatingToZeekrLevel(level) ?: return null
            return if (zeekrLevel == 0) 0 else ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1 + (zeekrLevel - 1)
        }

        /** Zeekr seat heating raw (enum or plain 0..3) -> CarPlay 0..2 (lowest non-zero stays 1). */
        internal fun zeekrSeatHeatingToCarPlay(raw: Int): Int? {
            val level = decodeZeekrLevel(
                raw = raw,
                enumBase = ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1,
                maxLevel = ZeekrHvacBinderClient.ZEEKR_SEAT_HEATING_MAX,
            ) ?: return null
            if (level == 0) return 0
            return (level.toDouble() * CarPlayClimate.SEAT_HEATING_MAX / ZeekrHvacBinderClient.ZEEKR_SEAT_HEATING_MAX)
                .roundToInt()
                .coerceIn(1, CarPlayClimate.SEAT_HEATING_MAX)
        }

        private fun decodeZeekrLevel(raw: Int, enumBase: Int, maxLevel: Int): Int? = when {
            raw == 0 -> 0
            raw in enumBase until (enumBase + maxLevel) -> (raw - enumBase) + 1
            raw in 1..maxLevel -> raw
            else -> null
        }

        internal fun decodeBinderBool(raw: Int): Boolean? = when (raw) {
            0 -> false
            1 -> true
            else -> null
        }

        internal fun decodeBinderCirculation(raw: Int): Boolean? = when (raw) {
            ZeekrHvacBinderClient.CIRCULATION_INNER -> true
            ZeekrHvacBinderClient.CIRCULATION_OUTSIDE -> false
            1 -> true
            0 -> false
            else -> null
        }

        internal fun sanitizeTempC(celsius: Double?): CarTemperature? =
            celsius?.takeIf { it.isFinite() && it in TEMP_SANITY_MIN_C..TEMP_SANITY_MAX_C }
                ?.let { CarTemperature.Celsius(it) }

        internal fun applyBinderInt(
            current: CarClimateReading,
            functionId: Int,
            zone: Int,
            rawValue: Int,
        ): CarClimateReading? = if (zone in REAR_ZONES) null else when (functionId) {
            // CarPlay shows the front row; the rear one is on, or on automatic, by itself.
            ZeekrHvacBinderClient.HVAC_FUNC_POWER ->
                decodeBinderBool(rawValue)?.let { current.copy(hvacOn = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_AUTO ->
                decodeBinderBool(rawValue)?.let { current.copy(autoClimateOn = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_AC ->
                decodeBinderBool(rawValue)?.let { current.copy(compressorOn = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_AC_MAX ->
                decodeBinderBool(rawValue)?.let { current.copy(maxAcOn = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_DEFROST_FRONT_MAX ->
                decodeBinderBool(rawValue)?.let { current.copy(maxDefrostOn = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_CIRCULATION ->
                decodeBinderCirculation(rawValue)?.let { current.copy(recirculationOn = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_TEMP_DUAL ->
                // Zeekr's dual-zone toggle is the inverse of CarPlay's zonesSynced.
                decodeBinderBool(rawValue)?.let { current.copy(zonesSynced = !it) }
            ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED -> {
                if (zone == ZeekrHvacBinderClient.ZONE_ROW_1_ALL || zone == ZeekrHvacBinderClient.ZONE_ALL || zone == 0) {
                    if (rawValue == ZeekrHvacBinderClient.FAN_SPEED_LEVEL_AUTO) {
                        // The last manual level is not the fan's speed now.
                        if (current.fanAuto == true) current else current.copy(fanAuto = true, fanLevel = null)
                    } else zeekrFanToCarPlay(rawValue)?.let { current.copy(fanLevel = it, fanAuto = false) }
                } else null
            }
            // One fan value in the car, two functions here: AdaptService gives 0..9 as HVAC_FUNC_FAN_SPEED and, with the
            // fan on automatic, 10..14 as this one, and then says nothing of the first. A setting that arrives while
            // the driver holds the fan by hand, with automatic climate off, is only a preference.
            ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING ->
                if (current.fanAuto == false && current.autoClimateOn != true) null
                else autoFanStrength(rawValue)?.let { current.copy(fanAuto = true, fanLevel = it) }
            ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING -> {
                val level = zeekrSeatHeatingToCarPlay(rawValue) ?: return null
                when (zone) {
                    ZeekrHvacBinderClient.ZONE_ROW_1_LEFT -> current.copy(driverSeatHeating = level)
                    ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT -> current.copy(passengerSeatHeating = level)
                    else -> null
                }
            }
            else -> null
        }

        internal fun fromReaderSnapshot(snapshot: ZeekrHvacCarManagerReader.HvacSnapshot): CarClimateReading? {
            val reading = CarClimateReading(
                hvacOn = snapshot.powerOn,
                compressorOn = snapshot.acOn,
                maxAcOn = snapshot.maxAcOn,
                maxDefrostOn = snapshot.maxDefrosterOn ?: snapshot.windowDefrosterOn,
                autoClimateOn = snapshot.autoMode,
                recirculationOn = snapshot.airRecirculation,
                // HVAC_DUAL_ON couples the zones; only AdaptService's own "dual" above is its inverse.
                zonesSynced = snapshot.dualZoneOn,
                driverTarget = sanitizeTempC(snapshot.driverTempC),
                passengerTarget = sanitizeTempC(snapshot.passengerTempC),
                fanLevel = snapshot.frontFanSpeed?.let { zeekrFanToCarPlay(it) },
                fanAuto = snapshot.frontFanSpeed?.let { it in VEHICLE_AUTO_FAN },
                driverSeatHeating = snapshot.seatHeatDriver?.let { zeekrSeatHeatingToCarPlay(it) },
                passengerSeatHeating = snapshot.seatHeatPassenger?.let { zeekrSeatHeatingToCarPlay(it) },
            )
            return reading.takeIf { hasAnyField(it) }
        }

        /** Merge primary (binder) over fallback (CarManager reader). Returns `null` if all fields are null. */
        internal fun mergeReadings(
            primary: CarClimateReading,
            fallback: CarClimateReading,
        ): CarClimateReading? {
            val merged = CarClimateReading(
                hvacOn = primary.hvacOn ?: fallback.hvacOn,
                compressorOn = primary.compressorOn ?: fallback.compressorOn,
                maxAcOn = primary.maxAcOn ?: fallback.maxAcOn,
                maxDefrostOn = primary.maxDefrostOn ?: fallback.maxDefrostOn,
                autoClimateOn = primary.autoClimateOn ?: fallback.autoClimateOn,
                recirculationOn = primary.recirculationOn ?: fallback.recirculationOn,
                zonesSynced = primary.zonesSynced ?: fallback.zonesSynced,
                driverTarget = primary.driverTarget ?: fallback.driverTarget,
                passengerTarget = primary.passengerTarget ?: fallback.passengerTarget,
                cabinCelsius = primary.cabinCelsius ?: fallback.cabinCelsius,
                // With the fan on automatic, the other source's level is from another moment.
                fanLevel = primary.fanLevel ?: fallback.fanLevel.takeIf { primary.fanAuto != true },
                fanAuto = primary.fanAuto ?: fallback.fanAuto,
                driverSeatHeating = primary.driverSeatHeating ?: fallback.driverSeatHeating,
                passengerSeatHeating = primary.passengerSeatHeating ?: fallback.passengerSeatHeating,
            )
            return merged.takeIf { hasAnyField(it) }
        }

        internal fun hasClimateField(reading: CarClimateReading): Boolean =
            reading.hvacOn != null ||
                reading.compressorOn != null ||
                reading.maxAcOn != null ||
                reading.maxDefrostOn != null ||
                reading.autoClimateOn != null ||
                reading.recirculationOn != null ||
                reading.zonesSynced != null ||
                reading.driverTarget != null ||
                reading.passengerTarget != null ||
                reading.cabinCelsius != null ||
                reading.fanLevel != null ||
                reading.fanAuto != null

        internal fun hasSeatHeatingField(reading: CarClimateReading): Boolean =
            reading.driverSeatHeating != null || reading.passengerSeatHeating != null

        internal fun hasAnyField(reading: CarClimateReading): Boolean =
            hasClimateField(reading) || hasSeatHeatingField(reading)

        internal fun profileFor(reading: CarClimateReading?): CarPlayVehicleProfile =
            if (reading == null) {
                CarPlayVehicleProfile.NONE
            } else {
                CarPlayVehicleProfile(
                    climate = hasClimateField(reading),
                    seatHeating = hasSeatHeatingField(reading),
                    radio = false,
                )
            }

        internal fun countFields(reading: CarClimateReading?): Int {
            if (reading == null) return 0
            var count = 0
            if (reading.hvacOn != null) count++
            if (reading.compressorOn != null) count++
            if (reading.maxAcOn != null) count++
            if (reading.maxDefrostOn != null) count++
            if (reading.autoClimateOn != null) count++
            if (reading.recirculationOn != null) count++
            if (reading.zonesSynced != null) count++
            if (reading.driverTarget != null) count++
            if (reading.passengerTarget != null) count++
            if (reading.cabinCelsius != null) count++
            if (reading.fanLevel != null) count++
            if (reading.driverSeatHeating != null) count++
            if (reading.passengerSeatHeating != null) count++
            return count
        }
    }
}

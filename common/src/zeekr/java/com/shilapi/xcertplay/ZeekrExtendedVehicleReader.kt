// From yehn00/ZeePlay.
package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import kotlin.math.roundToInt

/**
 * Read-only extended vehicle reader for Zeekr 8295 using public reflected managers:
 * - `Car.getCarManager("sensor")` for odometer, outside temperature, and real TPMS tyre pressure/temp
 * - `Car.getCarManager("setting_zeekr")` for charging power / AC & DC plug state
 *
 * Zero third-party SDK dependencies; never accesses `cabin`, standard `property` (fake 200 kPa tyres),
 * `car_device` / `INFO_VIN`, or any `0x2xxxxxxx` property ID.
 *
 * Safe to call [start], [poll], [latest], and [stop] without throwing. Call [poll] on a background
 * worker thread; [latest] returns the cached snapshot without IPC.
 */
internal class ZeekrExtendedVehicleReader(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val lock = Any()

    @Volatile private var started = false
    @Volatile private var generation = 0L
    @Volatile private var serviceConnected = false
    @Volatile private var carObj: Any? = null
    @Volatile private var sensorMgr: Any? = null
    @Volatile private var sensorListener: Any? = null
    @Volatile private var registeredSensorIds: Set<Int> = emptySet()
    @Volatile private var settingMgr: Any? = null
    @Volatile private var supportedSensors: Set<Int> = emptySet()
    @Volatile private var managersInitialized = false
    @Volatile private var latestReading: ExtendedReading? = null

    /** Latest validated read-only extended values; null / emptyList means unread or implausible. */
    data class ExtendedReading(
        val odometerKm: Double? = null,
        val charging: Boolean? = null,
        val batteryEnergyKwh: Double? = null,
        val tyrePressureKpa: List<Int?> = emptyList(),
        val tyreTemperatureC: List<Int?> = emptyList(),
        val outsideTemperatureC: Double? = null,
        val cabinTemperatureC: Double? = null,
    )

    private fun makeConnection(activeGen: Long) = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!started || generation != activeGen) return
            // Defer manager lookup/IPC to poll() on the caller's background worker.
            serviceConnected = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (generation != activeGen) return
            serviceConnected = false
            clearManagers()
            latestReading = null
        }

        override fun onBindingDied(name: ComponentName?) {
            if (generation != activeGen) return
            serviceConnected = false
            clearManagers()
            latestReading = null
        }
    }

    /** Begins connecting to `android.car.Car`. Safe to call repeatedly; never throws. */
    fun start(): Boolean = synchronized(lock) {
        if (started && carObj != null) return true
        val activeGen = ++generation
        started = true
        serviceConnected = false
        clearManagers()
        latestReading = null
        return try {
            val created = createCarThreeTier(appContext, makeConnection(activeGen)) { _, ready ->
                if (generation != activeGen) return@createCarThreeTier
                serviceConnected = ready
                if (!ready) {
                    clearManagers()
                    latestReading = null
                }
            } ?: run {
                started = false
                return false
            }
            carObj = created.car
            serviceConnected = connectCarIfNeeded(created)
            true
        } catch (tr: Throwable) {
            Log.w(TAG, "Extended reader failed to start (${tr.javaClass.simpleName})")
            carObj = null
            started = false
            serviceConnected = false
            false
        }
    }

    /**
     * Polls `sensor`, and `setting_zeekr` for the latest validated reading.
     * Must be called on a background thread. Updates [latest] and never throws.
     */
    fun poll(): ExtendedReading? {
        if (!started) return null
        val car = carObj ?: return null
        val activeGen = generation
        return try {
            if (!ensureManagers(car, activeGen)) {
                latestReading = null
                return null
            }
            if (sensorMgr == null && settingMgr == null) {
                latestReading = null
                return null
            }

            val odometerKm = sanitizeOdometerKm(readSensorInt(SENSOR_ODOMETER)?.toDouble())
            val outsideTempC = sanitizeOutsideTemperatureC(readSensorFloat(SENSOR_AMBIENT_TEMP))
            val cabinTempC = sanitizeOutsideTemperatureC(readSensorFloat(SENSOR_CABIN_TEMP))
            val tyrePressures = sanitizeTyrePressuresKpa(
                listOf(
                    readSensorFloat(SENSOR_TYRE_PRESSURE_FL),
                    readSensorFloat(SENSOR_TYRE_PRESSURE_FR),
                    readSensorFloat(SENSOR_TYRE_PRESSURE_RL),
                    readSensorFloat(SENSOR_TYRE_PRESSURE_RR),
                ),
            )
            val tyreTemps = sanitizeTyreTemperaturesC(
                listOf(
                    readSensorInt(SENSOR_TYRE_TEMP_FL),
                    readSensorInt(SENSOR_TYRE_TEMP_FR),
                    readSensorInt(SENSOR_TYRE_TEMP_RL),
                    readSensorInt(SENSOR_TYRE_TEMP_RR),
                ),
            )

            val chargingPowerKw = readZeekrPropNumber(settingMgr, SETTING_CHARGING_POWER_KW)
            val acPlugState = readZeekrPropInt(settingMgr, SETTING_PLUG_STATE_AC)
            val dcPlugState = readZeekrPropInt(settingMgr, SETTING_PLUG_STATE_DC)
            val charging = deriveCharging(chargingPowerKw, acPlugState, dcPlugState)

            // setting_zeekr does not expose a verified remaining-energy kWh property;
            // never fabricate kWh from fluctuating HV bus voltage * Ah.
            val batteryEnergyKwh: Double? = null

            val reading = ExtendedReading(
                odometerKm = odometerKm,
                charging = charging,
                batteryEnergyKwh = batteryEnergyKwh,
                tyrePressureKpa = tyrePressures,
                tyreTemperatureC = tyreTemps,
                outsideTemperatureC = outsideTempC,
                cabinTemperatureC = cabinTempC,
            )
            if (started && generation == activeGen) {
                latestReading = reading
                reading
            } else {
                null
            }
        } catch (tr: Throwable) {
            Log.w(TAG, "Extended reader poll failed (${tr.javaClass.simpleName})")
            latestReading = null
            null
        }
    }

    /** Returns the latest cached reading without performing IPC. */
    fun latest(): ExtendedReading? = latestReading

    /** Disconnects from `android.car.Car`, clears managers and cached state. Never throws. */
    fun stop() {
        val (car, mgr, listener, ids) = synchronized(lock) {
            started = false
            generation++
            serviceConnected = false
            latestReading = null
            val cleanup = StopCleanup(carObj, sensorMgr, sensorListener, registeredSensorIds)
            clearManagers()
            carObj = null
            cleanup
        }
        if (mgr != null && listener != null) {
            unregisterSensorListener(mgr, listener, ids)
        }
        if (car != null) {
            try {
                car.javaClass.getMethod("disconnect").invoke(car)
            } catch (_: Throwable) {
                // Best-effort cleanup.
            }
        }
    }

    private data class StopCleanup(
        val car: Any?,
        val mgr: Any?,
        val listener: Any?,
        val ids: Set<Int>,
    )

    private fun clearManagers() {
        sensorMgr = null
        sensorListener = null
        registeredSensorIds = emptySet()
        settingMgr = null
        supportedSensors = emptySet()
        managersInitialized = false
    }

    private fun ensureManagers(car: Any, activeGen: Long): Boolean {
        if (managersInitialized && generation == activeGen) return true
        val connected = serviceConnected || try {
            car.javaClass.getMethod("isConnected").invoke(car) == true
        } catch (_: Throwable) {
            false
        }
        if (!connected || !started || generation != activeGen) return false
        return synchronized(lock) {
            if (!started || generation != activeGen) return@synchronized false
            if (managersInitialized) return@synchronized true
            fun getMgr(name: String): Any? = try {
                car.javaClass.getMethod("getCarManager", String::class.java).invoke(car, name)
            } catch (_: Throwable) {
                null
            }
            val sensor = getMgr("sensor")
            val setting = getMgr("setting_zeekr")
            val supported = try {
                (sensor?.javaClass?.getMethod("getSupportedSensors")?.invoke(sensor) as? IntArray)?.toSet().orEmpty()
            } catch (_: Throwable) {
                emptySet()
            }
            val (listener, accepted) = if (sensor != null) {
                registerSensorListeners(sensor, supported, SUBSCRIBED_SENSORS, SENSOR_RATE_NORMAL)
            } else {
                null to emptySet()
            }
            sensorMgr = sensor
            sensorListener = listener
            registeredSensorIds = accepted
            settingMgr = setting
            supportedSensors = supported
            managersInitialized = true
            Log.i(
                TAG,
                "Extended managers ready: sensors=${supported.size} subscribed=${accepted.size} setting=${setting != null}",
            )
            true
        }
    }

    private fun readSensorEvent(id: Int): Any? {
        val mgr = sensorMgr ?: return null
        if (id !in supportedSensors) return null
        return try {
            val ev = mgr.javaClass.getMethod("getLatestSensorEvent", Int::class.javaPrimitiveType)
                .invoke(mgr, id) ?: return null
            val avail = (ev.javaClass.getField("availability").get(ev) as? Number)?.toInt() ?: return null
            // Zeekr 8295 vendor sensors (0x6000xxxx) legitimately report 0, -1, or 1;
            // standard sensors (0x11xxxxxx) allow 0 or -1.
            val isVendor = (id and VENDOR_SENSOR_MASK) == VENDOR_SENSOR_PREFIX
            val allowed = if (isVendor) (avail == 0 || avail == -1 || avail == 1) else (avail == 0 || avail == -1)
            if (allowed) ev else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun readSensorFloat(id: Int): Double? {
        val ev = readSensorEvent(id) ?: return null
        return try {
            val arr = ev.javaClass.getField("floatValues").get(ev) as? FloatArray
            arr?.firstOrNull()?.takeIf { it.isFinite() }?.toString()?.toDoubleOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun readSensorInt(id: Int): Int? {
        val ev = readSensorEvent(id) ?: return null
        return try {
            val arr = ev.javaClass.getField("intValues").get(ev) as? IntArray
            arr?.firstOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    private fun readZeekrPropNumber(mgr: Any?, propId: Int, area: Int = 0): Double? {
        if (mgr == null) return null
        val f = readZeekrPropRaw(mgr, java.lang.Float::class.java, propId, area) as? Number
        if (f != null) return f.toDouble().takeIf { it.isFinite() }
        val i = readZeekrPropRaw(mgr, java.lang.Integer::class.java, propId, area) as? Number
        if (i != null) return i.toDouble().takeIf { it.isFinite() }
        return null
    }

    private fun readZeekrPropInt(mgr: Any?, propId: Int, area: Int = 0): Int? {
        if (mgr == null) return null
        return (readZeekrPropRaw(mgr, java.lang.Integer::class.java, propId, area) as? Number)?.toInt()
    }

    private fun readZeekrPropRaw(mgr: Any, type: Class<*>, propId: Int, area: Int): Any? {
        val getProp = try {
            mgr.javaClass.getMethod(
                "getProperty",
                Class::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
        } catch (_: NoSuchMethodException) {
            return readZeekrPropTypedFallback(mgr, type, propId, area)
        } catch (_: Throwable) {
            return null
        }
        return try {
            val obj = getProp.invoke(mgr, type, propId, area)
            if (obj != null && obj.javaClass.name.endsWith("CarPropertyValue")) {
                val status = (obj.javaClass.getMethod("getStatus").invoke(obj) as? Number)?.toInt()
                if (status != 0 && status != -1) return null
                obj.javaClass.getMethod("getValue").invoke(obj)
            } else {
                obj
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readZeekrPropTypedFallback(mgr: Any, type: Class<*>, propId: Int, area: Int): Any? = try {
        val name = when (type) {
            java.lang.Float::class.java -> "getFloatProperty"
            java.lang.Integer::class.java -> "getIntProperty"
            java.lang.Boolean::class.java -> "getBooleanProperty"
            else -> return null
        }
        mgr.javaClass.getMethod(name, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(mgr, propId, area)
    } catch (_: Throwable) {
        null
    }

    companion object {
        private const val TAG = "DiPlay-ZeekrExtended"

        private const val VENDOR_SENSOR_MASK = 0xFF000000.toInt()
        private const val VENDOR_SENSOR_PREFIX = 0x60000000

        // CarSensorManager IDs
        internal const val SENSOR_ODOMETER = 0x11600204
        internal const val SENSOR_AMBIENT_TEMP = 0x60000003
        internal const val SENSOR_CABIN_TEMP = 0x60000005
        internal const val SENSOR_TYRE_PRESSURE_FL = 0x60000017
        internal const val SENSOR_TYRE_PRESSURE_FR = 0x60000018
        internal const val SENSOR_TYRE_PRESSURE_RL = 0x60000019
        internal const val SENSOR_TYRE_PRESSURE_RR = 0x6000001A
        internal const val SENSOR_TYRE_TEMP_FL = 0x6000001B
        internal const val SENSOR_TYRE_TEMP_FR = 0x6000001C
        internal const val SENSOR_TYRE_TEMP_RL = 0x6000001D
        internal const val SENSOR_TYRE_TEMP_RR = 0x6000001E

        private val SUBSCRIBED_SENSORS = listOf(
            SENSOR_ODOMETER,
            SENSOR_AMBIENT_TEMP,
            SENSOR_CABIN_TEMP,
            SENSOR_TYRE_PRESSURE_FL,
            SENSOR_TYRE_PRESSURE_FR,
            SENSOR_TYRE_PRESSURE_RL,
            SENSOR_TYRE_PRESSURE_RR,
            SENSOR_TYRE_TEMP_FL,
            SENSOR_TYRE_TEMP_FR,
            SENSOR_TYRE_TEMP_RL,
            SENSOR_TYRE_TEMP_RR,
        )

        // setting_zeekr IDs (charging)
        internal const val SETTING_PLUG_STATE_AC = 0x00006006
        internal const val SETTING_PLUG_STATE_DC = 0x00006007
        internal const val SETTING_CHARGING_POWER_KW = 0x00006175

        private const val TYRE_PRESSURE_SLEEP_SENTINEL = -2.0
        private const val TYRE_PRESSURE_MIN_BAR = 0.5
        private const val TYRE_PRESSURE_MAX_BAR = 10.0
        private const val TYRE_PRESSURE_MIN_KPA = 50.0
        private const val TYRE_PRESSURE_MAX_KPA = 500.0
        private const val TYRE_TEMP_MIN_C = -50
        private const val TYRE_TEMP_MAX_C = 150
        private const val ODOMETER_MAX_KM = 2_000_000.0
        private const val OUTSIDE_TEMP_MIN_C = -80.0
        private const val OUTSIDE_TEMP_MAX_C = 80.0
        private const val BATTERY_ENERGY_MAX_KWH = 500.0
        private const val CHARGING_POWER_THRESHOLD_KW = 0.1
        private const val CHARGING_POWER_MAX_KW = 1_000.0

        internal fun sanitizeOdometerKm(value: Double?): Double? =
            value?.takeIf { it.isFinite() && it in 0.0..ODOMETER_MAX_KM }

        internal fun sanitizeOutsideTemperatureC(value: Double?): Double? =
            value?.takeIf { it.isFinite() && it in OUTSIDE_TEMP_MIN_C..OUTSIDE_TEMP_MAX_C }

        internal fun sanitizeBatteryEnergyKwh(value: Double?): Double? =
            value?.takeIf { it.isFinite() && it in 0.0..BATTERY_ENERGY_MAX_KWH }

        internal fun sanitizeTyrePressureKpa(value: Double?): Int? {
            if (value == null || !value.isFinite() || value == TYRE_PRESSURE_SLEEP_SENTINEL) return null
            val kpa = if (value in TYRE_PRESSURE_MIN_BAR..TYRE_PRESSURE_MAX_BAR) value * 100.0 else value
            return kpa.takeIf { it in TYRE_PRESSURE_MIN_KPA..TYRE_PRESSURE_MAX_KPA }?.roundToInt()
        }

        internal fun sanitizeTyrePressuresKpa(raw: List<Double?>): List<Int?> {
            if (raw.isEmpty()) return emptyList()
            val cleaned = List(4) { idx -> sanitizeTyrePressureKpa(raw.getOrNull(idx)) }
            return if (cleaned.any { it != null }) cleaned else emptyList()
        }

        internal fun sanitizeTyrePressureInts(raw: List<Int?>): List<Int?> {
            if (raw.isEmpty()) return emptyList()
            val cleaned = List(4) { idx ->
                raw.getOrNull(idx)?.takeIf {
                    it != TYRE_PRESSURE_SLEEP_SENTINEL.toInt() && it.toDouble() in TYRE_PRESSURE_MIN_KPA..TYRE_PRESSURE_MAX_KPA
                }
            }
            return if (cleaned.any { it != null }) cleaned else emptyList()
        }

        internal fun sanitizeTyreTemperatureC(value: Int?): Int? =
            value?.takeIf { it in TYRE_TEMP_MIN_C..TYRE_TEMP_MAX_C }

        internal fun sanitizeTyreTemperaturesC(raw: List<Int?>): List<Int?> {
            if (raw.isEmpty()) return emptyList()
            val cleaned = List(4) { idx -> sanitizeTyreTemperatureC(raw.getOrNull(idx)) }
            return if (cleaned.any { it != null }) cleaned else emptyList()
        }

        internal fun deriveCharging(powerKw: Double?, acPlugState: Int?, dcPlugState: Int?): Boolean? {
            if (powerKw != null && powerKw.isFinite() && powerKw > CHARGING_POWER_THRESHOLD_KW && powerKw < CHARGING_POWER_MAX_KW) {
                return true
            }
            if (acPlugState == 3 || dcPlugState == 3) return true
            if (powerKw != null && powerKw.isFinite() && powerKw in 0.0..CHARGING_POWER_THRESHOLD_KW) return false
            if (acPlugState in 0..2 || dcPlugState in 0..2) return false
            return null
        }
    }
}

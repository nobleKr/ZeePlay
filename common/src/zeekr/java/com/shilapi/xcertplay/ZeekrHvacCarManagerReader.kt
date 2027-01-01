// From yehn00/ZeePlay.
package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log

/**
 * Minimal read-only HVAC reader surface implemented by [ZeekrHvacCarManagerReader], extracted so
 * [ZeekrClimateBridge] can be unit-tested without `android.car.Car`.
 */
internal interface ZeekrHvacReaderOps {
    var onConnectionChanged: ((Boolean) -> Unit)?
    fun connect(): Boolean
    fun disconnect()
    fun readSnapshot(): ZeekrHvacCarManagerReader.HvacSnapshot?
}

/**
 * Read-only fallback HVAC reader using reflective access to `android.car.Car.getCarManager("hvac")`.
 *
 * Handles Zeekr 8295 `status == -1` valid payloads, multi-zone area IDs, and seat massage coupling.
 * Call [connect] and [readSnapshot] off the main thread.
 */
internal class ZeekrHvacCarManagerReader(context: Context) : ZeekrHvacReaderOps {
    private val appContext = context.applicationContext ?: context
    @Volatile private var carObj: Any? = null
    @Volatile private var hvacMgr: Any? = null
    @Volatile private var targets: List<PropTarget> = emptyList()

    override var onConnectionChanged: ((Boolean) -> Unit)? = null

    data class PropTarget(
        val id: Int,
        val area: Int,
        val type: Class<*>?,
        val key: String,
    )

    data class HvacSnapshot(
        val powerOn: Boolean? = null,
        val acOn: Boolean? = null,
        val maxAcOn: Boolean? = null,
        val autoMode: Boolean? = null,
        val dualZoneOn: Boolean? = null,
        val airRecirculation: Boolean? = null,
        val autoRecircOn: Boolean? = null,
        val driverTempC: Double? = null,
        val passengerTempC: Double? = null,
        val rearLeftTempC: Double? = null,
        val frontFanSpeed: Int? = null,
        val rearFanSpeed: Int? = null,
        val seatHeatDriver: Int? = null,
        val seatHeatPassenger: Int? = null,
        val seatHeatRl: Int? = null,
        val seatHeatRr: Int? = null,
        val seatVentDriver: Int? = null,
        val seatVentPassenger: Int? = null,
        val seatVentRl: Int? = null,
        val seatVentRr: Int? = null,
        val seatMassageDriverOn: Boolean? = null,
        val seatMassageDriverLevel: Int? = null,
        val steeringWheelHeat: Int? = null,
        val ecoMode: Boolean? = null,
        val windowDefrosterOn: Boolean? = null,
        val maxDefrosterOn: Boolean? = null,
        val mirrorDefrosterOn: Boolean? = null,
        val fragranceLevel: Int? = null,
        val autoIonOn: Boolean? = null,
        val rawByKeyArea: Map<String, Any?> = emptyMap(),
    )

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val discovered = discoverHvacTargets()
            onConnectionChanged?.invoke(discovered)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            hvacMgr = null
            targets = emptyList()
            onConnectionChanged?.invoke(false)
        }
    }

    /** Connect to `android.car.Car` and discover exposed read-only HVAC properties. */
    override fun connect(): Boolean {
        return try {
            val carCls = Class.forName("android.car.Car")
            val car = try {
                carCls.getMethod("createCar", Context::class.java, ServiceConnection::class.java)
                    .invoke(null, appContext, connection)
            } catch (_: NoSuchMethodException) {
                carCls.getMethod("createCar", Context::class.java).invoke(null, appContext)
            } ?: return false
            carObj = car

            val isConnected = try {
                carCls.getMethod("isConnected").invoke(car) == true
            } catch (_: NoSuchMethodException) {
                false
            }
            if (isConnected) {
                val discovered = discoverHvacTargets()
                onConnectionChanged?.invoke(discovered)
            } else {
                try {
                    carCls.getMethod("connect").invoke(car)
                } catch (_: NoSuchMethodException) {
                    // Firmware without explicit connect() notifies ServiceConnection asynchronously.
                }
            }
            true
        } catch (tr: Throwable) {
            Log.w(TAG, "Car service connect failed: ${tr.javaClass.simpleName}: ${tr.message}")
            false
        }
    }

    /** Disconnect from `android.car.Car` and release cached references. */
    override fun disconnect() {
        val car = carObj
        carObj = null
        hvacMgr = null
        targets = emptyList()
        if (car != null) {
            try {
                car.javaClass.getMethod("disconnect").invoke(car)
            } catch (_: Throwable) {
            }
        }
    }

    private fun discoverHvacTargets(): Boolean {
        val car = carObj ?: return false
        return try {
            val mgr = car.javaClass.getMethod("getCarManager", String::class.java).invoke(car, "hvac") ?: return false
            val rawList = mgr.javaClass.getMethod("getPropertyList").invoke(mgr) as? Iterable<*> ?: emptyList<Any>()
            val discovered = mutableListOf<PropTarget>()
            val seen = mutableSetOf<Int>()

            for (cfg in rawList) {
                if (cfg == null) continue
                val id = (cfg.javaClass.getMethod("getPropertyId").invoke(cfg) as? Number)?.toInt() ?: continue
                val key = PRIORITY_HVAC_IDS[id] ?: continue
                if (!seen.add(id)) continue

                val access = (cfg.javaClass.getMethod("getAccess").invoke(cfg) as? Number)?.toInt()
                if (access != null && (access and 1) == 0) continue

                val type = cfg.javaClass.getMethod("getPropertyType").invoke(cfg) as? Class<*>
                val allAreas = (cfg.javaClass.getMethod("getAreaIds").invoke(cfg) as? IntArray)
                    ?.take(8)
                    ?.ifEmpty { listOf(0) }
                    ?: listOf(0)
                // Power and automatic mode have a value for each row: CarPlay shows the front one.
                val areas = if (id in MULTI_AREA_IDS) allAreas
                    else listOf(allAreas.firstOrNull { it == AREA_ROW1_ALL } ?: allAreas.first())
                for (area in areas) {
                    discovered += PropTarget(id = id, area = area, type = type, key = key)
                }
            }
            hvacMgr = mgr
            targets = discovered
            Log.i(TAG, "Discovered ${discovered.size} readable HVAC property targets")
            discovered.isNotEmpty()
        } catch (tr: Throwable) {
            Log.w(TAG, "HVAC manager property discovery failed: ${tr.javaClass.simpleName}: ${tr.message}")
            false
        }
    }

    /** Read a snapshot of all discovered HVAC properties. Returns null when disconnected or empty. */
    override fun readSnapshot(): HvacSnapshot? {
        val mgr = hvacMgr ?: return null
        val snapshotTargets = targets
        if (snapshotTargets.isEmpty()) return null

        val raw = linkedMapOf<String, Any?>()
        val values = linkedMapOf<Pair<Int, Int>, Any?>()
        for (target in snapshotTargets) {
            val v = readSingleProperty(mgr, target)
            if (v != null) {
                values[target.id to target.area] = v
                raw["${target.key}@${target.area}"] = v
            }
        }
        if (values.isEmpty()) return null

        fun firstVal(id: Int): Any? = values.entries.firstOrNull { it.key.first == id }?.value
        fun areaVal(id: Int, area: Int): Any? = values[id to area]
        fun asBool(v: Any?): Boolean? = when (v) {
            is Boolean -> v
            is Number -> when (v.toInt()) {
                0 -> false
                1 -> true
                else -> if (v.toInt() > 0) true else null
            }
            else -> null
        }
        fun asInt(v: Any?): Int? = (v as? Number)?.toInt()
        fun asTemp(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 10.0..35.0 }

        val massageOn = asBool(areaVal(0x00005009, AREA_DRIVER))
        val massageLevelRaw = asInt(areaVal(0x00005008, AREA_DRIVER))
        val massageLevel = if (massageOn == false) 0 else massageLevelRaw

        return HvacSnapshot(
            powerOn = asBool(firstVal(0x15200510)),
            acOn = asBool(firstVal(0x15200505)),
            maxAcOn = asBool(firstVal(0x15200506)),
            autoMode = asBool(firstVal(0x1520050A)),
            dualZoneOn = asBool(firstVal(0x15200509)),
            airRecirculation = asBool(firstVal(0x15200508)),
            autoRecircOn = asBool(firstVal(0x15200512)),
            driverTempC = asTemp(areaVal(0x15600503, AREA_DRIVER)),
            passengerTempC = asTemp(areaVal(0x15600503, AREA_PASSENGER)),
            rearLeftTempC = asTemp(areaVal(0x15600503, AREA_REAR_LEFT)),
            frontFanSpeed = asInt(areaVal(0x15400500, AREA_ROW1_ALL)),
            rearFanSpeed = asInt(areaVal(0x15400500, AREA_ROW2_ALL)),
            seatHeatDriver = asInt(areaVal(0x1540050B, AREA_DRIVER)),
            seatHeatPassenger = asInt(areaVal(0x1540050B, AREA_PASSENGER)),
            seatHeatRl = asInt(areaVal(0x1540050B, AREA_REAR_LEFT)),
            seatHeatRr = asInt(areaVal(0x1540050B, AREA_REAR_RIGHT)),
            seatVentDriver = asInt(areaVal(0x00004010, AREA_DRIVER)),
            seatVentPassenger = asInt(areaVal(0x00004010, AREA_PASSENGER)),
            seatVentRl = asInt(areaVal(0x00004010, AREA_REAR_LEFT)),
            seatVentRr = asInt(areaVal(0x00004010, AREA_REAR_RIGHT)),
            seatMassageDriverOn = massageOn ?: massageLevelRaw?.let { it > 0 },
            seatMassageDriverLevel = massageLevel,
            steeringWheelHeat = asInt(firstVal(0x00004020)),
            ecoMode = asBool(firstVal(0x00004015)),
            windowDefrosterOn = asBool(firstVal(0x13200504)),
            maxDefrosterOn = asBool(firstVal(0x0000401E)),
            mirrorDefrosterOn = asBool(firstVal(0x0000401F)),
            fragranceLevel = asInt(firstVal(0x0000500A)),
            autoIonOn = asBool(firstVal(0x0000500F)),
            rawByKeyArea = raw,
        )
    }

    private fun readSingleProperty(mgr: Any, target: PropTarget): Any? {
        return try {
            val type = target.type
            if (type != null) {
                try {
                    val propObj = mgr.javaClass
                        .getMethod("getProperty", Class::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        .invoke(mgr, type, target.id, target.area)
                    if (propObj != null && propObj.javaClass.name.endsWith("CarPropertyValue")) {
                        val returnedId = (propObj.javaClass.getMethod("getPropertyId").invoke(propObj) as? Number)?.toInt()
                        val returnedArea = (propObj.javaClass.getMethod("getAreaId").invoke(propObj) as? Number)?.toInt()
                        if (returnedId != target.id || returnedArea != target.area) return null
                        val status = (propObj.javaClass.getMethod("getStatus").invoke(propObj) as? Number)?.toInt()
                        // Zeekr 8295 carries valid values under both status == 0 and status == -1.
                        if (status != 0 && status != -1) return null
                        return propObj.javaClass.getMethod("getValue").invoke(propObj)
                    }
                    return propObj
                } catch (_: NoSuchMethodException) {
                    // Fall back to primitive getters.
                }
            }
            when (type) {
                java.lang.Boolean::class.java, Boolean::class.javaPrimitiveType ->
                    mgr.javaClass.getMethod("getBooleanProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        .invoke(mgr, target.id, target.area)
                java.lang.Integer::class.java, Int::class.javaPrimitiveType ->
                    mgr.javaClass.getMethod("getIntProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        .invoke(mgr, target.id, target.area)
                java.lang.Float::class.java, Float::class.javaPrimitiveType ->
                    mgr.javaClass.getMethod("getFloatProperty", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        .invoke(mgr, target.id, target.area)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val TAG = "ZeekrHvacCarManager"

        const val AREA_DRIVER = 1
        const val AREA_PASSENGER = 4
        const val AREA_ROW1_ALL = 8
        const val AREA_REAR_LEFT = 16
        const val AREA_REAR_RIGHT = 64
        const val AREA_ROW2_ALL = 128

        private val MULTI_AREA_IDS = setOf(
            0x15600503, // Target temperature
            0x15400500, // Fan speed
            0x1540050B, // Seat heating
            0x00004010, // Seat ventilation
            0x00005008, // Seat massage level
            0x00005009, // Seat massage switch
        )

        private val PRIORITY_HVAC_IDS = linkedMapOf(
            0x15200510 to "hvac_power_on",
            0x15200505 to "hvac_ac_on",
            0x15200506 to "hvac_max_ac_on",
            0x15200509 to "hvac_dual_zone_on",
            0x1520050A to "hvac_auto_mode",
            0x15200512 to "hvac_auto_recirc_on",
            0x15600503 to "hvac_temp_setpoint_c",
            0x15400500 to "hvac_fan_speed",
            0x1540050B to "hvac_seat_heating_level",
            0x00004010 to "hvac_seat_ventilation_level",
            0x00004020 to "hvac_steering_wheel_heat",
            0x00005008 to "hvac_seat_massage_level",
            0x00005009 to "hvac_seat_massage_on",
            0x15200508 to "hvac_air_recirculation",
            0x00004015 to "hvac_eco_mode",
            0x0000401E to "hvac_max_defroster_on",
            0x0000401F to "hvac_mirror_defroster_on",
            0x00004023 to "hvac_auto_dehumidification_on",
            0x00005002 to "hvac_overheat_protection",
            0x0000500A to "hvac_fragrance_level",
            0x0000500B to "hvac_co2_switch_on",
            0x0000500F to "hvac_auto_ion_on",
            0x0000501A to "hvac_fragrance_slot",
            0x0000501B to "hvac_fragrance_type",
            0x0000550D to "hvac_biochemical_mode",
            0x13200504 to "hvac_window_defroster_on",
        )
    }
}

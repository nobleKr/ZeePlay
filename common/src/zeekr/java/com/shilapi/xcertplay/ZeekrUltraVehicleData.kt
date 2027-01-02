// From yehn00/ZeePlay.
package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.CarPlayVehicleState
import com.shilapi.xcertplay.airplay.UltraVehicleDataSource
import com.shilapi.xcertplay.airplay.UltraVehicleDeclaration
import com.shilapi.xcertplay.transport.VehicleGear
import java.util.EnumSet

/**
 * CarPlay Ultra experiment: the Zeekr's read-only vehicle data for the vehicle-state
 * declaration, mapped onto [CarPlayVehicleState] by [ZeekrUltraVehicleDataSource].
 * Nothing here writes to the car.
 *
 * Core fields come from [ZeekrVehicleData]'s CarSensor connection (speed 291504647 km/h,
 * gear 289408000 0=P/1=R/2=N/3=D, battery 1610612780 %, range 1610612745 km — see
 * [ZeekrVehicleState]). Optional extended fields (odometer, tyres, charging, battery
 * energy, outside temperature) come from [ZeekrExtendedVehicleReader] when wired.
 * There is no sample/test reading in this file on purpose: a field the car has not given
 * is null, is not declared, and must never be filled with invented values.
 */
internal enum class ZeekrUltraVehicleField {
    /** State of charge, percent. Maps to the Ultra fuel/charge gauge (car is electric). */
    BATTERY_PERCENT,

    /** Remaining range, km, as reported by the car. */
    RANGE_KM,

    /** Vehicle speed, km/h. */
    SPEED_KMH,

    /** Selected gear (P/R/N/D). */
    GEAR,

    /** Total odometer reading, km. */
    ODOMETER_KM,

    /** Tyre pressure (FL, FR, RL, RR) in kPa, with optional per-wheel temperatures in °C. */
    TYRES,

    /** Whether the vehicle is currently charging. */
    CHARGING,

    /** Remaining battery energy, kWh (only declared when a verified kWh reading exists). */
    BATTERY_ENERGY,

    /** Outside ambient temperature, °C. */
    OUTSIDE_TEMPERATURE,

    /** Doors, bonnet and tailgate, and the windows. */
    OPENINGS,
    WINDOWS,
}

/** Latest real values; null / emptyList means the car has not reported that field. */
internal data class ZeekrUltraVehicleReading(
    val batteryPercent: Double? = null,
    val rangeKm: Double? = null,
    val speedKmh: Double? = null,
    val gear: VehicleGear? = null,
    val odometerKm: Double? = null,
    val tyrePressureKpa: List<Int?> = emptyList(),
    val tyreTemperatureC: List<Int?> = emptyList(),
    val charging: Boolean? = null,
    val batteryEnergyKwh: Double? = null,
    val outsideTemperatureC: Double? = null,
    val openings: ZeekrOpeningsReader.Openings = ZeekrOpeningsReader.Openings(),
) {
    /** The fields this reading actually carries. */
    fun given(): Set<ZeekrUltraVehicleField> = EnumSet.noneOf(ZeekrUltraVehicleField::class.java).apply {
        if (batteryPercent != null) add(ZeekrUltraVehicleField.BATTERY_PERCENT)
        if (rangeKm != null) add(ZeekrUltraVehicleField.RANGE_KM)
        if (speedKmh != null) add(ZeekrUltraVehicleField.SPEED_KMH)
        if (gear != null) add(ZeekrUltraVehicleField.GEAR)
        if (odometerKm != null) add(ZeekrUltraVehicleField.ODOMETER_KM)
        if (tyrePressureKpa.any { it != null }) add(ZeekrUltraVehicleField.TYRES)
        if (charging != null) add(ZeekrUltraVehicleField.CHARGING)
        if (batteryEnergyKwh != null) add(ZeekrUltraVehicleField.BATTERY_ENERGY)
        if (outsideTemperatureC != null) add(ZeekrUltraVehicleField.OUTSIDE_TEMPERATURE)
        if (openings.doors.isNotEmpty()) add(ZeekrUltraVehicleField.OPENINGS)
        if (openings.windowsPercent.any { it != null }) add(ZeekrUltraVehicleField.WINDOWS)
    }
}

/**
 * Feeds the Ultra declaration from [ZeekrVehicleData]'s cached snapshot and optionally
 * [ZeekrExtendedVehicleReader]'s cached extended reading (no vendor RPC on the caller's
 * thread; the source's worker owns the connections).
 *
 * Declaration rule, mirroring Tarmac's CarPlayCarData: a field is declared only after this
 * head unit has actually read it at least once, so the Vehicle app never shows a gauge
 * nobody fills. Data first read during a connection is declared from the next one — the
 * session takes [declaredFields] at SETUP time, then polls [reading]. The sensor worker
 * also [observe]s / [observeExtended]s every healthy snapshot, so fields read during
 * warm-up (before any iPhone connects) are already declarable on the first connection.
 * [seenFields] is in-memory only, so the first connection after a restart may declare
 * less, never more, until warm-up has read the car again.
 */
internal class ZeekrUltraVehicleDataProvider(
    private val snapshot: () -> ZeekrVehicleSnapshot?,
    private val extended: () -> ZeekrExtendedVehicleReader.ExtendedReading? = { null },
    private val openings: () -> ZeekrOpeningsReader.Openings? = { null },
) {
    @Volatile private var seen: Set<ZeekrUltraVehicleField> = emptySet()

    /** Fields read at least once since this provider was created. */
    fun seenFields(): Set<ZeekrUltraVehicleField> = seen

    /** What the next connection may declare. Empty until the car has reported something. */
    fun declaredFields(): Set<ZeekrUltraVehicleField> = seen

    /**
     * Records the fields in one healthy [snap] as seen, without touching the sensor
     * connection. The sensor worker calls this on every poll, so warm-up reads count
     * towards the declaration even before an iPhone connects.
     */
    fun observe(snap: ZeekrVehicleSnapshot?) {
        if (snap == null) return
        val given = ZeekrUltraVehicleReading(
            batteryPercent = snap.batteryPercent,
            rangeKm = snap.rangeKm?.toDouble(),
            speedKmh = snap.speedKmh,
            gear = snap.gear,
        ).given()
        recordSeen(given)
    }

    /**
     * Records validated fields from one [ext] reading as seen, without performing IPC.
     * Unplausible values (e.g. -2 kPa sleep sentinel) are dropped before recording.
     */
    fun observeExtended(ext: ZeekrExtendedVehicleReader.ExtendedReading?) {
        if (ext == null) return
        val given = sanitizeExtended(ext).given()
        recordSeen(given)
    }

    fun observeOpenings(openings: ZeekrOpeningsReader.Openings?) {
        if (openings != null) recordSeen(ZeekrUltraVehicleReading(openings = openings).given())
    }

    /**
     * The latest reading, or null while neither source has a healthy reading. Records
     * newly seen fields as a side effect.
     */
    fun reading(): ZeekrUltraVehicleReading? {
        val snap = snapshot()
        val ext = extended()
        val open = openings()
        if (snap == null && ext == null && open == null) return null
        val sanitizedExt = ext?.let(::sanitizeExtended)
        val combined = ZeekrUltraVehicleReading(
            batteryPercent = snap?.batteryPercent,
            rangeKm = snap?.rangeKm?.toDouble(),
            speedKmh = snap?.speedKmh,
            gear = snap?.gear,
            odometerKm = sanitizedExt?.odometerKm,
            tyrePressureKpa = sanitizedExt?.tyrePressureKpa.orEmpty(),
            tyreTemperatureC = sanitizedExt?.tyreTemperatureC.orEmpty(),
            charging = sanitizedExt?.charging,
            batteryEnergyKwh = sanitizedExt?.batteryEnergyKwh,
            outsideTemperatureC = sanitizedExt?.outsideTemperatureC,
            openings = open ?: ZeekrOpeningsReader.Openings(),
        )
        recordSeen(combined.given())
        return combined
    }

    fun diagnostic(): String = "Zeekr Ultra vehicle data declared=${declaredFields()}"

    private fun recordSeen(given: Set<ZeekrUltraVehicleField>) {
        if (given.isNotEmpty() && !seen.containsAll(given)) {
            seen = seen + given
        }
    }

    private fun sanitizeExtended(ext: ZeekrExtendedVehicleReader.ExtendedReading): ZeekrUltraVehicleReading =
        ZeekrUltraVehicleReading(
            odometerKm = ZeekrExtendedVehicleReader.sanitizeOdometerKm(ext.odometerKm),
            tyrePressureKpa = ZeekrExtendedVehicleReader.sanitizeTyrePressureInts(ext.tyrePressureKpa),
            tyreTemperatureC = ZeekrExtendedVehicleReader.sanitizeTyreTemperaturesC(ext.tyreTemperatureC),
            charging = ext.charging,
            batteryEnergyKwh = ZeekrExtendedVehicleReader.sanitizeBatteryEnergyKwh(ext.batteryEnergyKwh),
            outsideTemperatureC = ZeekrExtendedVehicleReader.sanitizeOutsideTemperatureC(ext.outsideTemperatureC),
        )
}

/**
 * [UltraVehicleDataSource] over [ZeekrUltraVehicleDataProvider]: declares only the fields
 * the car has actually reported, and maps them cleanly onto [CarPlayVehicleState.CarData]
 * and [CarPlayVehicleState.CarReading]. Speed, gear, charging, battery energy and outside
 * temperature have no LIVI accessory, so their Vehicle-app line is their whole declaration.
 */
internal class ZeekrUltraVehicleDataSource(
    private val provider: ZeekrUltraVehicleDataProvider,
    private val labels: UltraVehicleLabels,
) : UltraVehicleDataSource {
    override fun declaration(): UltraVehicleDeclaration {
        provider.reading() // poll first: a field just read may already be declared
        val fields = provider.declaredFields()
        val carData = EnumSet.noneOf(CarPlayVehicleState.CarData::class.java)
        val lines = mutableListOf<CarPlayVehicleState.SettingLine>()
        if (ZeekrUltraVehicleField.BATTERY_PERCENT in fields) {
            carData += CarPlayVehicleState.CarData.FUEL_LEVEL
            lines += line("ZeePlayBattery", labels.battery, "battery.100", CarPlayVehicleState.CarData.FUEL_LEVEL)
        }
        if (ZeekrUltraVehicleField.RANGE_KM in fields) {
            carData += CarPlayVehicleState.CarData.RANGE
            lines += line("ZeePlayRange", labels.range, "road.lanes", CarPlayVehicleState.CarData.RANGE)
        }
        if (ZeekrUltraVehicleField.SPEED_KMH in fields) {
            carData += CarPlayVehicleState.CarData.SPEED
            lines += line("ZeePlaySpeed", labels.speed, "speedometer", CarPlayVehicleState.CarData.SPEED)
        }
        if (ZeekrUltraVehicleField.GEAR in fields) {
            carData += CarPlayVehicleState.CarData.GEAR
            lines += line("ZeePlayGear", labels.gear, "car.fill", CarPlayVehicleState.CarData.GEAR)
        }
        if (ZeekrUltraVehicleField.ODOMETER_KM in fields) {
            carData += CarPlayVehicleState.CarData.ODOMETER
            lines += line("ZeePlayOdometer", labels.odometer, "gauge.with.dots.needle.33percent", CarPlayVehicleState.CarData.ODOMETER)
        }
        if (ZeekrUltraVehicleField.TYRES in fields) {
            carData += CarPlayVehicleState.CarData.TYRES
            TYRE_WHEELS.forEachIndexed { index, id ->
                lines += CarPlayVehicleState.SettingLine(
                    id = id,
                    label = labels.tyres[index],
                    symbol = "tirepressure",
                    data = CarPlayVehicleState.CarData.TYRES,
                    wheel = index,
                )
            }
        }
        if (ZeekrUltraVehicleField.CHARGING in fields) {
            carData += CarPlayVehicleState.CarData.CHARGING
            lines += CarPlayVehicleState.SettingLine(
                id = "ZeePlayCharging",
                label = labels.charging,
                symbol = "bolt.car",
                data = CarPlayVehicleState.CarData.CHARGING,
                yes = labels.yes,
                no = labels.no,
            )
        }
        if (ZeekrUltraVehicleField.BATTERY_ENERGY in fields) {
            carData += CarPlayVehicleState.CarData.BATTERY_ENERGY
            lines += line("ZeePlayBatteryEnergy", labels.batteryEnergy, "bolt.batteryblock", CarPlayVehicleState.CarData.BATTERY_ENERGY)
        }
        if (ZeekrUltraVehicleField.OUTSIDE_TEMPERATURE in fields) {
            carData += CarPlayVehicleState.CarData.OUTSIDE_TEMPERATURE
            lines += line(
                "ZeePlayOutsideTemp",
                labels.outsideTemperature,
                "thermometer.medium",
                CarPlayVehicleState.CarData.OUTSIDE_TEMPERATURE,
            )
        }
        if (ZeekrUltraVehicleField.OPENINGS in fields) {
            carData += CarPlayVehicleState.CarData.OPENINGS
            lines += CarPlayVehicleState.SettingLine("ZeePlayOpenings", labels.openings, "car.side.front.open",
                data = CarPlayVehicleState.CarData.OPENINGS, no = labels.closed, names = labels.positions + labels.hood + labels.trunk)
        }
        if (ZeekrUltraVehicleField.WINDOWS in fields) {
            carData += CarPlayVehicleState.CarData.WINDOWS
            lines += CarPlayVehicleState.SettingLine("ZeePlayWindows", labels.windows, "car.window.right",
                data = CarPlayVehicleState.CarData.WINDOWS, no = labels.closed, names = labels.positions)
        }
        return UltraVehicleDeclaration(carData, lines)
    }

    override fun reading(): CarPlayVehicleState.CarReading? = provider.reading()?.let { reading ->
        CarPlayVehicleState.CarReading(
            fuelPercent = reading.batteryPercent,
            rangeKm = reading.rangeKm,
            odometerKm = reading.odometerKm,
            tyrePressureKpa = reading.tyrePressureKpa,
            charging = reading.charging,
            batteryEnergyKwh = reading.batteryEnergyKwh,
            tyreTemperatureC = reading.tyreTemperatureC,
            outsideTemperatureC = reading.outsideTemperatureC,
            speedKmh = reading.speedKmh,
            gear = reading.gear,
            openings = reading.openings.doors,
            windowsPercent = reading.openings.windowsPercent,
        )
    }

    private fun line(id: String, label: String, symbol: String, data: CarPlayVehicleState.CarData) =
        CarPlayVehicleState.SettingLine(id, label, symbol, data = data)

    private companion object {
        val TYRE_WHEELS = listOf("ZeePlayTyreFL", "ZeePlayTyreFR", "ZeePlayTyreRL", "ZeePlayTyreRR")
    }
}

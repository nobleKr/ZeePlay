package com.shilapi.xcertplay.airplay

import kotlin.math.roundToInt

/**
 * Which vehicle-state accessories ZeePlay describes to the iPhone ([CarPlayVehicleState]). Climate, seat heating and
 * the radio are described only where the head unit reports them, so drivers never get controls that show nothing real.
 */
data class CarPlayVehicleProfile(
    val climate: Boolean,
    val seatHeating: Boolean,
    val radio: Boolean = false,
    /** What differs from car to car; CarPlay shows a control for each. */
    val equipment: Set<CarClimateEquipment> = emptySet(),
) {
    companion object {
        /** Everything ZeePlay can describe; values stay in ZeePlay. For a phone without a car, and for tests. */
        val ALL = CarPlayVehicleProfile(climate = true, seatHeating = true, radio = true,
            equipment = CarClimateEquipment.entries.toSet())

        /** Vehicle resources only. */
        val NONE = CarPlayVehicleProfile(climate = false, seatHeating = false)
    }
}

enum class CarClimateEquipment {
    DRIVER_VENTILATION, PASSENGER_VENTILATION, WHEEL_HEATING, REAR_WINDOW_HEATING,
    /** Where the air goes: the windscreen, the face, the feet. */
    AIR_DIRECTION,
    /** The rear seats' heating, one control for both, with a zone of its own. */
    REAR_SEATS,
    REAR_VENTILATION,
}

/** An outlet, or what the air is aimed at. */
enum class CarVent { UPPER, MIDDLE, LOWER }

/** One rear seat's steps, 0 to [CarPlayClimate.SEAT_HEATING_MAX]. */
data class CarSeatClimate(val heating: Int? = null, val ventilation: Int? = null)

/**
 * The car's climate as a head unit reports it, in CarPlay's terms. A null field is unknown: CarPlay keeps the
 * last value it had for it.
 */
data class CarClimateReading(
    val hvacOn: Boolean? = null,
    val compressorOn: Boolean? = null,
    val maxAcOn: Boolean? = null,
    val maxDefrostOn: Boolean? = null,
    val autoClimateOn: Boolean? = null,
    val recirculationOn: Boolean? = null,
    val zonesSynced: Boolean? = null,
    val driverTarget: CarTemperature? = null,
    val passengerTarget: CarTemperature? = null,
    val cabinCelsius: Double? = null,
    /** On CarPlay's scale, 0 to [CarPlayClimate.FAN_LEVEL_MAX]. */
    val fanLevel: Int? = null,
    /** The car chooses the fan speed itself; [fanLevel] is then its automatic strength, if the car tells it. */
    val fanAuto: Boolean? = null,
    /** On CarPlay's scale, 0 to [CarPlayClimate.SEAT_HEATING_MAX]. */
    val driverSeatHeating: Int? = null,
    val passengerSeatHeating: Int? = null,
    val driverSeatVentilation: Int? = null,
    val passengerSeatVentilation: Int? = null,
    val rearLeftSeat: CarSeatClimate = CarSeatClimate(),
    val rearRightSeat: CarSeatClimate = CarSeatClimate(),
    val rearOn: Boolean? = null,
    /** The rear row's own temperature, where the car has one. */
    val rearTarget: CarTemperature? = null,
    /** On CarPlay's scale, 0 to [CarPlayClimate.WHEEL_HEATING_MAX]. */
    val wheelHeating: Int? = null,
    val rearWindowHeating: Boolean? = null,
    val vents: Set<CarVent>? = null,
    /** The car aims the air itself. */
    val ventsAuto: Boolean? = null,
)

/** A target temperature as a car's climate panel shows it: a value, or one of the panel's ends. */
sealed class CarTemperature {
    data class Celsius(val value: Double) : CarTemperature()
    data object Low : CarTemperature()
    data object High : CarTemperature()
}

enum class CarClimateZone { DRIVER, PASSENGER, REAR }

/** The climate switches the iPhone may change; comfort functions only. */
enum class CarClimateSwitch { AC, MAX_AC, RECIRCULATION, FRONT_DEFROST, REAR_DEFROST, AUTO, SYNC }

/** One change from the iPhone that passed the allow-list and its range check ([CarPlayClimate.command]). */
sealed class CarClimateCommand {
    data class Switch(val function: CarClimateSwitch, val on: Boolean) : CarClimateCommand()
    data class TargetTemperature(val zone: CarClimateZone, val celsius: Double) : CarClimateCommand()
    /** On CarPlay's scale, 0 to [CarPlayClimate.FAN_LEVEL_MAX]. */
    data class FanLevel(val level: Int) : CarClimateCommand()
    /** Heating up to [CarPlayClimate.SEAT_HEATING_MAX]; below 0 it is ventilation, the same button in CarPlay. */
    data class SeatHeating(val zone: CarClimateZone, val level: Int) : CarClimateCommand()
    /** On CarPlay's scale, 0 to [CarPlayClimate.WHEEL_HEATING_MAX]. */
    data class WheelHeating(val level: Int) : CarClimateCommand()
    data class Vent(val vent: CarVent, val on: Boolean) : CarClimateCommand()
}

/**
 * The car's side of a climate write: applies one allow-listed [CarClimateCommand] to the real climate system and
 * answers whether it took. Interface only — the protocol layer ships no implementation, and until the integration
 * provides one every iPhone write is refused (see [CarPlayClimate.writeHandler]).
 */
fun interface CarClimateWriteBack {
    fun apply(command: CarClimateCommand): Boolean
}

/** Turns a [CarClimateReading] into the characteristics [CarPlayVehicleState] describes, and iPhone writes into commands. */
object CarPlayClimate {
    const val TARGET_MIN_C = 16.0
    const val TARGET_MAX_C = 28.0
    const val TARGET_STEP_C = 0.5
    const val FAN_LEVEL_MAX = 7
    const val SEAT_HEATING_MAX = 3
    const val WHEEL_HEATING_MAX = 3
    private const val CABIN_MIN_C = -40.0
    private const val CABIN_MAX_C = 85.0

    /** The characteristic values for [reading], by name; unknown fields are left out. */
    fun characteristics(reading: CarClimateReading): Map<String, Any> = buildMap {
        fun flag(name: String, value: Boolean?) { value?.let { put(name, it) } }
        flag("hvacOn", reading.hvacOn)
        flag("driverTemperatureOn", reading.hvacOn)
        flag("passengerTemperatureOn", reading.hvacOn)
        flag("compressorOn", reading.compressorOn)
        flag("maxACOn", reading.maxAcOn)
        flag("maxDefrostOn", reading.maxDefrostOn)
        flag("autoClimateOn", reading.autoClimateOn)
        // With automatic climate on, the car also runs the fan by itself.
        flag("fanAutoMode", reading.fanAuto ?: reading.autoClimateOn)
        flag("recirculationOn", reading.recirculationOn)
        flag("zonesSynced", reading.zonesSynced)
        reading.driverTarget?.let { put("driverTargetTemperature", target(it)) }
        reading.passengerTarget?.let { put("passengerTargetTemperature", target(it)) }
        reading.cabinCelsius?.takeIf { it in CABIN_MIN_C..CABIN_MAX_C }?.let { cabin ->
            val rounded = step(cabin)
            put("driverCurrentTemperature", rounded)
            put("passengerCurrentTemperature", rounded)
        }
        reading.fanLevel?.coerceIn(0, FAN_LEVEL_MAX)?.let { level ->
            put("fanLevel", level.toLong())
            put("fanOn", level > 0)
        }
        if (reading.fanAuto == true) put("fanOn", reading.hvacOn != false)
        fun seat(name: String, level: Int?) {
            put("${name}SeatHeatingLevel", (level ?: return).toLong())
            put("${name}SeatHeatingOn", level != 0)
        }
        seat("driver", seatLevel(reading.driverSeatHeating, reading.driverSeatVentilation))
        seat("passenger", seatLevel(reading.passengerSeatHeating, reading.passengerSeatVentilation))
        // One control for both rear seats: it shows the one that does more.
        seat("rear", listOf(reading.rearLeftSeat, reading.rearRightSeat)
            .mapNotNull { seatLevel(it.heating, it.ventilation) }.maxByOrNull { kotlin.math.abs(it) })
        flag("rearTemperatureOn", reading.rearOn ?: reading.hvacOn)
        // iOS draws no zone without a temperature. A car without one for the rear blows the driver's there.
        (reading.rearTarget ?: reading.driverTarget)?.let { put("rearTargetTemperature", target(it)) }
        reading.wheelHeating?.let { put("steeringWheelHeatingLevel", it.coerceIn(0, WHEEL_HEATING_MAX).toLong()) }
        reading.rearWindowHeating?.let { put("rearWindowHeatingLevel", if (it) 1L else 0L) }
        for ((vent, name) in VENT_NAMES) {
            flag("${name}On", reading.vents?.let { vent in it })
            flag("${name}AutoMode", reading.ventsAuto ?: reading.autoClimateOn)
        }
    }

    /** A seat's step as CarPlay has it: heating above 0, ventilation below; null while neither is known. */
    private fun seatLevel(heating: Int?, ventilation: Int?): Int? = when {
        (heating ?: 0) > 0 -> heating!!.coerceAtMost(SEAT_HEATING_MAX)
        (ventilation ?: 0) > 0 -> -ventilation!!.coerceAtMost(SEAT_HEATING_MAX)
        heating != null || ventilation != null -> 0
        else -> null
    }

    private val VENT_NAMES = mapOf(CarVent.UPPER to "upperVent", CarVent.MIDDLE to "middleVent", CarVent.LOWER to "lowerVent")

    /**
     * The allow-list for writes: temperature, fan, A/C, automatic mode, SYNC, recirculation, defrost, air direction
     * and the heating and ventilation of the seats, the steering wheel and the rear window, each with its value checked against the range ZeePlay describes. Anything else from the iPhone (power, other
     * characteristics, wrong types, values out of range) is null and refused.
     */
    fun command(name: String, value: Any?): CarClimateCommand? {
        fun switch(function: CarClimateSwitch) = (value as? Boolean)?.let { CarClimateCommand.Switch(function, it) }
        fun level(max: Int): Int? = (value as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it == Math.rint(it) && it >= 0 && it <= max }?.toInt()
        fun seat(zone: CarClimateZone): CarClimateCommand? = (value as? Long)
            ?.takeIf { it in -SEAT_HEATING_MAX..SEAT_HEATING_MAX }?.let { CarClimateCommand.SeatHeating(zone, it.toInt()) }
        fun vent(vent: CarVent) = (value as? Boolean)?.let { CarClimateCommand.Vent(vent, it) }
        fun temperature(zone: CarClimateZone) = (value as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it in TARGET_MIN_C..TARGET_MAX_C && step(it) == it }
            ?.let { CarClimateCommand.TargetTemperature(zone, it) }
        return when (name) {
            "compressorOn" -> switch(CarClimateSwitch.AC)
            "maxACOn" -> switch(CarClimateSwitch.MAX_AC)
            "recirculationOn" -> switch(CarClimateSwitch.RECIRCULATION)
            "maxDefrostOn" -> switch(CarClimateSwitch.FRONT_DEFROST)
            "autoClimateOn" -> switch(CarClimateSwitch.AUTO)
            "zonesSynced" -> switch(CarClimateSwitch.SYNC)
            "driverTargetTemperature" -> temperature(CarClimateZone.DRIVER)
            "passengerTargetTemperature" -> temperature(CarClimateZone.PASSENGER)
            "fanLevel" -> level(FAN_LEVEL_MAX)?.let { CarClimateCommand.FanLevel(it) }
            "driverSeatHeatingLevel" -> seat(CarClimateZone.DRIVER)
            "passengerSeatHeatingLevel" -> seat(CarClimateZone.PASSENGER)
            "rearSeatHeatingLevel" -> seat(CarClimateZone.REAR)
            "steeringWheelHeatingLevel" -> level(WHEEL_HEATING_MAX)?.let { CarClimateCommand.WheelHeating(it) }
            "rearWindowHeatingLevel" -> level(1)?.let { CarClimateCommand.Switch(CarClimateSwitch.REAR_DEFROST, it == 1) }
            "upperVentOn" -> vent(CarVent.UPPER)
            "middleVentOn" -> vent(CarVent.MIDDLE)
            "lowerVentOn" -> vent(CarVent.LOWER)
            else -> null
        }
    }

    /**
     * The [CarPlayVehicleState.onPhoneWrite] handler for climate: an allow-listed, in-range write becomes a
     * [CarClimateCommand] for [writeBack]; anything else, and any command the car does not take, is refused.
     * With no write-back installed the handler refuses everything.
     */
    fun writeHandler(writeBack: CarClimateWriteBack?): (name: String, value: Any?) -> Boolean =
        { name, value -> writeBack != null && command(name, value)?.let(writeBack::apply) == true }

    /** CarPlay's range is fixed, so LO and HI and values beyond it show as its ends. */
    fun target(temperature: CarTemperature): Double = when (temperature) {
        CarTemperature.Low -> TARGET_MIN_C
        CarTemperature.High -> TARGET_MAX_C
        is CarTemperature.Celsius -> step(temperature.value).coerceIn(TARGET_MIN_C, TARGET_MAX_C)
    }

    /** A car's fan level from 0 to [carMax] on CarPlay's 0–7 scale; a car's lowest level never shows as off. */
    fun fanLevel(level: Int, carMax: Int): Int? {
        if (carMax <= 0 || level < 0 || level > carMax) return null
        if (level == 0) return 0
        return (level.toDouble() * FAN_LEVEL_MAX / carMax).roundToInt().coerceIn(1, FAN_LEVEL_MAX)
    }

    fun fahrenheitToCelsius(value: Double): Double = (value - 32.0) * 5.0 / 9.0

    private fun step(celsius: Double): Double = (celsius / TARGET_STEP_C).roundToInt() * TARGET_STEP_C
}

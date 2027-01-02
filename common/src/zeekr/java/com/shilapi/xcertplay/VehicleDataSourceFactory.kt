package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
import com.shilapi.xcertplay.airplay.CarClimateEquipment
import com.shilapi.xcertplay.airplay.CarClimateReading
import com.shilapi.xcertplay.airplay.CarClimateWriteBack
import com.shilapi.xcertplay.airplay.CarPlayVehicleProfile
import com.shilapi.xcertplay.airplay.UltraClimateDataSource

internal fun createVehicleDataSource(context: Context): VehicleDataSource? =
    if (ZeekrVehicleState.supported(Build.MODEL, Build.DISPLAY)) ZeekrVehicleData(context.applicationContext,
        parkVerified = ZeekrVehicleState.verified(Build.MODEL, Build.DISPLAY)) else null

/**
 * The car's climate for CarPlay Ultra. It is read only, unless [writesAllowed] says at the moment of a change that the
 * driver lets the iPhone set it. Close it to disconnect from the car's services.
 */
internal fun createUltraClimateDataSource(context: Context, writesAllowed: () -> Boolean): UltraClimateDataSource? {
    val supported = ZeekrVehicleState.supported(Build.MODEL, Build.DISPLAY)
    UltraDiagnostics.updateClimate(supported = supported)
    if (!supported) return null
    val app = context.applicationContext
    return ZeekrUltraClimate(ZeekrClimateBridge(app).apply { start() }, writesAllowed) {
        ZeekrUltraClimate.hidden(airDirection = ZeekrUltraSettings.airDirection(app), rearSeats = ZeekrUltraSettings.rearSeats(app))
    }
}

internal class ZeekrUltraClimate(
    private val bridge: ZeekrClimateBridge,
    private val writesAllowed: () -> Boolean,
    /** What the driver does not want in CarPlay's climate, asked at every connection. */
    private val hidden: () -> Set<CarClimateEquipment> = { emptySet() },
) : UltraClimateDataSource, AutoCloseable {
    private var noted: String? = null

    /**
     * CarPlay's climate panel always shows power, temperature and fan, with made-up values for what the car has not
     * given, so the climate is declared only with those three known.
     */
    override fun profile(): CarPlayVehicleProfile {
        val read = bridge.profile()
        val climate = read.climate && complete(reading())
        val equipment = read.equipment - hidden()
        val line = "Climate for CarPlay: declared=$climate seats=${read.seatHeating} with=$equipment " +
            "car=${read.equipment} status=${bridge.supportReport()} unread=${bridge.unread() ?: "none"}"
        if (line != noted) {
            noted = line
            WheelKeyLog.note(line)
        }
        return read.copy(climate = climate, equipment = equipment)
    }
    override fun reading(): CarClimateReading? = bridge.reading()?.let(::concluded)
    override fun writeBack() = CarClimateWriteBack { command -> writesAllowed() && bridge.apply(command) }
    override fun setOnChanged(listener: ((CarClimateReading) -> Unit)?) { bridge.onChanged = listener }
    override fun awaitReady(timeoutMs: Long) = bridge.awaitInitialRead(timeoutMs)
    override fun close() = bridge.stop()

    internal companion object {
        fun hidden(airDirection: Boolean, rearSeats: Boolean): Set<CarClimateEquipment> = buildSet {
            if (!airDirection) add(CarClimateEquipment.AIR_DIRECTION)
            if (!rearSeats) addAll(listOf(CarClimateEquipment.REAR_SEATS, CarClimateEquipment.REAR_VENTILATION))
        }

        fun complete(reading: CarClimateReading?): Boolean =
            reading?.hvacOn != null && reading.driverTarget != null && (reading.fanLevel != null || reading.fanAuto == true)

        /**
         * What follows from the rest: a running fan or compressor means power, linked zones share a temperature, and
         * with automatic climate on a fan that tells no level runs by itself.
         */
        fun concluded(read: CarClimateReading): CarClimateReading {
            val fanAuto = read.fanAuto ?: true.takeIf { read.autoClimateOn == true && read.fanLevel == null }
            val running = fanAuto == true || (read.fanLevel ?: 0) > 0 || read.compressorOn == true
            val linked = read.zonesSynced == true
            return read.copy(
                fanAuto = fanAuto,
                hvacOn = read.hvacOn ?: true.takeIf { running },
                driverTarget = read.driverTarget ?: read.passengerTarget.takeIf { linked },
                passengerTarget = read.passengerTarget ?: read.driverTarget.takeIf { linked },
            )
        }
    }
}

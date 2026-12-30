package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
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
    return ZeekrUltraClimate(ZeekrClimateBridge(context.applicationContext).apply { start() }, writesAllowed)
}

internal class ZeekrUltraClimate(
    private val bridge: ZeekrClimateBridge,
    private val writesAllowed: () -> Boolean,
) : UltraClimateDataSource, AutoCloseable {
    /**
     * CarPlay's climate panel always shows power, temperature and fan, with made-up values for what the car has not
     * given, so the climate is declared only with those three read.
     */
    override fun profile(): CarPlayVehicleProfile = bridge.profile().let { read ->
        read.copy(climate = read.climate && complete(bridge.reading()))
    }
    override fun reading(): CarClimateReading? = bridge.reading()
    override fun writeBack() = CarClimateWriteBack { command -> writesAllowed() && bridge.apply(command) }
    override fun setOnChanged(listener: ((CarClimateReading) -> Unit)?) { bridge.onChanged = listener }
    override fun awaitReady(timeoutMs: Long) = bridge.awaitInitialRead(timeoutMs)
    override fun close() = bridge.stop()

    internal companion object {
        fun complete(reading: CarClimateReading?): Boolean =
            reading?.hvacOn != null && reading.driverTarget != null && reading.fanLevel != null
    }
}

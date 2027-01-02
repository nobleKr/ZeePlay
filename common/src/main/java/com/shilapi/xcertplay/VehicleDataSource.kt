package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.UltraVehicleDataSource
import com.shilapi.xcertplay.transport.VehicleSpeedSource
import com.shilapi.xcertplay.transport.VehicleStatusProvider

/** The names of the lines in CarPlay's Vehicle app, in the driver's language. */
internal data class UltraVehicleLabels(
    val battery: String,
    val range: String,
    val speed: String,
    val gear: String,
    val odometer: String = "Odometer",
    /** Front left, front right, rear left, rear right. */
    val tyres: List<String> = listOf("Front left tyre", "Front right tyre", "Rear left tyre", "Rear right tyre"),
    val charging: String = "Charging",
    val yes: String = "Yes",
    val no: String = "No",
    val batteryEnergy: String = "Battery energy",
    val outsideTemperature: String = "Outside temperature",
    val openings: String = "Doors",
    val windows: String = "Windows",
    val closed: String = "Closed",
    /** Front left, front right, rear left, rear right. */
    val positions: List<String> = listOf("Front left", "Front right", "Rear left", "Rear right"),
    val hood: String = "Bonnet",
    val trunk: String = "Tailgate",
)

/** Optional edition-specific, read-only data. All accessors return cached data without vendor RPC. */
internal interface VehicleDataSource : AutoCloseable {
    fun speed(): VehicleSpeedSource
    val battery: VehicleStatusProvider
    fun warmUp()
    fun diagnostic(): String
    /** The speed now, for display and comfort; null while unknown. */
    fun speedKmh(): Double? = null
    /** null means unknown/unavailable; callers must never turn it into parked=true. */
    fun parked(): Boolean?
    /** Read-only data for CarPlay Ultra over the same connection to the car; null declares none. */
    fun ultraVehicleData(labels: UltraVehicleLabels): UltraVehicleDataSource? = null
}

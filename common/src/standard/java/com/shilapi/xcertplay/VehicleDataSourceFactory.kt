package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.airplay.UltraClimateDataSource

@Suppress("UNUSED_PARAMETER")
internal fun createVehicleDataSource(context: Context): VehicleDataSource? = null

@Suppress("UNUSED_PARAMETER")
internal fun createUltraClimateDataSource(context: Context, writesAllowed: () -> Boolean): UltraClimateDataSource? = null

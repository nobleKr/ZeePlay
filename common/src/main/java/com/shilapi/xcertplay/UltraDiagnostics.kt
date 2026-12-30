package com.shilapi.xcertplay

import java.util.Locale

/**
 * Lightweight, thread-safe, read-only diagnostics snapshot for CarPlay Ultra vehicle/climate state.
 * Kept in `common/src/main` with zero edition-specific dependencies so both `standard` and `zeekr`
 * builds compile cleanly.
 */
object UltraDiagnostics {
    @Volatile private var vehicleSupported = false
    @Volatile private var vehicleFields = 0
    @Volatile private var vehicleChannel = "none"
    @Volatile private var climateSupported = false
    @Volatile private var climateBinderConnected = false
    @Volatile private var climateReaderConnected = false
    @Volatile private var climateFields = 0
    @Volatile private var climateProfileDeclared = false
    @Volatile private var lastError = "none"

    fun updateVehicle(
        supported: Boolean = vehicleSupported,
        fields: Int = vehicleFields,
        error: String? = null,
        channel: String = vehicleChannel,
    ) {
        vehicleSupported = supported
        vehicleFields = fields.coerceAtLeast(0)
        vehicleChannel = sanitizeChannel(channel)
        if (error != null) lastError = sanitize(error)
    }

    fun clearVehicleError() {
        if (lastError.startsWith("veh:")) lastError = "none"
    }

    fun updateClimate(
        supported: Boolean = climateSupported,
        binderConnected: Boolean = climateBinderConnected,
        readerConnected: Boolean = climateReaderConnected,
        fields: Int = climateFields,
        profileDeclared: Boolean = climateProfileDeclared,
        error: String? = null,
    ) {
        climateSupported = supported
        climateBinderConnected = binderConnected
        climateReaderConnected = readerConnected
        climateFields = fields.coerceAtLeast(0)
        climateProfileDeclared = profileDeclared
        if (error != null) lastError = sanitize(error)
    }

    fun clearClimateError() {
        if (lastError.startsWith("clim:")) lastError = "none"
    }

    /** Compact single-line summary suitable for logs and diagnostic QR payloads. */
    fun snapshot(): String {
        val veh = if (vehicleSupported) 1 else 0
        val clim = if (climateSupported) 1 else 0
        val b = if (climateBinderConnected) 1 else 0
        val r = if (climateReaderConnected) 1 else 0
        val p = if (climateProfileDeclared) 1 else 0
        return "veh=$veh(ch=$vehicleChannel,f=$vehicleFields) clim=$clim(b=$b,r=$r,f=$climateFields,p=$p) err=$lastError"
    }

    internal fun reset() {
        vehicleSupported = false
        vehicleFields = 0
        vehicleChannel = "none"
        climateSupported = false
        climateBinderConnected = false
        climateReaderConnected = false
        climateFields = 0
        climateProfileDeclared = false
        lastError = "none"
    }

    private fun sanitize(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), "_")
        return if (cleaned.isEmpty()) "none" else cleaned.take(24)
    }

    private fun sanitizeChannel(raw: String): String {
        val cleaned = raw.lowercase(Locale.US).filter { it in 'a'..'z' || it in '0'..'9' }.take(12)
        return cleaned.ifEmpty { "none" }
    }
}

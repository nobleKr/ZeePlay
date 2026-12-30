// SPDX-License-Identifier: GPL-3.0-or-later
// From yehn00/ZeePlay; the protocol is based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI).
// Additional terms: docs/licenses/LIVI-NOTICE.txt.
package com.shilapi.xcertplay.airplay

/**
 * Experimental CarPlay Ultra declarations, off by default.
 *
 * In SETUP the iPhone proposes session features that ordinary CarPlay leaves off. Apple's WWDC24
 * architecture session names a per-display "UI sync" channel and a vehicle-state interface for the
 * cluster; `uiSync` and `vehicleStateProtocol` are the matching proposals. With the experiment on,
 * ZeePlay enables those the iPhone proposes, accepts the data streams that follow and logs what
 * arrives on them, so the protocol is learnt from the iPhone itself.
 */
/** What one connection may describe: only car data this head unit has actually read. */
data class UltraVehicleDeclaration(
    val carData: Set<CarPlayVehicleState.CarData> = emptySet(),
    val settings: List<CarPlayVehicleState.SettingLine> = emptyList(),
)

/**
 * Read-only vehicle data for the Ultra vehicle-state protocol, supplied by the edition
 * that can read the car (Zeekr CarSensor). Implementations must return cached values
 * without blocking the caller, declare only fields really read at least once, and
 * return a null [reading] while the source is unhealthy so the session withdraws the
 * values (range hidden, Vehicle-app lines "—") instead of showing stale ones. Nothing
 * here may write to the car.
 */
interface UltraVehicleDataSource {
    /** Taken once at SETUP; polling the source first so a just-read field can be declared. */
    fun declaration(): UltraVehicleDeclaration

    /** Latest real reading, or null while unavailable/unhealthy. */
    fun reading(): CarPlayVehicleState.CarReading?
}

/**
 * Optional CarPlay Ultra climate bridge (read/write/callback), implemented by the edition
 * that has real head-unit HVAC access. Nothing is declared while [profile] reports false.
 */
interface UltraClimateDataSource {
    /** Called once at SETUP; declare only capabilities actually backed by the car. */
    fun profile(): CarPlayVehicleProfile

    /** Latest real climate reading, or null when unavailable. */
    fun reading(): CarClimateReading?

    /** Real write-back handler, or null to refuse every iPhone write. */
    fun writeBack(): CarClimateWriteBack? = null

    /** Optional push callback fired when the car changes climate state. */
    fun setOnChanged(listener: ((CarClimateReading) -> Unit)?) {}

    /** Optionally wait up to [timeoutMs] for an in-flight initial read before SETUP reads [profile]. */
    fun awaitReady(timeoutMs: Long) {}
}

object CarPlayUltra {
    /** Proposed by iOS in SETUP (seen with iOS 27) and enabled by ordinary CarPlay: never. */
    val SESSION_FEATURES: Set<String> = linkedSetOf(
        CarPlayVehicleState.FEATURE,
        "uiSync",
        "uiContext",
        "sessionManagement",
        "fileTransfer",
    )

    /**
     * Enabled unless overridden: the vehicle-state protocol, which ZeePlay answers ([CarPlayVehicleState]). The
     * others end the session without their `/info` entries; LIVI enables `uiSync`
     * only with a car maker's theme.
     */
    val DEFAULT_FEATURES: Set<String> = linkedSetOf(CarPlayVehicleState.FEATURE)

    /**
     * The features to enable from a comma-separated override (an adb-editable preference for
     * experiments), or [DEFAULT_FEATURES] when there is none. Only names from [SESSION_FEATURES] count.
     */
    fun features(override: String?): Set<String> {
        val names = override?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return DEFAULT_FEATURES
        return names.filterTo(linkedSetOf()) { it in SESSION_FEATURES }
    }

    /** At most this many packages per probed stream are logged in full; later ones only every [LOG_EVERY]. */
    const val LOGGED_PACKAGES = 200
    const val LOG_EVERY = 100
    private const val SUMMARY_CHARS = 800

    /** One line for a data-stream package: header fields and the body as a plist when it decodes as one. */
    fun describePackage(type: String, command: Int, sequence: Long, body: ByteArray): String {
        val content = runCatching { BplistCodec.decode(body).toString() }.getOrNull()
            ?: body.take(64).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "type=$type command=0x${command.toUInt().toString(16)} seq=$sequence body=${body.size}B " +
            content.take(SUMMARY_CHARS)
    }
}

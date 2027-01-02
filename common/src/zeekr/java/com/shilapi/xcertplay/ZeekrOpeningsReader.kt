package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.CarPlayVehicleState.CarOpening

/**
 * Which doors and windows stand open, from AdaptService's body functions through the car's own `ZeekrVehicleService`.
 * It only reads; nothing here can move a door, a window or the tailgate. Call [poll] and [stop] off the main thread.
 */
internal class ZeekrOpeningsReader(private val binder: ZeekrHvacBinderOps, private val note: (String) -> Unit) {
    data class Openings(val doors: Map<CarOpening, Boolean> = emptyMap(), val windowsPercent: List<Int?> = emptyList())

    private var noted = ""

    fun poll(): Openings? {
        if (!binder.isConnected()) {
            binder.bind()
            return null
        }
        val doors = DOORS.mapValues { (_, zone) -> binder.getFunctionZoneValue(FUNC_DOOR, zone) }
        val windows = WINDOWS.map { binder.getCustomizeFunctionZoneValue(FUNC_WINDOW_POS, it) }
        val read = Openings(doors.mapNotNull { (opening, raw) -> isOpen(raw)?.let { opening to it } }.toMap(), windows.map(::percent))
        // One line each time a value the car gives becomes known or unknown, with the raw ones: not at every door.
        val known = "${read.doors.keys}${read.windowsPercent.map { it != null }}"
        if (known != noted) {
            noted = known
            note("Doors and windows for CarPlay: doors=$doors windows=$windows canSet=" +
                "windows:${binder.isFunctionZoneSupported(FUNC_WINDOW_POS, WINDOWS.first())} " +
                "mirrors:${binder.isFunctionZoneSupported(FUNC_FOLD_MIRRORS, ZeekrHvacBinderClient.ZONE_ALL)}")
        }
        return read
    }

    fun stop() = binder.unbind()

    companion object {
        const val FUNC_DOOR = 0x21020100
        const val FUNC_WINDOW_POS = 0x21030300
        const val FUNC_FOLD_MIRRORS = 0x21060100
        private const val DOOR_CLOSED = 0
        private const val DOOR_OPEN = 1
        /** On its way, or stopped there. */
        private const val DOOR_PAUSE = 0x21020101

        val DOORS = mapOf(
            CarOpening.FRONT_LEFT to 0x1, CarOpening.FRONT_RIGHT to 0x4, CarOpening.REAR_LEFT to 0x10, CarOpening.REAR_RIGHT to 0x40,
            CarOpening.HOOD to 0x1000_0000, CarOpening.TRUNK to 0x2000_0000,
        )
        /** In the tyres' order. */
        val WINDOWS = listOf(0x10, 0x20, 0x100, 0x200)

        /** -1 and 255 are AdaptService's "not known". */
        fun isOpen(raw: Int?): Boolean? = when (raw) {
            DOOR_CLOSED -> false
            DOOR_OPEN, DOOR_PAUSE -> true
            else -> null
        }

        /**
         * AdaptService makes percent of the car's 26 steps of 4; an unknown position comes out below 0 or far above 100,
         * and a function it does not know as Float.MIN_VALUE, which is not a closed window either.
         */
        fun percent(raw: Float?): Int? = raw?.takeIf { it == 0f || it in 1f..100f }?.toInt()
    }
}

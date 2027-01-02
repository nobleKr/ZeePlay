package com.shilapi.xcertplay

import android.os.IBinder
import com.shilapi.xcertplay.airplay.CarPlayVehicleState.CarOpening
import org.junit.Assert.*
import org.junit.Test

class ZeekrOpeningsReaderTest {
    private class Car(var connected: Boolean = true) : ZeekrHvacBinderOps {
        override var onConnectionChanged: ((Boolean) -> Unit)? = null
        val doors = mutableMapOf(0x1 to 0, 0x4 to 0, 0x10 to 0, 0x40 to 0, 0x1000_0000 to 255, 0x2000_0000 to 1)
        val windows = mutableMapOf(0x10 to 0f, 0x20 to 40f, 0x100 to -4f, 0x200 to 1016f)
        var binds = 0
        override fun bind(): Boolean { binds++; return true }
        override fun unbind() {}
        override fun isConnected() = connected
        override fun getFunctionValue(functionId: Int): Int? = null
        override fun getFunctionZoneValue(functionId: Int, zone: Int): Int? = doors[zone].takeIf { functionId == 0x21020100 }
        override fun setFunctionValue(functionId: Int, value: Int): Boolean = throw AssertionError("read only")
        override fun setFunctionZoneValue(functionId: Int, zone: Int, value: Int): Boolean = throw AssertionError("read only")
        override fun getCustomizeFunctionZoneValue(functionId: Int, zone: Int): Float? = windows[zone].takeIf { functionId == 0x21030300 }
        override fun setCustomizeFunctionZoneValue(functionId: Int, zone: Int, floatValue: Float): Boolean = throw AssertionError("read only")
        override fun registerWatcher(functionId: Int, listener: ZeekrHvacBinderClient.HvacChangeListener): IBinder? = null
        override fun unregisterWatcher(watcherBinder: IBinder): Boolean = true
    }

    @Test fun anUnknownDoorOrWindowIsNotClosed() {
        val notes = mutableListOf<String>()
        val car = Car()
        val reader = ZeekrOpeningsReader(car) { notes += it }
        val read = reader.poll()!!
        assertEquals(mapOf(CarOpening.FRONT_LEFT to false, CarOpening.FRONT_RIGHT to false, CarOpening.REAR_LEFT to false,
            CarOpening.REAR_RIGHT to false, CarOpening.TRUNK to true), read.doors)
        assertEquals(listOf(0, 40, null, null), read.windowsPercent)

        car.doors[0x1] = 0x21020101 // stopped on its way
        assertEquals(true, reader.poll()!!.doors[CarOpening.FRONT_LEFT])
        assertEquals("one report line, not one for each door", 1, notes.size)
        assertNull(ZeekrOpeningsReader.isOpen(-1))
        assertNull(ZeekrOpeningsReader.percent(Float.MIN_VALUE))
    }

    @Test fun withoutTheServiceNothingIsRead() {
        val car = Car(connected = false)
        assertNull(ZeekrOpeningsReader(car) {}.poll())
        assertEquals(1, car.binds)
    }
}

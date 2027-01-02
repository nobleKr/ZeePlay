package com.shilapi.xcertplay

import android.os.IBinder
import com.shilapi.xcertplay.airplay.CarClimateCommand
import com.shilapi.xcertplay.airplay.CarClimateReading
import com.shilapi.xcertplay.airplay.CarClimateEquipment
import com.shilapi.xcertplay.airplay.CarClimateSwitch
import com.shilapi.xcertplay.airplay.CarClimateZone
import com.shilapi.xcertplay.airplay.CarPlayClimate
import com.shilapi.xcertplay.airplay.CarPlayVehicleProfile
import com.shilapi.xcertplay.airplay.CarTemperature
import com.shilapi.xcertplay.airplay.CarVent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekrClimateBridgeTest {

    private class FakeBinder(
        var connected: Boolean = true,
        var writeResult: Boolean = true,
        var throwOnWrite: Boolean = false,
    ) : ZeekrHvacBinderOps {
        override var onConnectionChanged: ((Boolean) -> Unit)? = null
        val intWrites = mutableListOf<Triple<Int, Int, Int>>()
        val floatWrites = mutableListOf<Triple<Int, Int, Float>>()

        override fun bind(): Boolean = true
        override fun unbind() {}
        override fun isConnected(): Boolean = connected
        override fun getFunctionValue(functionId: Int): Int? = null
        var held: Int? = null
        override fun getFunctionZoneValue(functionId: Int, zone: Int): Int? = held
        var status: (Int, Int) -> Int? = { _, _ -> 1 }
        override fun isFunctionZoneSupported(functionId: Int, zone: Int): Int? = status(functionId, zone)
        override fun setFunctionValue(functionId: Int, value: Int): Boolean {
            if (throwOnWrite) throw RuntimeException("binder boom")
            intWrites += Triple(functionId, 0, value)
            return writeResult
        }
        override fun setFunctionZoneValue(functionId: Int, zone: Int, value: Int): Boolean {
            if (throwOnWrite) throw RuntimeException("binder boom")
            intWrites += Triple(functionId, zone, value)
            return writeResult
        }
        override fun getCustomizeFunctionZoneValue(functionId: Int, zone: Int): Float? = null
        override fun setCustomizeFunctionZoneValue(functionId: Int, zone: Int, floatValue: Float): Boolean {
            if (throwOnWrite) throw RuntimeException("binder boom")
            floatWrites += Triple(functionId, zone, floatValue)
            return writeResult
        }
        override fun registerWatcher(functionId: Int, listener: ZeekrHvacBinderClient.HvacChangeListener): IBinder? = null
        override fun unregisterWatcher(watcherBinder: IBinder): Boolean = true
    }

    private class FakeReader : ZeekrHvacReaderOps {
        override var onConnectionChanged: ((Boolean) -> Unit)? = null
        var snapshot: ZeekrHvacCarManagerReader.HvacSnapshot? = null
        override fun connect(): Boolean = true
        override fun disconnect() {}
        override fun readSnapshot(): ZeekrHvacCarManagerReader.HvacSnapshot? = snapshot
    }

    // ==================== Profile & Null Reading Gating ====================

    @Test
    fun declaresNothingBeforeAnyFieldIsRead() {
        val bridge = ZeekrClimateBridge(FakeBinder(connected = false), FakeReader(), pollIntervalMs = 0L)
        assertNull(bridge.reading())
        assertEquals(CarPlayVehicleProfile.NONE, bridge.profile())
        assertFalse(bridge.profile().climate)
        assertFalse(bridge.profile().seatHeating)
        assertFalse(bridge.profile().radio)
    }

    @Test
    fun emptyReaderSnapshotKeepsReadingNullAndProfileNone() {
        val bridge = ZeekrClimateBridge(FakeBinder(connected = false), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestReaderSnapshot(ZeekrHvacCarManagerReader.HvacSnapshot())
        assertNull(bridge.reading())
        assertEquals(CarPlayVehicleProfile.NONE, bridge.profile())
    }

    @Test
    fun profileEnablesClimateAndSeatHeatingIndependently() {
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        val events = mutableListOf<CarClimateReading>()
        bridge.onChanged = { events += it }

        // Only seat heating read -> climate stays false, seatHeating turns true.
        bridge.ingestBinderInt(
            ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING,
            ZeekrHvacBinderClient.ZONE_ROW_1_LEFT,
            ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1 + 1,
        )
        assertEquals(CarPlayVehicleProfile(climate = false, seatHeating = true, radio = false), bridge.profile())
        assertEquals(1, events.size)

        // Climate field arrives -> both true, radio always false.
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 22.5f)
        assertEquals(CarPlayVehicleProfile(climate = true, seatHeating = true, radio = false), bridge.profile())
        assertEquals(2, events.size)

        // Duplicate value does not re-fire onChanged.
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 22.5f)
        assertEquals(2, events.size)
    }

    @Test
    fun theAutomaticFanIsKnownWithoutALevel() {
        val fan = ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED
        val row = ZeekrHvacBinderClient.ZONE_ROW_1_ALL
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestBinderInt(fan, row, ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1 + 8)
        assertEquals(CarPlayClimate.FAN_LEVEL_MAX, bridge.reading()!!.fanLevel)
        assertEquals(false, bridge.reading()!!.fanAuto)

        bridge.ingestBinderInt(fan, row, ZeekrHvacBinderClient.FAN_SPEED_LEVEL_AUTO)
        assertEquals(true, bridge.reading()!!.fanAuto)
        assertNull(bridge.reading()!!.fanLevel) // the manual level is no longer the fan's
        assertFalse(bridge.unread()!!.contains("fan"))
        assertEquals(true, CarPlayClimate.characteristics(bridge.reading()!!)["fanOn"])
        assertEquals(true, CarPlayClimate.characteristics(bridge.reading()!!)["fanAutoMode"])

        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING, ZeekrHvacBinderClient.ZONE_ALL,
            ZeekrHvacBinderClient.AUTO_FAN_SPEED_LEVEL_1 + 8)
        assertEquals(CarPlayClimate.FAN_LEVEL_MAX, bridge.reading()!!.fanLevel)
        bridge.ingestBinderInt(fan, row, 0)
        assertEquals(false, bridge.reading()!!.fanAuto)
        assertEquals(0, bridge.reading()!!.fanLevel)
    }

    /** The values of the 001's report of 2027-01-01, where the climate stayed closed because no fan was known. */
    @Test
    fun theAutomaticFanOfTheZeekr001IsKnownFromItsSettingAlone() {
        val front = ZeekrHvacBinderClient.ZONE_ROW_1_ALL
        val rear = ZeekrHvacBinderClient.ZONE_ROW_2_ALL
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        for ((function, zone, value) in listOf(
            Triple(0x10010100, front, 1), Triple(0x10010100, rear, 1), Triple(0x10010200, front, 1),
            Triple(0x10010200, rear, 0), Triple(0x10020200, front, 268567042), Triple(0x10020200, rear, 268567042),
        )) bridge.ingestBinderInt(function, zone, value)
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 17f)

        val reading = bridge.reading()!!
        assertEquals(true, reading.autoClimateOn) // not the rear row's
        assertEquals(true, reading.fanAuto)
        assertEquals(4, reading.fanLevel)
        assertTrue(ZeekrUltraClimate.complete(ZeekrUltraClimate.concluded(reading)))
    }

    @Test
    fun aFanHeldByHandIsNotTurnedAutomaticByThePreference() {
        val front = ZeekrHvacBinderClient.ZONE_ROW_1_ALL
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AUTO, front, 0)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED, front, ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1 + 8)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING, front, ZeekrHvacBinderClient.AUTO_FAN_SILENT)
        assertEquals(false, bridge.reading()!!.fanAuto)
        assertEquals(CarPlayClimate.FAN_LEVEL_MAX, bridge.reading()!!.fanLevel)

        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AUTO, front, 1)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AUTO_FAN_SETTING, front, ZeekrHvacBinderClient.AUTO_FAN_SILENT)
        assertEquals(true, bridge.reading()!!.fanAuto)
        assertEquals(1, bridge.reading()!!.fanLevel)
    }

    @Test
    fun theVehiclePropertyTellsTheAutomaticFanToo() {
        val bridge = ZeekrClimateBridge(FakeBinder(connected = false), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestReaderSnapshot(ZeekrHvacCarManagerReader.HvacSnapshot(frontFanSpeed = 11))
        assertEquals(true, bridge.reading()!!.fanAuto)
        bridge.ingestReaderSnapshot(ZeekrHvacCarManagerReader.HvacSnapshot(frontFanSpeed = 9))
        assertEquals(false, bridge.reading()!!.fanAuto)
        assertEquals(CarPlayClimate.FAN_LEVEL_MAX, bridge.reading()!!.fanLevel)
    }

    @Test
    fun climateOnlyReadingLeavesSeatHeatingFalse() {
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AC, ZeekrHvacBinderClient.ZONE_ALL, 1)
        assertEquals(CarPlayVehicleProfile(climate = true, seatHeating = false, radio = false), bridge.profile())
    }

    // ==================== Reading Merge Behavior ====================

    @Test
    fun binderOverridesReaderPerFieldWhilePreservingReaderFallbackFields() {
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestReaderSnapshot(
            ZeekrHvacCarManagerReader.HvacSnapshot(
                powerOn = true,
                acOn = false,
                dualZoneOn = true,
                driverTempC = 22.0,
                passengerTempC = 24.0,
                frontFanSpeed = 9,
                seatHeatPassenger = 3,
            )
        )
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 21.5f)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AC, ZeekrHvacBinderClient.ZONE_ALL, 1)

        val reading = bridge.reading()
        assertNotNull(reading)
        reading!!
        assertEquals(true, reading.hvacOn)
        assertEquals(true, reading.compressorOn)
        assertEquals(true, reading.zonesSynced) // HVAC_DUAL_ON couples the zones
        assertEquals(CarTemperature.Celsius(21.5), reading.driverTarget)
        assertEquals(CarTemperature.Celsius(24.0), reading.passengerTarget)
        assertEquals(CarPlayClimate.FAN_LEVEL_MAX, reading.fanLevel)
        assertEquals(CarPlayClimate.SEAT_HEATING_MAX, reading.passengerSeatHeating)
        assertNull(reading.driverSeatHeating)
    }

    @Test
    fun outOfRangeTemperaturesAreRejectedAsNull() {
        val bridge = ZeekrClimateBridge(FakeBinder(), FakeReader(), pollIntervalMs = 0L)
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, Float.NaN)
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 5.0f)
        bridge.ingestBinderTemp(ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 50.0f)
        assertNull(bridge.reading())
        assertEquals(CarPlayVehicleProfile.NONE, bridge.profile())
    }

    // ==================== Command-to-HVAC Mapping & Scaling Bounds ====================

    @Test
    fun switchesMapToExpectedFunctionIdsZonesAndEnums() {
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)

        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.AC, true)))
        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.MAX_AC, false)))
        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.RECIRCULATION, true)))
        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.RECIRCULATION, false)))
        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.FRONT_DEFROST, true)))
        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.AUTO, true)))
        assertTrue(bridge.apply(CarClimateCommand.Switch(CarClimateSwitch.SYNC, true)))

        assertEquals(
            listOf(
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_AC, ZeekrHvacBinderClient.ZONE_ALL, 1),
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_AC_MAX, ZeekrHvacBinderClient.ZONE_ALL, 0),
                Triple(
                    ZeekrHvacBinderClient.HVAC_FUNC_CIRCULATION,
                    ZeekrHvacBinderClient.ZONE_ALL,
                    ZeekrHvacBinderClient.CIRCULATION_INNER,
                ),
                Triple(
                    ZeekrHvacBinderClient.HVAC_FUNC_CIRCULATION,
                    ZeekrHvacBinderClient.ZONE_ALL,
                    ZeekrHvacBinderClient.CIRCULATION_OUTSIDE,
                ),
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_DEFROST_FRONT_MAX, ZeekrHvacBinderClient.ZONE_ALL, 1),
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_AUTO, ZeekrHvacBinderClient.ZONE_ROW_1_ALL, 1),
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_TEMP_DUAL, ZeekrHvacBinderClient.ZONE_ALL, 0),
            ),
            binder.intWrites,
        )
    }

    @Test
    fun aSwitchTheCarLeavesAloneIsReported() {
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)
        binder.held = 0
        assertEquals("Climate for CarPlay: the car left MAX_AC as it was: function=0x10010400 asked=1 now=0 status=1",
            bridge.notTaken("MAX_AC", ZeekrHvacBinderClient.HVAC_FUNC_AC_MAX, ZeekrHvacBinderClient.ZONE_ALL, 1))
        binder.held = 1
        assertNull(bridge.notTaken("MAX_AC", ZeekrHvacBinderClient.HVAC_FUNC_AC_MAX, ZeekrHvacBinderClient.ZONE_ALL, 1))
    }

    @Test
    fun targetTemperatureMapsZonesAndRejectsOutOfBounds() {
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)

        assertTrue(bridge.apply(CarClimateCommand.TargetTemperature(CarClimateZone.DRIVER, 22.5)))
        assertTrue(bridge.apply(CarClimateCommand.TargetTemperature(CarClimateZone.PASSENGER, 19.0)))
        assertFalse(bridge.apply(CarClimateCommand.TargetTemperature(CarClimateZone.DRIVER, 15.5)))
        assertFalse(bridge.apply(CarClimateCommand.TargetTemperature(CarClimateZone.DRIVER, 28.5)))
        assertFalse(bridge.apply(CarClimateCommand.TargetTemperature(CarClimateZone.DRIVER, Double.NaN)))

        assertEquals(
            listOf(
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_TEMP, ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 22.5f),
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_TEMP, ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT, 19.0f),
            ),
            binder.floatWrites,
        )
    }

    @Test
    fun fanLevelScalesAndValidatesBounds() {
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)

        assertFalse(bridge.apply(CarClimateCommand.FanLevel(-1)))
        assertFalse(bridge.apply(CarClimateCommand.FanLevel(CarPlayClimate.FAN_LEVEL_MAX + 1)))
        assertTrue(bridge.apply(CarClimateCommand.FanLevel(0)))
        assertTrue(bridge.apply(CarClimateCommand.FanLevel(1)))
        assertTrue(bridge.apply(CarClimateCommand.FanLevel(CarPlayClimate.FAN_LEVEL_MAX)))

        assertEquals(
            listOf(
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED, ZeekrHvacBinderClient.ZONE_ROW_1_ALL, 0),
                Triple(
                    ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED,
                    ZeekrHvacBinderClient.ZONE_ROW_1_ALL,
                    ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1,
                ),
                Triple(
                    ZeekrHvacBinderClient.HVAC_FUNC_FAN_SPEED,
                    ZeekrHvacBinderClient.ZONE_ROW_1_ALL,
                    ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1 + ZeekrHvacBinderClient.ZEEKR_FAN_MAX - 1,
                ),
            ),
            binder.intWrites,
        )

        // Monotonic across 0..7 and lowest non-zero never drops to 0.
        val mapped = (0..CarPlayClimate.FAN_LEVEL_MAX).map { ZeekrClimateBridge.carPlayFanToZeekrLevel(it)!! }
        assertEquals(0, mapped.first())
        assertEquals(ZeekrHvacBinderClient.ZEEKR_FAN_MAX, mapped.last())
        assertTrue(mapped[1] >= 1)
        assertEquals(mapped.sorted(), mapped)

        // Reading back Zeekr enum/plain fan values keeps non-zero >= 1.
        assertEquals(0, ZeekrClimateBridge.zeekrFanToCarPlay(0))
        assertEquals(1, ZeekrClimateBridge.zeekrFanToCarPlay(ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1))
        assertEquals(1, ZeekrClimateBridge.zeekrFanToCarPlay(1))
        assertEquals(7, ZeekrClimateBridge.zeekrFanToCarPlay(ZeekrHvacBinderClient.FAN_SPEED_LEVEL_1 + 8))
        assertNull(ZeekrClimateBridge.zeekrFanToCarPlay(99))
    }

    @Test
    fun seatHeatingScalesRoundTripsAndValidatesBounds() {
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)

        assertFalse(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, -1)))
        assertFalse(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, 4)))
        assertTrue(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, 0)))
        assertTrue(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, 1)))
        assertTrue(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.PASSENGER, 3)))

        assertEquals(
            listOf(
                Triple(ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING, ZeekrHvacBinderClient.ZONE_ROW_1_LEFT, 0),
                Triple(
                    ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING,
                    ZeekrHvacBinderClient.ZONE_ROW_1_LEFT,
                    ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1,
                ),
                Triple(
                    ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING,
                    ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT,
                    ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1 + 2,
                ),
            ),
            binder.intWrites,
        )

        // Every CarPlay level round-trips through Zeekr's enum scale cleanly.
        for (level in 0..CarPlayClimate.SEAT_HEATING_MAX) {
            val enumVal = ZeekrClimateBridge.seatHeatingEnum(level)
            assertEquals(level, ZeekrClimateBridge.zeekrSeatHeatingToCarPlay(enumVal))
        }
        // Zeekr low (1) never renders as off in CarPlay.
        assertEquals(1, ZeekrClimateBridge.zeekrSeatHeatingToCarPlay(ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1))
    }

    @Test
    fun onlyWhatTheCarHasIsOffered() {
        val vent = ZeekrHvacBinderClient.HVAC_FUNC_SEAT_VENTILATION
        val heat = ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING
        val left = ZeekrHvacBinderClient.ZONE_ROW_1_LEFT
        val right = ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT
        val rear = ZeekrHvacBinderClient.ZONE_ROW_2_LEFT
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)
        fun read() {
            for (zone in listOf(left, right, rear)) { bridge.ingestBinderInt(heat, zone, 0); bridge.ingestBinderInt(vent, zone, 0) }
            bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_STEERING_WHEEL_HEAT, ZeekrHvacBinderClient.ZONE_ALL, 0)
            bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_DEFROST_REAR, ZeekrHvacBinderClient.WINDOW_REAR_WINDSHIELD, 0)
            bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_BLOWING_MODE, left, ZeekrHvacBinderClient.BLOWING_MODE_FACE)
        }
        binder.status = { _, _ -> 2 }
        bridge.readSupport()
        read()
        assertFalse(bridge.profile().seatHeating)
        assertTrue(bridge.profile().equipment.isEmpty())
        assertFalse(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, -1)))
        assertFalse(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.REAR, 1)))
        assertTrue(binder.intWrites.isEmpty())

        binder.status = { function, zone -> if (function == vent && zone != left) 2 else 0 }
        bridge.readSupport()
        assertTrue(bridge.profile().seatHeating)
        assertEquals(setOf(CarClimateEquipment.DRIVER_VENTILATION, CarClimateEquipment.WHEEL_HEATING, CarClimateEquipment.REAR_WINDOW_HEATING,
            CarClimateEquipment.AIR_DIRECTION, CarClimateEquipment.REAR_SEATS), bridge.profile().equipment)
        assertEquals(setOf(CarClimateEquipment.AIR_DIRECTION, CarClimateEquipment.REAR_SEATS, CarClimateEquipment.REAR_VENTILATION),
            ZeekrUltraClimate.hidden(airDirection = false, rearSeats = false))
    }

    @Test
    fun heatingAndVentilationOfASeatReplaceEachOther() {
        val vent = ZeekrHvacBinderClient.HVAC_FUNC_SEAT_VENTILATION
        val heat = ZeekrHvacBinderClient.HVAC_FUNC_SEAT_HEATING
        val left = ZeekrHvacBinderClient.ZONE_ROW_1_LEFT
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)
        bridge.readSupport()
        bridge.ingestBinderInt(heat, left, ZeekrHvacBinderClient.SEAT_HEATING_LEVEL_1)
        bridge.ingestBinderInt(vent, left, 0)
        assertTrue(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, -3)))
        assertEquals(listOf(Triple(heat, left, 0), Triple(vent, left, ZeekrHvacBinderClient.SEAT_VENTILATION_LEVEL_1 + 2)), binder.intWrites)

        binder.intWrites.clear()
        bridge.ingestBinderInt(heat, left, 0)
        bridge.ingestBinderInt(vent, left, ZeekrHvacBinderClient.SEAT_VENTILATION_LEVEL_1)
        assertTrue(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.DRIVER, 0)))
        assertEquals(listOf(Triple(vent, left, 0), Triple(heat, left, 0)), binder.intWrites)

        binder.intWrites.clear()
        assertTrue(bridge.apply(CarClimateCommand.SeatHeating(CarClimateZone.REAR, 2)))
        assertEquals(listOf(ZeekrHvacBinderClient.ZONE_ROW_2_LEFT, ZeekrHvacBinderClient.ZONE_ROW_2_RIGHT),
            binder.intWrites.filter { it.first == heat }.map { it.second })
    }

    @Test
    fun theOutletsBecomeTheCarsOneMode() {
        val blow = ZeekrHvacBinderClient.HVAC_FUNC_BLOWING_MODE
        val left = ZeekrHvacBinderClient.ZONE_ROW_1_LEFT
        val right = ZeekrHvacBinderClient.ZONE_ROW_1_RIGHT
        val binder = FakeBinder()
        val bridge = ZeekrClimateBridge(binder, FakeReader(), pollIntervalMs = 0L)
        bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_POWER, ZeekrHvacBinderClient.ZONE_ROW_1_ALL, 1)
        bridge.ingestBinderInt(blow, left, ZeekrHvacBinderClient.BLOWING_MODE_FACE)
        bridge.ingestBinderInt(blow, right, ZeekrHvacBinderClient.BLOWING_MODE_LEG) // the driver's is shown
        assertEquals(setOf(CarVent.MIDDLE), bridge.reading()!!.vents)
        assertTrue(bridge.apply(CarClimateCommand.Vent(CarVent.LOWER, true)))
        assertEquals(listOf(left, right).map { Triple(blow, it, ZeekrHvacBinderClient.BLOWING_MODE_FACE_AND_LEG) }, binder.intWrites)
        // With no outlet open there is no such mode.
        assertFalse(bridge.apply(CarClimateCommand.Vent(CarVent.MIDDLE, false)))
        assertEquals(2, binder.intWrites.size)
        assertEquals(7, ZeekrClimateBridge.BLOWING_MODES.values.toSet().size)
    }

    @Test
    fun applyReturnsFalseWhenDisconnectedFailedOrThrowing() {
        val disconnected = FakeBinder(connected = false)
        val bridgeDisconnected = ZeekrClimateBridge(disconnected, FakeReader(), pollIntervalMs = 0L)
        assertFalse(bridgeDisconnected.apply(CarClimateCommand.Switch(CarClimateSwitch.AC, true)))
        assertTrue(disconnected.intWrites.isEmpty())

        val failing = FakeBinder(connected = true, writeResult = false)
        val bridgeFailing = ZeekrClimateBridge(failing, FakeReader(), pollIntervalMs = 0L)
        assertFalse(bridgeFailing.apply(CarClimateCommand.Switch(CarClimateSwitch.AC, true)))

        val throwing = FakeBinder(connected = true, throwOnWrite = true)
        val bridgeThrowing = ZeekrClimateBridge(throwing, FakeReader(), pollIntervalMs = 0L)
        assertFalse(bridgeThrowing.apply(CarClimateCommand.Switch(CarClimateSwitch.AC, true)))
    }

    // ==================== Protobuf Round-Trip Tests ====================

    @Test
    fun protoIntBoolAndFloatRoundTrips() {
        val funcId = ZeekrHvacBinderClient.HVAC_FUNC_TEMP
        assertEquals(funcId, ZeekrHvacBinderClient.Proto.decodeIntField1(ZeekrHvacBinderClient.Proto.encodeIntField1(funcId)))
        assertEquals(0, ZeekrHvacBinderClient.Proto.decodeIntField1(ZeekrHvacBinderClient.Proto.encodeIntField1(0)))
        assertEquals(
            ZeekrHvacBinderClient.ZONE_ALL,
            ZeekrHvacBinderClient.Proto.decodeIntField1(
                ZeekrHvacBinderClient.Proto.encodeIntField1(ZeekrHvacBinderClient.ZONE_ALL)
            ),
        )
        assertEquals(true, ZeekrHvacBinderClient.Proto.decodeBoolField1(ZeekrHvacBinderClient.Proto.encodeIntField1(1)))
        assertEquals(false, ZeekrHvacBinderClient.Proto.decodeBoolField1(ZeekrHvacBinderClient.Proto.encodeIntField1(0)))

        val floatOnly = ZeekrHvacBinderClient.Proto.encodeFunctionBean(functionId = 0, floatValue = 23.5f)
        assertEquals(23.5f, ZeekrHvacBinderClient.Proto.decodeFloatField1(floatOnly)!!, 0.0001f)
    }

    @Test
    fun protoFunctionBeanEncodesDexAlphabeticalFieldNumbers() {
        val encoded = ZeekrHvacBinderClient.Proto.encodeFunctionBean(
            functionId = ZeekrHvacBinderClient.HVAC_FUNC_TEMP,
            zone = ZeekrHvacBinderClient.ZONE_ALL,
            funcValue = ZeekrHvacBinderClient.CIRCULATION_INNER,
            floatValue = 22.5f,
        )
        assertEquals(22.5f, ZeekrHvacBinderClient.Proto.readFieldFloat(encoded, 1)!!, 0.0001f)
        assertEquals(
            ZeekrHvacBinderClient.CIRCULATION_INNER.toLong(),
            ZeekrHvacBinderClient.Proto.readFieldVarint(encoded, 2),
        )
        assertEquals(
            ZeekrHvacBinderClient.HVAC_FUNC_TEMP.toLong(),
            ZeekrHvacBinderClient.Proto.readFieldVarint(encoded, 3),
        )
        assertEquals(
            ZeekrHvacBinderClient.ZONE_ALL.toLong(),
            ZeekrHvacBinderClient.Proto.readFieldVarint(encoded, 4)?.toInt()?.toLong(),
        )
    }

    @Test
    fun awaitInitialReadReturnsWhenFirstFieldArrivesAndUpdatesDiagnostics() {
        UltraDiagnostics.reset()
        UltraDiagnostics.updateClimate(supported = true)
        val bridge = ZeekrClimateBridge(FakeBinder(connected = false), FakeReader(), pollIntervalMs = 0L)
        bridge.start()
        try {
            val writer = Thread {
                Thread.sleep(30L)
                bridge.ingestBinderInt(ZeekrHvacBinderClient.HVAC_FUNC_AC, ZeekrHvacBinderClient.ZONE_ALL, 1)
            }
            writer.start()
            bridge.awaitInitialRead(2_000L)
            writer.join(2_000L)

            assertTrue(bridge.profile().climate)
            assertEquals("veh=0(ch=none,f=0) clim=1(b=0,r=0,f=1,p=1) err=none", UltraDiagnostics.snapshot())
        } finally {
            bridge.stop()
        }
    }
}

package com.shilapi.xcertplay

import com.shilapi.xcertplay.transport.VehicleGear
import org.junit.Assert.*
import org.junit.Test

class ZeekrUltraDataTest {
    @Test fun vehicleDeclaresOnlyFieldsTheCarHasActuallyGiven() {
        var snapshot: ZeekrVehicleSnapshot? = null
        val provider = ZeekrUltraVehicleDataProvider(snapshot = { snapshot })
        assertTrue(provider.declaredFields().isEmpty())
        assertNull(provider.reading()) // unhealthy connection: nothing declared, nothing invented

        snapshot = ZeekrVehicleSnapshot(VehicleGear.PARK, 0.0, 55.0, null)
        val reading = provider.reading()!!
        assertEquals(55.0, reading.batteryPercent!!, 0.0)
        assertNull(reading.rangeKm)
        assertEquals(
            setOf(
                ZeekrUltraVehicleField.BATTERY_PERCENT,
                ZeekrUltraVehicleField.SPEED_KMH,
                ZeekrUltraVehicleField.GEAR,
            ),
            provider.declaredFields(),
        )

        snapshot = ZeekrVehicleSnapshot(VehicleGear.DRIVE, 72.0, 54.0, 312)
        assertEquals(312.0, provider.reading()!!.rangeKm!!, 0.0)
        assertEquals(
            setOf(
                ZeekrUltraVehicleField.BATTERY_PERCENT,
                ZeekrUltraVehicleField.RANGE_KM,
                ZeekrUltraVehicleField.SPEED_KMH,
                ZeekrUltraVehicleField.GEAR,
            ),
            provider.declaredFields(),
        )
    }

    @Test fun warmUpObservationMakesFieldsDeclarableAndAdapterMapsOnlyThose() {
        var snapshot: ZeekrVehicleSnapshot? = null
        val provider = ZeekrUltraVehicleDataProvider(snapshot = { snapshot })
        val source = ZeekrUltraVehicleDataSource(provider,
            UltraVehicleLabels("Battery", "Range", "Speed", "Gear"))
        assertTrue(source.declaration().carData.isEmpty())
        assertTrue(source.declaration().settings.isEmpty())
        assertNull(source.reading())

        // The sensor worker observes a healthy warm-up snapshot before any iPhone
        // connects; only the fields in it become declarable (range was not reported).
        provider.observe(ZeekrVehicleSnapshot(VehicleGear.PARK, 0.0, 55.0, null))
        val declaration = source.declaration()
        assertEquals(
            setOf(
                com.shilapi.xcertplay.airplay.CarPlayVehicleState.CarData.FUEL_LEVEL,
                com.shilapi.xcertplay.airplay.CarPlayVehicleState.CarData.SPEED,
                com.shilapi.xcertplay.airplay.CarPlayVehicleState.CarData.GEAR,
            ),
            declaration.carData,
        )
        assertEquals(listOf("ZeePlayBattery", "ZeePlaySpeed", "ZeePlayGear"),
            declaration.settings.map { it.id })

        snapshot = ZeekrVehicleSnapshot(VehicleGear.DRIVE, 72.0, 54.0, 312)
        val reading = source.reading()!!
        assertEquals(54.0, reading.fuelPercent!!, 0.0)
        assertEquals(312.0, reading.rangeKm!!, 0.0)
        assertEquals(72.0, reading.speedKmh!!, 0.0)
        assertEquals(VehicleGear.DRIVE, reading.gear)
        // Range is declared from the next connection, now that the car reported it.
        assertTrue(com.shilapi.xcertplay.airplay.CarPlayVehicleState.CarData.RANGE in
            source.declaration().carData)
    }

    @Test fun climateIsDeclaredOnlyWithWhatItsPanelAlwaysShows() {
        val whole = com.shilapi.xcertplay.airplay.CarClimateReading(hvacOn = true, fanLevel = 2,
            driverTarget = com.shilapi.xcertplay.airplay.CarTemperature.Celsius(21.0))
        assertTrue(ZeekrUltraClimate.complete(whole))
        assertTrue(ZeekrUltraClimate.complete(whole.copy(fanLevel = null, fanAuto = true)))
        for (part in listOf(null, whole.copy(hvacOn = null), whole.copy(fanLevel = null), whole.copy(driverTarget = null))) {
            assertFalse("$part", ZeekrUltraClimate.complete(part))
        }
    }

    @Test fun powerAndALinkedTemperatureFollowFromTheRest() {
        val warm = com.shilapi.xcertplay.airplay.CarTemperature.Celsius(23.0)
        val read = com.shilapi.xcertplay.airplay.CarClimateReading(fanAuto = true, zonesSynced = true, passengerTarget = warm)
        assertEquals(true, ZeekrUltraClimate.concluded(read).hvacOn)
        assertEquals(warm, ZeekrUltraClimate.concluded(read).driverTarget)
        val automatic = com.shilapi.xcertplay.airplay.CarClimateReading(autoClimateOn = true)
        assertEquals(true, ZeekrUltraClimate.concluded(automatic).fanAuto)
        assertNull(ZeekrUltraClimate.concluded(automatic.copy(fanLevel = 3)).fanAuto)
        val apart = ZeekrUltraClimate.concluded(read.copy(fanAuto = null, zonesSynced = false))
        assertNull(apart.hvacOn)
        assertNull(apart.driverTarget)
    }
}

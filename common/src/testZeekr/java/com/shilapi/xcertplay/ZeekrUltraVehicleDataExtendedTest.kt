package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.CarPlayVehicleState
import com.shilapi.xcertplay.transport.VehicleGear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekrUltraVehicleDataExtendedTest {
    private val labels = UltraVehicleLabels("Battery", "Range", "Speed", "Gear")

    @Test fun singleArgProviderConstructorRemainsBackwardsCompatible() {
        var snapshot: ZeekrVehicleSnapshot? = null
        val provider = ZeekrUltraVehicleDataProvider(snapshot = { snapshot })
        assertNull(provider.reading())
        assertTrue(provider.declaredFields().isEmpty())

        snapshot = ZeekrVehicleSnapshot(VehicleGear.PARK, 0.0, 80.0, 420)
        val reading = provider.reading()!!
        assertEquals(80.0, reading.batteryPercent!!, 0.0)
        assertEquals(420.0, reading.rangeKm!!, 0.0)
        assertEquals(0.0, reading.speedKmh!!, 0.0)
        assertEquals(VehicleGear.PARK, reading.gear)
        assertNull(reading.odometerKm)
        assertNull(reading.charging)
        assertNull(reading.batteryEnergyKwh)
        assertNull(reading.outsideTemperatureC)
        assertTrue(reading.tyrePressureKpa.isEmpty())
        assertTrue(reading.tyreTemperatureC.isEmpty())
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

    @Test fun extendedPlausibilityFiltersRejectSentinelsAndOutOfRangeValues() {
        // Tyre pressure: reject -2 sleep sentinel, below 50, above 500, NaN, Infinity
        assertNull(ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(-2.0))
        assertNull(ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(0.0))
        assertNull(ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(49.9))
        assertNull(ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(500.1))
        assertNull(ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(Double.NaN))
        assertNull(ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(Double.POSITIVE_INFINITY))
        assertEquals(50, ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(50.0))
        assertEquals(250, ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(250.4))
        assertEquals(500, ZeekrExtendedVehicleReader.sanitizeTyrePressureKpa(500.0))

        // All invalid tyres collapse to empty list
        assertTrue(ZeekrExtendedVehicleReader.sanitizeTyrePressuresKpa(listOf(-2.0, 0.0, 20.0, 999.0)).isEmpty())
        assertEquals(
            listOf(240, null, 245, 250),
            ZeekrExtendedVehicleReader.sanitizeTyrePressuresKpa(listOf(240.2, -2.0, 245.0, 249.6)),
        )

        // Tyre temperatures
        assertEquals(
            listOf(-50, null, 28, 150),
            ZeekrExtendedVehicleReader.sanitizeTyreTemperaturesC(listOf(-50, -51, 28, 150)),
        )
        assertTrue(ZeekrExtendedVehicleReader.sanitizeTyreTemperaturesC(listOf(-99, 200, null, null)).isEmpty())

        // Odometer, outside temperature, battery energy
        assertNull(ZeekrExtendedVehicleReader.sanitizeOdometerKm(-1.0))
        assertNull(ZeekrExtendedVehicleReader.sanitizeOdometerKm(Double.NaN))
        assertNull(ZeekrExtendedVehicleReader.sanitizeOdometerKm(2_500_000.0))
        assertEquals(12345.6, ZeekrExtendedVehicleReader.sanitizeOdometerKm(12345.6)!!, 0.0)

        assertNull(ZeekrExtendedVehicleReader.sanitizeOutsideTemperatureC(-81.0))
        assertNull(ZeekrExtendedVehicleReader.sanitizeOutsideTemperatureC(81.0))
        assertEquals(-12.5, ZeekrExtendedVehicleReader.sanitizeOutsideTemperatureC(-12.5)!!, 0.0)

        assertNull(ZeekrExtendedVehicleReader.sanitizeBatteryEnergyKwh(-0.1))
        assertNull(ZeekrExtendedVehicleReader.sanitizeBatteryEnergyKwh(501.0))
        assertEquals(68.5, ZeekrExtendedVehicleReader.sanitizeBatteryEnergyKwh(68.5)!!, 0.0)
    }

    @Test fun chargingIsDerivedSafely() {
        assertNull(ZeekrExtendedVehicleReader.deriveCharging(null, null, null))
        assertNull(ZeekrExtendedVehicleReader.deriveCharging(-5.0, null, null))
        assertEquals(true, ZeekrExtendedVehicleReader.deriveCharging(7.2, 0, 0))
        assertEquals(true, ZeekrExtendedVehicleReader.deriveCharging(0.0, 3, null))
        assertEquals(true, ZeekrExtendedVehicleReader.deriveCharging(null, null, 3))
        assertEquals(false, ZeekrExtendedVehicleReader.deriveCharging(0.0, null, null))
        assertEquals(false, ZeekrExtendedVehicleReader.deriveCharging(null, 0, 0))
        assertEquals(false, ZeekrExtendedVehicleReader.deriveCharging(null, 1, null))
    }

    @Test fun declarationGatingNeverDeclaresUnreadOrInvalidExtendedFields() {
        var snapshot: ZeekrVehicleSnapshot? = null
        var extended: ZeekrExtendedVehicleReader.ExtendedReading? = null
        val provider = ZeekrUltraVehicleDataProvider(
            snapshot = { snapshot },
            extended = { extended },
        )
        val source = ZeekrUltraVehicleDataSource(provider, labels)

        // Initially nothing declared
        assertTrue(source.declaration().carData.isEmpty())
        assertTrue(source.declaration().settings.isEmpty())
        assertNull(source.reading())

        // Implausible tyre pressure + temp-only reading must NOT declare TYRES
        extended = ZeekrExtendedVehicleReader.ExtendedReading(
            odometerKm = -10.0,
            tyrePressureKpa = listOf(-2, 0, 20, 600),
            tyreTemperatureC = listOf(25, 25, 24, 24),
            outsideTemperatureC = 18.5,
        )
        val decl1 = source.declaration()
        assertEquals(setOf(CarPlayVehicleState.CarData.OUTSIDE_TEMPERATURE), decl1.carData)
        assertEquals(listOf("ZeePlayOutsideTemp"), decl1.settings.map { it.id })
        assertFalse(CarPlayVehicleState.CarData.TYRES in decl1.carData)
        assertFalse(CarPlayVehicleState.CarData.ODOMETER in decl1.carData)
        assertFalse(CarPlayVehicleState.CarData.CHARGING in decl1.carData)
        assertFalse(CarPlayVehicleState.CarData.BATTERY_ENERGY in decl1.carData)

        // Warm-up observation of odometer and tyres makes them declarable
        provider.observeExtended(
            ZeekrExtendedVehicleReader.ExtendedReading(
                odometerKm = 15234.0,
                tyrePressureKpa = listOf(240, 242, 245, 244),
            ),
        )
        val decl2 = source.declaration()
        assertEquals(
            setOf(
                CarPlayVehicleState.CarData.ODOMETER,
                CarPlayVehicleState.CarData.TYRES,
                CarPlayVehicleState.CarData.OUTSIDE_TEMPERATURE,
            ),
            decl2.carData,
        )
        val tyreLines = decl2.settings.filter { it.data == CarPlayVehicleState.CarData.TYRES }
        assertEquals(listOf(0, 1, 2, 3), tyreLines.map { it.wheel })
        assertEquals(listOf("ZeePlayTyreFL", "ZeePlayTyreFR", "ZeePlayTyreRL", "ZeePlayTyreRR"), tyreLines.map { it.id })
    }

    @Test fun mapsAllReportedFieldsIntoCarReadingAndCarPlayVehicleState() {
        val snapshot = ZeekrVehicleSnapshot(
            gear = VehicleGear.DRIVE,
            speedKmh = 65.0,
            batteryPercent = 72.5,
            rangeKm = 380,
        )
        val extended = ZeekrExtendedVehicleReader.ExtendedReading(
            odometerKm = 12345.0,
            charging = false,
            batteryEnergyKwh = 61.2,
            tyrePressureKpa = listOf(240, 241, 250, 249),
            tyreTemperatureC = listOf(28, 29, 27, 27),
            outsideTemperatureC = 21.0,
        )
        val provider = ZeekrUltraVehicleDataProvider(
            snapshot = { snapshot },
            extended = { extended },
            openings = { ZeekrOpeningsReader.Openings(mapOf(CarPlayVehicleState.CarOpening.TRUNK to true), listOf(0, 0, 0, 25)) },
        )
        val source = ZeekrUltraVehicleDataSource(provider, labels)
        val declaration = source.declaration()
        assertEquals(CarPlayVehicleState.CarData.entries.toSet(), declaration.carData)

        val reading = source.reading()!!
        assertEquals(72.5, reading.fuelPercent!!, 0.0)
        assertEquals(380.0, reading.rangeKm!!, 0.0)
        assertEquals(65.0, reading.speedKmh!!, 0.0)
        assertEquals(VehicleGear.DRIVE, reading.gear)
        assertEquals(12345.0, reading.odometerKm!!, 0.0)
        assertEquals(false, reading.charging)
        assertEquals(61.2, reading.batteryEnergyKwh!!, 0.0)
        assertEquals(listOf(240, 241, 250, 249), reading.tyrePressureKpa)
        assertEquals(listOf(28, 29, 27, 27), reading.tyreTemperatureC)
        assertEquals(21.0, reading.outsideTemperatureC!!, 0.0)
        assertEquals(mapOf(CarPlayVehicleState.CarOpening.TRUNK to true), reading.openings)
        assertEquals(listOf(0, 0, 0, 25), reading.windowsPercent)

        val state = CarPlayVehicleState(carData = declaration.carData, settings = declaration.settings)
        assertEquals(CarPlayVehicleState.CarData.entries.toSet(), state.describedCarData)
        state.carReadings(reading)
    }
}

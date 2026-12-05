package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekrClusterAutoTest {
    @Test fun theStockCarListKeepsMostClusterMapsDark() {
        assertTrue(ZeekrClusterAuto.alwaysNightModel("DC1E-A2-BASE"))
        assertTrue(ZeekrClusterAuto.alwaysNightModel("CX1E"))
        assertTrue(ZeekrClusterAuto.alwaysNightModel(null))
        assertFalse(ZeekrClusterAuto.alwaysNightModel("EF1E_4S"))
        assertFalse(ZeekrClusterAuto.alwaysNightModel("DC1E8155"))
    }
}

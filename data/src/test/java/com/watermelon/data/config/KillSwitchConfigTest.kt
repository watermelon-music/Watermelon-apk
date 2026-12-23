package com.watermelon.data.config

import com.watermelon.domain.config.KillSwitchConfig
import com.watermelon.domain.config.KillSwitchConfig.Source
import com.watermelon.domain.config.KillSwitchConfig.Switches
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KillSwitchConfigTest {
    @After
    fun reset() = Source.values().forEach { KillSwitchConfig.report(it, Switches()) }

    @Test
    fun oneSourceCannotUndoTheOther() {
        KillSwitchConfig.report(Source.SERVER, Switches(maintenanceMode = true))
        KillSwitchConfig.report(Source.FIREBASE, Switches(forceUpdate = true))
        assertTrue(KillSwitchConfig.current.value.maintenanceMode)
        assertTrue(KillSwitchConfig.current.value.forceUpdate)

        KillSwitchConfig.report(Source.SERVER, Switches())
        assertFalse(KillSwitchConfig.current.value.maintenanceMode)
        assertTrue(KillSwitchConfig.current.value.forceUpdate)
    }
}

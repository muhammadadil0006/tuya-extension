package com.powerwatch

import com.powerwatch.data.EventType.SWITCH_OFF
import com.powerwatch.data.EventType.SWITCH_ON
import com.powerwatch.data.PowerVoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PowerVoiceTest {
    private val v = PowerVoice()

    @Test fun silentBreakerIsSpokenAndSoIsItsReturn() {
        assertEquals(SWITCH_OFF, v.onOffline(true)); assertEquals(SWITCH_ON, v.onOnline())
        assertNull(v.onOnline())
    }

    @Test fun nothingIsSpokenWhenThePhoneLeftHome() {
        assertNull(v.onOffline(false)); assertNull(v.onOnline())
    }

    @Test fun offThenSilenceIsSpokenOnce() {
        assertEquals(SWITCH_OFF, v.onSwitch(false)); assertNull(v.onOffline(true))
        assertNull(v.onOnline()); assertEquals(SWITCH_ON, v.onSwitch(true))
    }

    @Test fun breakerFoundOffAfterSilenceIsSpokenAgain() {
        v.onOffline(true); assertEquals(SWITCH_ON, v.onOnline())
        assertEquals(SWITCH_OFF, v.onSwitch(false))
    }

    @Test fun switchStillSpokenWhenPhoneReturnsHome() {
        v.onOffline(false); assertNull(v.onOnline()); assertEquals(SWITCH_OFF, v.onSwitch(false))
    }
}

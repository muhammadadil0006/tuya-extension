package com.powerwatch

import com.powerwatch.tuya.SubnetScanner
import org.junit.Assert.*
import org.junit.Test

class SubnetScannerTest {
    @Test fun slash24HostsSkipSelfAndEnds() {
        val h = SubnetScanner.hosts("192.168.1.6", 24)
        assertEquals(253, h.size); assertTrue("192.168.1.2" in h); assertFalse("192.168.1.6" in h)
        assertFalse("192.168.1.0" in h); assertFalse("192.168.1.255" in h)
    }
    @Test fun smallerSubnetIsRespected() {
        val h = SubnetScanner.hosts("192.168.1.70", 26)   // 64..127
        assertEquals("192.168.1.65", h.first()); assertEquals("192.168.1.126", h.last()); assertFalse("192.168.1.70" in h)
    }
    @Test fun wideNetworkCutToOwn24() = assertEquals(253, SubnetScanner.hosts("10.0.5.9", 16).size)
    @Test fun privateVsPublic() {
        assertTrue(SubnetScanner.isPrivateIp("192.168.1.2")); assertTrue(SubnetScanner.isPrivateIp("10.1.2.3")); assertTrue(SubnetScanner.isPrivateIp("172.20.0.1"))
        assertFalse(SubnetScanner.isPrivateIp("182.185.132.88")); assertFalse(SubnetScanner.isPrivateIp("172.32.0.1")); assertFalse(SubnetScanner.isPrivateIp("abc"))
    }
}

package com.powerwatch

import com.powerwatch.share.ShareCodec
import com.powerwatch.share.ShareException
import com.powerwatch.share.SharedDevice
import com.powerwatch.tuya.DpProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ShareCodecTest {
    private val dev = SharedDevice("bf635cd51438b106cb66eq", "Main breaker", "192.168.1.2", "abcd1234abcd1234", "3.5", DpProfile().toJson())

    @Test fun roundTrip() = assertEquals(dev, ShareCodec.decode(ShareCodec.encode(dev, "hunter22"), "hunter22"))

    @Test fun wrongPasswordRejected() {
        val code = ShareCodec.encode(dev, "hunter22")
        try { ShareCodec.decode(code, "hunter23"); fail() } catch (e: ShareException) { assertTrue(e.message!!.contains("Wrong password")) }
    }

    @Test fun tamperedCodeRejected() {
        val code = ShareCodec.encode(dev, "hunter22")
        val bad = code.dropLast(3) + (if (code.endsWith("AAA")) "BBB" else "AAA")
        try { ShareCodec.decode(bad, "hunter22"); fail() } catch (e: ShareException) { }
    }

    @Test fun notOurCodeRejected() {
        try { ShareCodec.decode("hello", "hunter22"); fail() } catch (e: ShareException) { }
    }

    @Test fun codeHidesTheKey() {
        val code = ShareCodec.encode(dev, "hunter22")
        assertFalse(code.contains(dev.localKey)); assertFalse(code.contains(dev.id)); assertFalse(code.contains("192.168"))
    }

    @Test fun shortPasswordRefused() {
        try { ShareCodec.encode(dev, "12345"); fail() } catch (e: IllegalArgumentException) { }
    }

    @Test fun fitsInAReadableQr() = assertTrue(ShareCodec.encode(dev, "hunter22").length < 700)

    @Test fun eachCodeIsDifferent() = assertFalse(ShareCodec.encode(dev, "hunter22") == ShareCodec.encode(dev, "hunter22"))
}

package com.powerwatch

import com.powerwatch.cloud.CloudBackfill
import com.powerwatch.cloud.CounterRow
import com.powerwatch.cloud.TuyaSigner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CloudTest {
    private val utc = ZoneId.of("UTC")
    private fun t(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 7, h, m, 0, 0, utc).toInstant().toEpochMilli()

    @Test fun empty_body_hash_is_the_known_constant() =
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", TuyaSigner.EMPTY_SHA256)

    @Test fun canonical_url_sorts_query_and_keeps_raw_values() {
        val u = TuyaSigner.canonicalUrl("/v1.0/x", mapOf("size" to "100", "codes" to "a,b", "end_time" to "5"))
        assertEquals("/v1.0/x?codes=a,b&end_time=5&size=100", u)
        assertEquals("/v1.0/token", TuyaSigner.canonicalUrl("/v1.0/token", emptyMap()))
    }

    @Test fun string_to_sign_layout() =
        assertEquals("GET\n${TuyaSigner.EMPTY_SHA256}\n\n/v1.0/token?grant_type=1", TuyaSigner.stringToSign("GET", "/v1.0/token?grant_type=1"))

    @Test fun sign_is_uppercase_hex_and_depends_on_token() {
        val a = TuyaSigner.sign("id", "", "1", "n", "s", "secret")
        val b = TuyaSigner.sign("id", "tok", "1", "n", "s", "secret")
        assertEquals(64, a.length)
        assertTrue(a.all { it in '0'..'9' || it in 'A'..'F' })
        assertFalse(a == b)
        // HMAC-SHA256("idsn" s.t. concatenation id+""+1+n+s = "id1ns", key "secret") is deterministic
        assertEquals(a, TuyaSigner.sign("id", "", "1", "n", "s", "secret"))
    }

    @Test fun parse_page_groups_by_code_and_reads_paging() {
        val j = JSONObject(
            """{"success":true,"result":{"has_more":true,"last_row_key":"abc","logs":[
            {"code":"total_forward_energy","event_time":2000,"value":"26062"},
            {"code":"reverse_energy_total","event_time":1500,"value":"101"},
            {"code":"total_forward_energy","event_time":1000,"value":"26061"}]}}"""
        )
        val p = CloudBackfill.parsePage(j)
        assertTrue(p.hasMore)
        assertEquals("abc", p.lastRowKey)
        assertEquals(2, p.rows["total_forward_energy"]!!.size)
        assertEquals(101.0, p.rows["reverse_energy_total"]!![0].raw, 0.0)
    }

    @Test fun parse_page_tolerates_empty() {
        val p = CloudBackfill.parsePage(JSONObject("""{"success":true,"result":{"has_more":false,"logs":[]}}"""))
        assertFalse(p.hasMore)
        assertNull(p.lastRowKey)
        assertTrue(p.rows.isEmpty())
    }

    @Test fun hourly_spreads_ticks_over_hours_and_preserves_total() {
        // 10:30 = 100.00 kWh, 12:30 = 100.40 kWh -> 0.40 kWh over 2 h: 0.1 / 0.2 / 0.1
        val rows = listOf(CounterRow(t(10, 30), 10000.0), CounterRow(t(12, 30), 10040.0))
        val h = CloudBackfill.hourly(rows, 100.0, t(0), t(23), utc)
        assertEquals(0.1, h[t(10)]!!, 1e-9)
        assertEquals(0.2, h[t(11)]!!, 1e-9)
        assertEquals(0.1, h[t(12)]!!, 1e-9)
        assertEquals(0.4, h.values.sum(), 1e-9)
    }

    @Test fun hourly_covers_idle_hours_with_zero_and_ignores_resets() {
        val rows = listOf(CounterRow(t(1), 500.0), CounterRow(t(4), 500.0), CounterRow(t(5), 10.0))
        val h = CloudBackfill.hourly(rows, 100.0, t(0), t(23), utc)
        assertEquals(0.0, h[t(2)]!!, 0.0)
        assertEquals(0.0, h[t(4)]!!, 0.0) // counter went backwards: skipped, no negative energy
        assertTrue(h.values.all { it >= 0.0 })
    }

    @Test fun hourly_clips_to_requested_window() {
        val rows = listOf(CounterRow(t(8), 0.0), CounterRow(t(12), 400.0))
        val h = CloudBackfill.hourly(rows, 100.0, t(10), t(12), utc)
        assertEquals(setOf(t(10), t(11)), h.keys)
        assertEquals(2.0, h.values.sum(), 1e-9)
    }
}

class DeltaSyncTest {
    private val w = 1_000L
    private val to = 10_000L
    @org.junit.Test fun firstSyncIsFull() = org.junit.Assert.assertEquals(w, com.powerwatch.cloud.CloudSync.deltaStart(w, to, null, null))
    @org.junit.Test fun laterSyncStartsAtSyncedThrough() = org.junit.Assert.assertEquals(8_000L, com.powerwatch.cloud.CloudSync.deltaStart(w, to, 8_000L, null))
    @org.junit.Test fun oldEstimatedHourPullsStartBack() = org.junit.Assert.assertEquals(5_000L, com.powerwatch.cloud.CloudSync.deltaStart(w, to, 8_000L, 5_000L))
    @org.junit.Test fun neverBeforeWindow() = org.junit.Assert.assertEquals(w, com.powerwatch.cloud.CloudSync.deltaStart(w, to, 8_000L, 10L))
    @org.junit.Test fun upToDateIsEmpty() = org.junit.Assert.assertEquals(to, com.powerwatch.cloud.CloudSync.deltaStart(w, to, to, null))
}

class CloudDeviceTest {
    @org.junit.Test fun parsesLocalKey() {
        val j = org.json.JSONObject("""{"success":true,"result":{"id":"x","name":"Main breaker","local_key":"abcd1234abcd1234"}}""")
        val d = com.powerwatch.cloud.CloudDevice.parse(j)!!
        org.junit.Assert.assertEquals("abcd1234abcd1234", d.localKey); org.junit.Assert.assertEquals("Main breaker", d.name)
    }
    @org.junit.Test fun missingKeyIsNull() = org.junit.Assert.assertNull(com.powerwatch.cloud.CloudDevice.parse(org.json.JSONObject("""{"result":{"name":"x"}}""")))
}

package com.powerwatch.tuya

import org.json.JSONObject

/**
 * Maps a device's numeric data-point ids to power quantities. Tuya energy meters either publish
 * voltage/current/power as one packed base64 value ("phase_a") or as separate integer DPs.
 */
data class DpProfile(
    val phaseDp: Int? = 6,
    val powerDp: Int? = null,
    val powerScale: Double = 1.0,
    val currentDp: Int? = null,
    val currentScale: Double = 1000.0,
    val voltageDp: Int? = null,
    val voltageScale: Double = 10.0,
    val energyDp: Int? = 1,
    val energyScale: Double = 100.0,
    val switchDp: Int? = 16,
    /** Reverse (exported) energy counter; 110 on the 3-phase-style breaker meters. */
    val reverseEnergyDp: Int? = 110,
    val reverseEnergyScale: Double = 100.0,
) {
    fun toJson(): String = JSONObject().apply {
        put("phaseDp", phaseDp ?: JSONObject.NULL)
        put("powerDp", powerDp ?: JSONObject.NULL); put("powerScale", powerScale)
        put("currentDp", currentDp ?: JSONObject.NULL); put("currentScale", currentScale)
        put("voltageDp", voltageDp ?: JSONObject.NULL); put("voltageScale", voltageScale)
        put("energyDp", energyDp ?: JSONObject.NULL); put("energyScale", energyScale)
        put("switchDp", switchDp ?: JSONObject.NULL)
        put("reverseEnergyDp", reverseEnergyDp ?: JSONObject.NULL); put("reverseEnergyScale", reverseEnergyScale)
    }.toString()

    companion object {
        fun fromJson(s: String?): DpProfile {
            if (s.isNullOrBlank()) return DpProfile()
            val o = JSONObject(s)
            fun i(k: String) = if (o.isNull(k)) null else o.getInt(k)
            return DpProfile(
                phaseDp = i("phaseDp"),
                powerDp = i("powerDp"), powerScale = o.optDouble("powerScale", 1.0),
                currentDp = i("currentDp"), currentScale = o.optDouble("currentScale", 1000.0),
                voltageDp = i("voltageDp"), voltageScale = o.optDouble("voltageScale", 10.0),
                energyDp = i("energyDp"), energyScale = o.optDouble("energyScale", 100.0),
                switchDp = i("switchDp"),
                // Profiles saved before reverse energy existed have no key: use the default DP.
                reverseEnergyDp = if (o.has("reverseEnergyDp")) i("reverseEnergyDp") else 110,
                reverseEnergyScale = o.optDouble("reverseEnergyScale", 100.0),
            )
        }
    }
}

data class PowerSample(
    val powerW: Double?,
    val currentA: Double?,
    val voltageV: Double?,
    /** Cumulative forward energy counter in kWh. */
    val energyKwh: Double?,
    val switchOn: Boolean?,
    /** Cumulative reverse (exported) energy counter in kWh. */
    val reverseKwh: Double? = null,
) {
    /** Apparent power in VA, when voltage and current are known. */
    val apparentVa: Double? get() = if (voltageV != null && currentA != null) voltageV * currentA else null

    /** Calculated as W / VA – the meter does not report it. Null when it cannot be worked out. */
    val powerFactor: Double? get() {
        val va = apparentVa ?: return null
        val w = powerW ?: return null
        return if (va < 1.0) null else (w / va).coerceIn(0.0, 1.0)
    }
}

object DpDecoder {

    fun decode(dps: Map<String, Any?>, profile: DpProfile): PowerSample {
        var power: Double? = null
        var current: Double? = null
        var voltage: Double? = null

        profile.phaseDp?.let { id ->
            (dps[id.toString()] as? String)?.let { b64 ->
                unpackPhase(b64)?.let { (v, a, w) -> voltage = v; current = a; power = w }
            }
        }
        profile.powerDp?.let { id -> num(dps[id.toString()])?.let { power = it / profile.powerScale } }
        profile.currentDp?.let { id -> num(dps[id.toString()])?.let { current = it / profile.currentScale } }
        profile.voltageDp?.let { id -> num(dps[id.toString()])?.let { voltage = it / profile.voltageScale } }
        val energy = profile.energyDp?.let { id -> num(dps[id.toString()])?.let { it / profile.energyScale } }
        val sw = profile.switchDp?.let { id -> dps[id.toString()] as? Boolean }
        val reverse = profile.reverseEnergyDp?.let { id -> num(dps[id.toString()])?.let { it / profile.reverseEnergyScale } }
        return PowerSample(power, current, voltage, energy, sw, reverse)
    }

    /** Packed phase value: voltage u16 (0.1 V), current u24 (mA), power u24 (W). */
    fun unpackPhase(base64: String): Triple<Double, Double, Double>? {
        val b = try { java.util.Base64.getMimeDecoder().decode(base64) } catch (_: Exception) { return null }
        if (b.size < 8) return null
        fun u(from: Int, len: Int): Long {
            var v = 0L
            for (i in from until from + len) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }
        return Triple(u(0, 2) / 10.0, u(2, 3) / 1000.0, u(5, 3).toDouble())
    }

    /**
     * Guess which DP carries the packed phase value by finding a base64 string that decodes to
     * a plausible mains voltage. Returns the DP id, or null.
     */
    fun guessPhaseDp(dps: Map<String, Any?>): Int? =
        dps.entries.firstNotNullOfOrNull { (k, v) ->
            val id = k.toIntOrNull() ?: return@firstNotNullOfOrNull null
            val s = v as? String ?: return@firstNotNullOfOrNull null
            unpackPhase(s)?.takeIf { (volts, _, _) -> volts in 80.0..300.0 }?.let { id }
        }

    private fun num(v: Any?): Double? = (v as? Number)?.toDouble()
}

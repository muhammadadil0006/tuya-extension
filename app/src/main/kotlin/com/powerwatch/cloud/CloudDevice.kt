package com.powerwatch.cloud

import org.json.JSONObject

data class CloudDeviceInfo(val localKey: String, val name: String?)

/** Looks up a device's local key through the Tuya OpenAPI so the user never has to copy it by hand. */
object CloudDevice {
    fun parse(res: JSONObject): CloudDeviceInfo? {
        val r = res.optJSONObject("result") ?: return null
        val key = r.optString("local_key").takeIf { it.isNotBlank() } ?: return null
        return CloudDeviceInfo(key, r.optString("name").takeIf { it.isNotBlank() })
    }

    /** Blocking; call off the main thread. Tries the classic endpoint, then the IoT Core one. */
    fun fetch(client: TuyaCloudClient, deviceId: String): CloudDeviceInfo {
        var last: TuyaCloudException? = null
        for (path in listOf("/v1.0/devices/$deviceId", "/v2.0/cloud/thing/$deviceId")) {
            try {
                parse(client.get(path))?.let { return it }
            } catch (e: TuyaCloudException) { last = e }
        }
        throw last ?: TuyaCloudException("The cloud did not return a local key for this device. Check the device ID and that its Smart Life account is linked to your project.")
    }
}

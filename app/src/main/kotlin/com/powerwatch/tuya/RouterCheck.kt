package com.powerwatch.tuya

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Tells a dead Wi-Fi from a dead breaker. Android can show Wi-Fi as connected for a while after the
 * router hangs or restarts, so a silent breaker only means something while the router still answers.
 */
object RouterCheck {
    /** DNS and admin pages: almost every home router accepts or refuses at least one of these. */
    val PORTS = listOf(53, 80, 443)

    /** True if [router] accepts or actively refuses a connection on any port; either proves it is up. */
    fun answers(router: InetAddress, ports: List<Int> = PORTS, timeoutMs: Int = 1_000, newSocket: () -> Socket): Boolean =
        ports.any { port ->
            try {
                newSocket().use { it.connect(InetSocketAddress(router, port), timeoutMs) }
                true
            } catch (e: Exception) {
                e.message?.contains("refused", ignoreCase = true) == true
            }
        }
}

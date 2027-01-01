package com.powerwatch

import com.powerwatch.tuya.RouterCheck
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException

class RouterCheckTest {
    private val host = InetAddress.getLoopbackAddress()

    private fun failing(e: Exception) = object : Socket() {
        override fun connect(endpoint: SocketAddress?, timeout: Int) = throw e
    }

    @Test fun openPortMeansRouterIsUp() {
        ServerSocket(0, 1, host).use { assertTrue(RouterCheck.answers(host, listOf(it.localPort)) { Socket() }) }
    }

    @Test fun refusedPortStillMeansRouterIsUp() {
        val closed = ServerSocket(0, 1, host).use { it.localPort }
        assertTrue(RouterCheck.answers(host, listOf(closed)) { Socket() })
        assertTrue(RouterCheck.answers(host, listOf(53)) { failing(ConnectException("failed to connect: connect failed: ECONNREFUSED (Connection refused)")) })
    }

    @Test fun deadRouterDoesNotAnswer() {
        assertFalse(RouterCheck.answers(host, listOf(53, 80)) { failing(SocketTimeoutException("timeout")) })
        assertFalse(RouterCheck.answers(host, listOf(53, 80)) { failing(ConnectException("connect failed: EHOSTUNREACH (No route to host)")) })
    }

    @Test fun laterPortIsTriedWhenTheFirstIsFiltered() {
        val sockets = ArrayDeque(listOf(SocketTimeoutException("timeout"), ConnectException("Connection refused")))
        assertTrue(RouterCheck.answers(host, listOf(53, 80)) { failing(sockets.removeFirst()) })
    }
}

package com.edde746.plezy.control

/** Fork: local control pairing address for this platform. */
actual fun controlPairingHost(): String? = try {
    java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<java.net.Inet4Address>()
        .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress
} catch (_: Exception) { null }

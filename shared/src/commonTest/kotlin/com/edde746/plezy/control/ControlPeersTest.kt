package com.edde746.plezy.control

import com.edde746.plezy.cast.CastService
import com.edde746.plezy.presentation.cast.CastDeviceKind
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fork: DNS-SD peer merging, self-filtering, and deduplication for `_couchgoblin._tcp` + `_plezy-cast._tcp`. */
class ControlPeersTest {
    @Test
    fun mergesControlAndCastServicesDeduplicatingAndExcludingSelf() {
        val selfControl = CastService(
            instance = "This Shield",
            hosts = listOf("192.168.1.10"),
            port = 48650,
            txt = mapOf("id" to "self-id", "name" to "This Shield", "controlPort" to "48650"),
        )
        val selfByIpOnly = CastService(
            instance = "Duplicate Self",
            hosts = listOf("192.168.1.10", "fe80::1%eth0"),
            port = 48651,
            txt = mapOf("name" to "Duplicate Self", "controlPort" to "48651"),
        )
        val livingRoomControl = CastService(
            instance = "Shield-1",
            hosts = listOf("fe80::20", "192.168.1.20"),
            port = 48650,
            txt = mapOf(
                "id" to "peer-living",
                "name" to "Living Room Shield",
                "platform" to "Android TV",
                "kind" to "TV",
                "controlPort" to "48650",
                "webUi" to "1",
            ),
        )
        // Same device also advertised via _plezy-cast._tcp should be deduplicated in favor of _couchgoblin._tcp.
        val livingRoomCastDuplicate = CastService(
            instance = "Shield-1",
            hosts = listOf("192.168.1.20"),
            port = 48640,
            txt = mapOf(
                "id" to "peer-living",
                "name" to "Old Name",
                "controlPort" to "48650",
                "webUi" to "0",
            ),
        )
        // Older peer only advertising _plezy-cast._tcp with controlPort TXT record is still discovered.
        val bedroomCastOnly = CastService(
            instance = "Bedroom TV",
            hosts = listOf("192.168.1.30"),
            port = 48640,
            txt = mapOf(
                "id" to "peer-bedroom",
                "name" to "Android TV",
                "controlName" to "Bedroom TV",
                "platform" to "Android TV",
                "kind" to "TV",
                "controlPort" to "49000",
                "webUi" to "0",
            ),
        )
        // Cast-only device with Remote Control API disabled (no controlPort TXT) must NOT be listed.
        val castWithoutControl = CastService(
            instance = "Kitchen Tablet",
            hosts = listOf("192.168.1.40"),
            port = 48640,
            txt = mapOf("id" to "peer-kitchen", "name" to "Kitchen Tablet"),
        )

        val merged = mergeControlPeers(
            controlServices = listOf(selfControl, selfByIpOnly, livingRoomControl),
            castServices = listOf(livingRoomCastDuplicate, bedroomCastOnly, castWithoutControl),
            selfId = "self-id",
            localAddresses = setOf("192.168.1.10", "FE80::1"),
        )

        assertEquals(2, merged.size)
        // Sorted alphabetically by name: Bedroom TV before Living Room Shield.
        assertEquals(
            ControlPeer(
                id = "peer-bedroom",
                name = "Bedroom TV",
                host = "192.168.1.30",
                port = 49000,
                platform = "Android TV",
                kind = CastDeviceKind.TV,
                webUiEnabled = false,
            ),
            merged[0],
        )
        assertEquals(
            ControlPeer(
                id = "peer-living",
                name = "Living Room Shield",
                host = "192.168.1.20",
                port = 48650,
                platform = "Android TV",
                kind = CastDeviceKind.TV,
                webUiEnabled = true,
            ),
            merged[1],
        )
    }
}

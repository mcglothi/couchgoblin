package com.edde746.plezy.profiles

import kotlin.test.*

class RestrictedProfileServersTest {
    @Test fun inheritsMembershipAndUsesOnlyScopedCredentials() {
        val owner = listOf(plexServer("one", "owner-one"), plexServer("two", "owner-two"))
        val user = listOf(plexServer("one", "server-specific-child-token"), plexServer("three", "child-three"))
        val result = restrictedProfileServers(owner, user, "child-token")
        assertEquals(listOf("one", "two", "three"), result.map { it.clientIdentifier })
        assertEquals(listOf("server-specific-child-token", "child-token", "child-three"), result.map { it.accessToken })
        assertTrue(result.none { it.owned })
        assertEquals(listOf("owner-one", "owner-two"), owner.map { it.accessToken })
    }
    @Test fun rejectsAnEmptyUserToken() { assertFailsWith<IllegalArgumentException> { restrictedProfileServers(listOf(plexServer()), emptyList(), "") } }
}

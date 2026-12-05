package com.nuvio.app.core.network

import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkStatusRepositoryTest {
    @Test
    fun aLocalAccountDoesNotRequireASupabaseEndpoint() {
        assertEquals(NetworkCondition.Online, networkConditionForReachability(true, null))
        assertEquals(NetworkCondition.NoInternet, networkConditionForReachability(false, null))
    }

    @Test
    fun anUnreachableConfiguredBackendIsDifferentFromAnUnconfiguredBackend() {
        assertEquals(NetworkCondition.ServersUnreachable, networkConditionForReachability(true, false))
        assertEquals(NetworkCondition.NoInternet, networkConditionForReachability(false, false))
        assertEquals(NetworkCondition.Online, networkConditionForReachability(true, true))
    }
}

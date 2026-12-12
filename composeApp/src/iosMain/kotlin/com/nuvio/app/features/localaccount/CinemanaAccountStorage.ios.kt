package com.nuvio.app.features.localaccount

internal actual object CinemanaAccountStorage {
    actual fun save(state: CinemanaAccountState) = Unit
    actual fun subscriptionsChanged(active: Boolean, intervalMinutes: Int) = Unit
    actual fun transaction(block: () -> Unit) = block()
}

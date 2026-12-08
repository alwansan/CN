package com.nuvio.app.features.search

internal expect object SearchHistoryStorage {
    fun loadPayload(): String?
    fun savePayload(payload: String)
    fun loadEnabled(): Boolean?
    fun saveEnabled(enabled: Boolean)
    fun loadOpenedTitles(): String?
    fun saveOpenedTitles(payload: String)
    fun loadLayout(): String?
    fun saveLayout(payload: String)
}

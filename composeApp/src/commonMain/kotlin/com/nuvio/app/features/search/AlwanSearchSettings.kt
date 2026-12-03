package com.nuvio.app.features.search
import kotlinx.coroutines.flow.MutableStateFlow
internal object AlwanSearchSettings {
    val enabled=MutableStateFlow(true)
    var persist: ((Boolean)->Unit)?=null
    fun setEnabled(value:Boolean){enabled.value=value;persist?.invoke(value)}
}

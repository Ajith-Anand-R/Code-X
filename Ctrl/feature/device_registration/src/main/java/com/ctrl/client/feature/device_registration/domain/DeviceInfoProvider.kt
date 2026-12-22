package com.ctrl.client.feature.device_registration.domain

import android.os.Build
import javax.inject.Inject

interface DeviceInfoProvider {
    fun getDeviceName(): String
    fun getDeviceModel(): String
}

class AndroidDeviceInfoProvider @Inject constructor() : DeviceInfoProvider {
    override fun getDeviceName(): String {
        val model = Build.MODEL?.trim().orEmpty()
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        return when {
            model.isBlank() -> "Android Device"
            manufacturer.isNotBlank() && !model.startsWith(manufacturer, ignoreCase = true) ->
                "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
            else -> model
        }
    }

    override fun getDeviceModel(): String {
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        return listOf(manufacturer, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Android" }
    }
}

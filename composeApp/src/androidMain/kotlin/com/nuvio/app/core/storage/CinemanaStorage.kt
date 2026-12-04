package com.nuvio.app.core.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import java.io.File

/** The full APK uses the shared Cinemana root, with the permission flow from P11.1. */
internal object CinemanaStorage {
    const val ROOT_NAME = "cn"
    const val LEGACY_ROOT_NAME = "Cinemana"

    val root: File get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), ROOT_NAME)
    val location: Uri get() = Uri.fromFile(root)
    val legacyLocation: Uri get() = Uri.fromFile(File(Environment.getExternalStorageDirectory(), LEGACY_ROOT_NAME))

    fun directRoot(uri: Uri): File? = when (uri) {
        location -> root
        legacyLocation -> File(Environment.getExternalStorageDirectory(), LEGACY_ROOT_NAME)
        else -> null
    }

    @Suppress("DEPRECATION")
    fun supportsDirectAccess(context: Context): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 30) Manifest.permission.MANAGE_EXTERNAL_STORAGE
            else Manifest.permission.WRITE_EXTERNAL_STORAGE
        return context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.contains(permission) == true
    }

    fun allowed(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }
}

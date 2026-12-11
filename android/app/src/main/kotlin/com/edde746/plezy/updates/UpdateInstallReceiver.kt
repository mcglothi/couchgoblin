package com.edde746.plezy.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.File

/** Finishes PackageInstaller's confirmation flow and clears the cached APK once it has a terminal answer. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val apk = intent.getStringExtra(EXTRA_APK)?.let(::File)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let(context::startActivity)
            else -> apk?.delete()
        }
    }

    companion object { const val EXTRA_APK = "com.edde746.plezy.update.APK" }
}

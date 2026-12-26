package com.companion.cc.ui.onboarding

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val GUIDE_PREFS = "sylora_onboarding"
private const val COMPLETED = "completed"

internal suspend fun needsFirstRunGuide(context: Context, hasDeepLink: Boolean): Boolean = withContext(Dispatchers.IO) {
    val completed = context.getSharedPreferences(GUIDE_PREFS, Context.MODE_PRIVATE).getBoolean(COMPLETED, false)
    if (completed || hasDeepLink) return@withContext false
    val info = try {
        context.packageManager.getPackageInfo(context.packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        return@withContext false
    }
    shouldOfferGuide(completed, info.firstInstallTime, info.lastUpdateTime, hasDeepLink)
}

internal fun finishFirstRunGuide(context: Context) {
    context.getSharedPreferences(GUIDE_PREFS, Context.MODE_PRIVATE).edit().putBoolean(COMPLETED, true).apply()
}

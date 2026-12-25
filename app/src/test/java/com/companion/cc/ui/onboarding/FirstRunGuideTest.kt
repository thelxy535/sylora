package com.companion.cc.ui.onboarding

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FirstRunGuideTest {
    @Test fun notificationDoesNotConsumeFirstVisitAndSkipPersists() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val packages = context.packageManager
        @Suppress("DEPRECATION")
        val info = packages.getPackageInfo(context.packageName, 0)
        info.firstInstallTime = 100L
        info.lastUpdateTime = 100L
        shadowOf(packages).installPackage(info)
        assertFalse(needsFirstRunGuide(context, hasDeepLink = true))
        assertTrue(needsFirstRunGuide(context, hasDeepLink = false))
        finishFirstRunGuide(context)
        assertFalse(needsFirstRunGuide(context.applicationContext, hasDeepLink = false))
    }
}

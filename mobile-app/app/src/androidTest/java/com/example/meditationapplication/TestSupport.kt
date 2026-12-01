package com.example.meditationapplication

import android.Manifest
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.ExternalResource

/** Android 17+: без цього дозволу запити до локального сервера блокуються. */
class LocalNetworkRule : ExternalResource() {
    override fun before() {
        if (Build.VERSION.SDK_INT < 37) return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(
            instrumentation.targetContext.packageName,
            Manifest.permission.ACCESS_LOCAL_NETWORK,
        )
    }
}

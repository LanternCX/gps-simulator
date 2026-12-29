package io.github.lantercx.gpssimulator.xposed

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Isolated Xposed/LSPosed/Vector entry point.
 * Strictly scopes only to system processes ("android" and "com.android.phone").
 * Target business app processes are never hooked or injected.
 */
class XposedEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            when (lpparam.packageName) {
                "android" -> {
                    XposedBridge.log("$TAG: attaching to system_server (android)")
                    SystemServerHooks.init(lpparam.classLoader)
                }

                "com.android.phone" -> {
                    XposedBridge.log("$TAG: attaching to phone process (com.android.phone)")
                    PhoneProcessHooks.init(lpparam.classLoader)
                }
            }
        } catch (t: Throwable) {
            // Fail-open: never crash host system process during boot or package load
            XposedBridge.log("$TAG: handleLoadPackage error (${lpparam.packageName}): ${t.javaClass.simpleName}")
        }
    }

    companion object {
        const val TAG = "GpsSimulatorXposed"
    }
}

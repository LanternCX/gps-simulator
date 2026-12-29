package io.github.lantercx.gpssimulator.xposed

import android.os.Binder
import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.lantercx.gpssimulator.model.TargetUidFilter
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * com.android.phone hooks (PhoneInterfaceManager in packages/services/Telephony).
 * Filters cell info queries strictly for user-selected targetUids (always >= 10000)
 * ONLY when simulation is active. Core system/telephony/UI UIDs are never touched.
 */
object PhoneProcessHooks {
    private val initialized = AtomicBoolean(false)

    fun init(classLoader: ClassLoader) {
        if (!initialized.compareAndSet(false, true)) return
        SnapshotClient.ensureStarted("phone")

        try {
            val pimClass = XposedHelpers.findClassIfExists(
                "com.android.phone.PhoneInterfaceManager",
                classLoader
            ) ?: run {
                XposedBridge.log("${XposedEntry.TAG}: PhoneInterfaceManager not found, skipping (fail-open)")
                return
            }

            // getAllCellInfo(String callingPackage, String callingFeatureId) -> List<CellInfo>
            val allCellHooks = XposedBridge.hookAllMethods(pimClass, "getAllCellInfo", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        if (shouldFilterCurrentCaller()) {
                            param.result = Collections.emptyList<Any>()
                        }
                    } catch (_: Throwable) {
                    }
                }
            })

            // getCellLocation(String callingPackage, String callingFeatureId) -> CellIdentity / Bundle
            val cellLocHooks = XposedBridge.hookAllMethods(pimClass, "getCellLocation", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        if (shouldFilterCurrentCaller()) {
                            param.result = null
                        }
                    } catch (_: Throwable) {
                    }
                }
            })

            // requestCellInfoUpdate / requestCellInfoUpdateInternal -> invoke callback with empty list
            val requestCellHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    try {
                        if (!shouldFilterCurrentCaller()) return
                        val cb = param.args.firstOrNull { arg ->
                            arg != null && arg.javaClass.interfaces.any {
                                it.name.contains("ICellInfoCallback")
                            }
                        }
                        if (cb != null) {
                            runCatching {
                                XposedHelpers.callMethod(cb, "onCellInfo", Collections.emptyList<Any>())
                            }
                            param.result = null
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            val reqHooks = XposedBridge.hookAllMethods(pimClass, "requestCellInfoUpdate", requestCellHook)
            val reqIntHooks = XposedBridge.hookAllMethods(pimClass, "requestCellInfoUpdateInternal", requestCellHook)

            XposedBridge.log(
                "${XposedEntry.TAG}: PhoneInterfaceManager hooks installed " +
                    "(getAllCellInfo=${allCellHooks.size}, getCellLocation=${cellLocHooks.size}, " +
                    "requestCellInfoUpdate=${reqHooks.size}, requestCellInfoUpdateInternal=${reqIntHooks.size})"
            )
        } catch (t: Throwable) {
            XposedBridge.log("${XposedEntry.TAG}: PhoneProcessHooks disabled (fail-open): ${t.javaClass.simpleName}")
        }
    }

    private fun shouldFilterCurrentCaller(): Boolean {
        val snapshot = SnapshotClient.activeSnapshotOrNull() ?: return false
        val callingUid = Binder.getCallingUid()
        return TargetUidFilter.shouldFilter(callingUid, snapshot, SystemClock.elapsedRealtime())
    }
}

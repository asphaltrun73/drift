package app.drift.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.lang.reflect.Method

/**
 * Bridge to the Walkman's own sound engine (DSEE Ultimate, ClearAudio+, DC Phase Linearizer …).
 *
 * Sony's sound settings app doesn't process audio itself: it calls the system service
 * IzmAudioManager (package com.sony.walkman.izmaudiomanager, exported, no permission). Its AIDL
 * interface classes ship inside Sony's sound app, so we load them from that app at runtime and call
 * the same methods. Nothing here is a public API: if a firmware update changes it, [available]
 * becomes false and the app falls back to opening Sony's own sound settings.
 */
class SonySound(private val context: Context) {
    var available by mutableStateOf(false)
        private set
    /** Bumps whenever values are re-read, so Compose re-reads getters. */
    var version by mutableStateOf(0)
        private set

    private var service: Any? = null
    private var methods: Map<String, Method> = emptyMap()
    private var loader: ClassLoader? = null

    fun connect(onReady: () -> Unit = {}) {
        runCatching {
            val sonyApp = context.createPackageContext(SOUND_APP, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY)
            val stub = sonyApp.classLoader.loadClass("$IFACE\$Stub")
            val asInterface = stub.getMethod("asInterface", IBinder::class.java)
            val intent = Intent(IFACE_ACTION).setPackage(SERVICE_PKG)
            context.bindService(intent, object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    runCatching {
                        val svc = asInterface.invoke(null, binder)
                        val iface = sonyApp.classLoader.loadClass(IFACE)
                        service = svc
                        loader = sonyApp.classLoader
                        methods = iface.methods.associateBy { "${it.name}/${it.parameterCount}" }
                        available = true
                        version++
                        onReady()
                    }.onFailure { Log.w(TAG, "IzmAudioManager interface not usable", it) }
                }
                override fun onServiceDisconnected(name: ComponentName) { available = false; service = null }
            }, Context.BIND_AUTO_CREATE)
        }.onFailure { Log.w(TAG, "Sony sound engine not reachable", it) }
    }

    /** Calls a no-argument getter, e.g. "getEnabledDseeAi". Null if unavailable or refused. */
    fun get(name: String): Any? = call(name)

    /** Calls a one-argument setter, e.g. ("setEnabledDseeAi", true). Returns true if accepted. */
    fun set(name: String, value: Any): Boolean = (runCatching { call(name, value); true }.getOrDefault(false)).also { version++ }

    private fun call(name: String, vararg args: Any): Any? {
        val m = methods["$name/${args.size}"] ?: return null
        return runCatching { m.invoke(service, *args) }.onFailure { Log.w(TAG, "$name failed", it.cause ?: it) }.getOrNull()
    }

    /** Diagnostics: every method with its signature, and the value of each simple getter. */
    fun dump() {
        for ((_, m) in methods.toSortedMap()) {
            val sig = "${m.returnType.simpleName} ${m.name}(${m.parameterTypes.joinToString { it.simpleName }})"
            val v = if (m.parameterCount == 0 && m.name.startsWith("get") && m.returnType != Void.TYPE) " = ${runCatching { m.invoke(service) }.getOrElse { "!" + (it.cause ?: it).javaClass.simpleName }}" else ""
            Log.i(TAG, "Izm: $sig$v")
        }
        for (cn in listOf("com.sony.walkman.soundeffectapp.defs.AudioManagerEnum\$DcPhase", "com.sony.walkman.soundeffectapp.defs.VinylProcessorType")) {
            runCatching {
                val c = loader!!.loadClass(cn)
                for (e in c.enumConstants ?: emptyArray()) {
                    val fields = c.declaredFields.filter { !it.isEnumConstant && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                        .joinToString { f -> f.isAccessible = true; "${f.name}=${f.get(e)}" }
                    Log.i(TAG, "Enum ${c.simpleName}.${(e as Enum<*>).name} ord=${e.ordinal} $fields")
                }
            }.onFailure { Log.w(TAG, "enum $cn", it) }
        }
    }

    companion object {
        private const val TAG = "Drift"
        const val SOUND_APP = "com.sony.walkman.soundeffectapp"
        const val SERVICE_PKG = "com.sony.walkman.izmaudiomanager"
        const val IFACE = "com.sony.walkman.izmaudiomanager.IIzmAudioManager"
        const val IFACE_ACTION = "com.sony.walkman.izmaudiomanager.IzmAudioManager"
    }
}

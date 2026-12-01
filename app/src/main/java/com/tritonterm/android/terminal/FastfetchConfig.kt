package com.tritonterm.android.terminal

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.system.Os
import com.tritonterm.android.BuildConfig
import com.tritonterm.android.R
import java.io.File
import java.util.concurrent.TimeUnit
import org.json.JSONObject

internal object FastfetchConfig {
    const val CONFIG_ASSET = "fastfetch/config.jsonc"
    private const val DEVICE_INFO_ASSET = "fastfetch/device-info.sh"

    fun install(context: Context, configRoot: File) {
        val directory = File(configRoot, "fastfetch")
        check(directory.mkdirs() || directory.isDirectory) {
            "Could not create TritonTerm config directory: $directory"
        }

        val socName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            socMarketingName(Build.SOC_MODEL)
        } else {
            null
        }
        val soc = if (socName == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            deviceName(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
        } else {
            ""
        }
        val bootEpoch = (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 1_000L
        val values = mapOf(
            "device" to deviceName(Build.MANUFACTURER, Build.MODEL),
            "soc" to soc,
            "desktop-environment" to androidDesktopEnvironment(
                Build.MANUFACTURER, Build.VERSION.INCREMENTAL, ::readAndroidProperty
            ),
            "android-kernel" to Os.uname().release,
            "boot-epoch" to bootEpoch.toString(),
            "terminal" to "TritonTerm ${BuildConfig.VERSION_NAME}"
        )
        values.forEach { (name, value) ->
            File(directory, name).writeText(if (value.isBlank()) "" else "$value\n")
        }
        context.assets.open(DEVICE_INFO_ASSET).use { source ->
            File(configRoot, DEVICE_INFO_ASSET).outputStream().use { destination -> source.copyTo(destination) }
        }
        context.resources.openRawResource(R.drawable.triton_trident).use { source ->
            File(directory, "trident.png").outputStream().use { destination -> source.copyTo(destination) }
        }
        val config = context.assets.open(CONFIG_ASSET).bufferedReader().use { it.readText() }
        File(configRoot, CONFIG_ASSET).writeText(if (socName == null) config else formatCpu(config, socName))
    }

    internal fun socMarketingName(model: String?): String? = when (model?.trim()?.uppercase()) {
        "SM7435", "SM7435-AB" -> "Snapdragon 7s Gen 2"
        else -> null
    }

    private fun formatCpu(config: String, name: String): String {
        val parsed = JSONObject(config)
        val modules = parsed.getJSONArray("modules")
        for (index in 0 until modules.length()) {
            val module = modules.optJSONObject(index) ?: continue
            if (module.optString("type") == "cpu") {
                module.put("format", "$name ({cores-logical}){?freq-max} @ {freq-max}{?}")
                break
            }
        }
        return parsed.toString(2) + "\n"
    }

    internal fun androidDesktopEnvironment(
        manufacturer: String,
        firmwareVersion: String,
        readProperty: (String) -> String
    ): String {
        if (manufacturer.trim().lowercase() in setOf("xiaomi", "redmi", "poco")) {
            val hyperos = sequenceOf(
                { readProperty("ro.mi.os.version.incremental") },
                { firmwareVersion },
                { readProperty("ro.mi.os.version.name") }
            ).map { it() }.firstOrNull { it.startsWith("OS") && it.getOrNull(2)?.isDigit() == true }
            if (hyperos != null) return "HyperOS ${hyperos.removePrefix("OS")}"

            val miui = readProperty("ro.miui.ui.version.name")
            if (miui.isNotBlank()) {
                val version = firmwareVersion.takeIf { it.startsWith("V") } ?: miui
                return "MIUI ${version.removePrefix("V")}"
            }
        }
        return "Android System UI"
    }

    private fun readAndroidProperty(name: String): String = runCatching {
        val process = ProcessBuilder("/system/bin/getprop", name).redirectErrorStream(true).start()
        if (process.waitFor(250, TimeUnit.MILLISECONDS) && process.exitValue() == 0) {
            process.inputStream.bufferedReader().use { it.readLine().orEmpty().trim() }
        } else {
            process.destroyForcibly()
            ""
        }
    }.getOrDefault("")

    private fun deviceName(manufacturer: String?, model: String?): String {
        val maker = manufacturer.orEmpty().trim().takeUnless { it.equals(Build.UNKNOWN, ignoreCase = true) }.orEmpty()
        val name = model.orEmpty().trim().takeUnless { it.equals(Build.UNKNOWN, ignoreCase = true) }.orEmpty()
        if (name.isEmpty() || maker.isEmpty()) return name
        if (name.equals(maker, ignoreCase = true) || name.startsWith("$maker ", ignoreCase = true)) return name
        return "$maker $name"
    }
}

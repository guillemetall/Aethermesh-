package com.aethermesh.app.util

import android.Manifest
import android.app.Activity
import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Helper for battery optimization exemptions, background location checks,
 * OEM restrictive ROM autostart settings (Xiaomi/HyperOS, Samsung, Huawei, Oppo/OnePlus/Vivo),
 * and modern Android 13+ per-app locale selection.
 */
object PowerAndRomHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun hasBackgroundLocation(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching {
            context.startActivity(directIntent)
            true
        }.getOrDefault(false)
        if (!started) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    fun openAppDetailsSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    fun detectedRomLabel(): String {
        val mfg = Build.MANUFACTURER.lowercase()
        return when {
            mfg.contains("xiaomi") || mfg.contains("redmi") || mfg.contains("poco") -> "Xiaomi / HyperOS"
            mfg.contains("samsung") -> "Samsung OneUI"
            mfg.contains("huawei") || mfg.contains("honor") -> "Huawei / Honor EMUI"
            mfg.contains("oppo") || mfg.contains("realme") || mfg.contains("oneplus") -> "ColorOS / OxygenOS"
            mfg.contains("vivo") -> "Vivo FuntouchOS"
            mfg.contains("asus") -> "ASUS ZenUI"
            else -> Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        }
    }

    fun openRomAutostartSettings(context: Context) {
        val candidates = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")),
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            Intent().setComponent(ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity"))
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (resolved != null) {
                val ok = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (ok) return
            }
        }
        openAppDetailsSettings(context)
    }

    private const val PREFS_LANGUAGE = "aethermesh_locale_prefs"
    private const val KEY_LANGUAGE_TAG = "app_language_tag"

    data class AppLanguageOption(val tag: String, val nativeLabel: String)

    val supportedLanguages = listOf(
        AppLanguageOption("", ""), // System default (label loaded from R.string.language_system_default)
        AppLanguageOption("es", "Español"),
        AppLanguageOption("en", "English"),
        AppLanguageOption("pt", "Português"),
        AppLanguageOption("fr", "Français"),
        AppLanguageOption("de", "Deutsch"),
        AppLanguageOption("it", "Italiano")
    )

    fun getSelectedLanguageTag(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            val appLocales = lm?.applicationLocales
            if (appLocales != null) {
                return if (appLocales.isEmpty) "" else (appLocales.get(0)?.language ?: "")
            }
        }
        return context.getSharedPreferences(PREFS_LANGUAGE, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, "") ?: ""
    }

    fun setAppLanguage(context: Context, languageTag: String) {
        val cleanTag = languageTag.trim().lowercase()
        context.getSharedPreferences(PREFS_LANGUAGE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE_TAG, cleanTag)
            .apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            if (lm != null) {
                runCatching {
                    lm.applicationLocales = if (cleanTag.isEmpty()) {
                        LocaleList.getEmptyLocaleList()
                    } else {
                        LocaleList.forLanguageTags(cleanTag)
                    }
                    return
                }
            }
        }

        val targetLocale = if (cleanTag.isEmpty()) {
            android.content.res.Resources.getSystem().configuration.locales.get(0) ?: Locale.getDefault()
        } else {
            Locale.forLanguageTag(cleanTag)
        }
        Locale.setDefault(targetLocale)
        (context as? Activity)?.recreate()
    }

    fun wrapLocaleContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val savedTag = base.getSharedPreferences(PREFS_LANGUAGE, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, "") ?: ""
        if (savedTag.isBlank()) return base
        val locale = Locale.forLanguageTag(savedTag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    fun openLanguageSettings(context: Context, languageTag: String? = null) {
        if (languageTag != null) {
            setAppLanguage(context, languageTag)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val perApp = Intent(Settings.ACTION_APP_LOCALE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(perApp); true }.getOrDefault(false)) return
        }
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_LOCALE_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    private const val PREFS_LINKS = "aethermesh_links_prefs"
    private const val KEY_UPDATES_URL = "updates_https_url"
    private const val KEY_KOFI_URL = "kofi_https_url"

    fun isValidHttpsUrl(raw: String?): Boolean {
        val clean = raw?.trim() ?: return false
        if (clean.isEmpty() || clean.length > 512) return false
        return runCatching {
            val uri = java.net.URI(clean)
            uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.host.contains('.') &&
                uri.userInfo == null
        }.getOrDefault(false)
    }

    fun getUpdatesUrl(context: Context, defaultFromRes: String = ""): String {
        val saved = context.getSharedPreferences(PREFS_LINKS, Context.MODE_PRIVATE)
            .getString(KEY_UPDATES_URL, "")
            .orEmpty()
        return if (isValidHttpsUrl(saved)) saved else defaultFromRes.trim().takeIf { isValidHttpsUrl(it) }.orEmpty()
    }

    fun saveUpdatesUrl(context: Context, url: String): Boolean {
        val clean = url.trim()
        if (!isValidHttpsUrl(clean)) return false
        context.getSharedPreferences(PREFS_LINKS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_UPDATES_URL, clean)
            .apply()
        return true
    }

    fun getKofiUrl(context: Context, defaultFromRes: String = ""): String {
        val saved = context.getSharedPreferences(PREFS_LINKS, Context.MODE_PRIVATE)
            .getString(KEY_KOFI_URL, "")
            .orEmpty()
        return if (isValidHttpsUrl(saved)) saved else defaultFromRes.trim().takeIf { isValidHttpsUrl(it) }.orEmpty()
    }

    fun saveKofiUrl(context: Context, url: String): Boolean {
        val clean = url.trim()
        if (!isValidHttpsUrl(clean)) return false
        context.getSharedPreferences(PREFS_LINKS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_KOFI_URL, clean)
            .apply()
        return true
    }

    fun openExternalHttpsUrl(context: Context, url: String): Boolean {
        val clean = url.trim()
        if (!isValidHttpsUrl(clean)) return false
        return runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            true
        }.onFailure { err ->
            ErrorLogStore.recordWarn("ExternalLink", "Failed opening HTTPS link", err)
        }.getOrDefault(false)
    }

    sealed class GitHubReleaseCheckResult {
        data class UpdateAvailable(val tagName: String, val releaseUrl: String, val notes: String) : GitHubReleaseCheckResult()
        data class UpToDate(val latestTag: String, val releaseUrl: String) : GitHubReleaseCheckResult()
        data class NoReleasesYet(val releasesUrl: String) : GitHubReleaseCheckResult()
        data class NetworkUnavailable(val fallbackUrl: String) : GitHubReleaseCheckResult()
    }

    private val GITHUB_SEGMENT_REGEX = Regex("^[A-Za-z0-9_.-]+$")

    fun githubLatestReleaseApiUrl(httpsUrl: String): String? {
        if (!isValidHttpsUrl(httpsUrl)) return null
        return runCatching {
            val uri = java.net.URI(httpsUrl.trim())
            val host = uri.host?.lowercase() ?: return null
            if (host != "github.com" && host != "www.github.com") return null
            val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
            if (segments.size < 2) return null
            val owner = segments[0]
            val repo = segments[1].removeSuffix(".git")
            if (!GITHUB_SEGMENT_REGEX.matches(owner) || !GITHUB_SEGMENT_REGEX.matches(repo)) return null
            "https://api.github.com/repos/$owner/$repo/releases/latest"
        }.getOrNull()
    }

    fun isRemoteVersionNewer(remoteTag: String, localVersion: String): Boolean {
        fun parseParts(raw: String): List<Int> {
            val cleaned = raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('-')
                .substringBefore('+')
            if (cleaned.isEmpty()) return emptyList()
            return cleaned.split('.').map { part ->
                part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
        }
        val remote = parseParts(remoteTag)
        val local = parseParts(localVersion)
        if (remote.isEmpty()) return false
        val maxLen = maxOf(remote.size, local.size)
        for (i in 0 until maxLen) {
            val r = remote.getOrElse(i) { 0 }
            val l = local.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    fun checkLatestGitHubRelease(updatesPageUrl: String, installedVersion: String): GitHubReleaseCheckResult {
        val cleanUrl = updatesPageUrl.trim()
        val apiUrl = githubLatestReleaseApiUrl(cleanUrl)
            ?: return GitHubReleaseCheckResult.NetworkUnavailable(cleanUrl)
        return runCatching {
            val conn = (java.net.URL(apiUrl).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AetherMesh-Android/$installedVersion")
            }
            try {
                val code = conn.responseCode
                if (code == 404) {
                    return GitHubReleaseCheckResult.NoReleasesYet(cleanUrl)
                }
                if (code !in 200..299) {
                    return GitHubReleaseCheckResult.NetworkUnavailable(cleanUrl)
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = org.json.JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val htmlUrl = json.optString("html_url", "").trim().takeIf { isValidHttpsUrl(it) } ?: cleanUrl
                val notes = json.optString("body", "").trim().take(420)
                if (tag.isNotEmpty() && isRemoteVersionNewer(tag, installedVersion)) {
                    GitHubReleaseCheckResult.UpdateAvailable(tag, htmlUrl, notes)
                } else {
                    GitHubReleaseCheckResult.UpToDate(tag.ifEmpty { installedVersion }, htmlUrl)
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            GitHubReleaseCheckResult.NetworkUnavailable(cleanUrl)
        }
    }

    private const val PREFS_ONBOARDING = "aethermesh_onboarding_prefs"
    private const val KEY_MINIGUIDE_SEEN = "miniguide_seen_v1"

    fun hasSeenMiniGuide(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_ONBOARDING, Context.MODE_PRIVATE)
            .getBoolean(KEY_MINIGUIDE_SEEN, false)
    }

    fun markMiniGuideSeen(context: Context) {
        context.getSharedPreferences(PREFS_ONBOARDING, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MINIGUIDE_SEEN, true)
            .apply()
    }
}

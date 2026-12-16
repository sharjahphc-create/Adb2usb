package com.example.usb

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.io.File

/**
 * Represents a launchable app installed on Phone A whose APK file(s) can be streamed directly
 * to Phone B over ADB (supporting both single APKs and App Bundle split APKs).
 */
data class LocalInstalledApp(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val apkFiles: List<File>,
    val totalSizeBytes: Long,
) {
    val isSplitApk: Boolean get() = apkFiles.size > 1
}

object LocalAppExtractor {

    fun loadLaunchableApps(context: Context): List<LocalInstalledApp> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)

        val seenPackages = LinkedHashSet<String>()
        val results = mutableListOf<LocalInstalledApp>()

        for (info in resolved) {
            val appInfo = info.activityInfo?.applicationInfo ?: continue
            val pkg = appInfo.packageName
            if (!seenPackages.add(pkg)) continue

            val files = collectApkFiles(appInfo)
            if (files.isEmpty()) continue

            val totalBytes = files.sumOf { it.length() }
            if (totalBytes <= 0L) continue

            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: pkg

            val versionName = runCatching {
                pm.getPackageInfo(pkg, 0).versionName
            }.getOrNull().orEmpty()

            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

            results.add(
                LocalInstalledApp(
                    packageName = pkg,
                    appName = label,
                    versionName = versionName,
                    isSystemApp = isSystem,
                    apkFiles = files,
                    totalSizeBytes = totalBytes,
                ),
            )
        }

        return results.sortedBy { it.appName.lowercase() }
    }

    private fun collectApkFiles(appInfo: ApplicationInfo): List<File> {
        val paths = mutableListOf<String>()
        appInfo.sourceDir?.let { paths.add(it) }
        appInfo.splitSourceDirs?.forEach { paths.add(it) }

        return paths
            .distinct()
            .map { File(it) }
            .filter { it.exists() && it.canRead() && it.length() > 0L }
    }
}

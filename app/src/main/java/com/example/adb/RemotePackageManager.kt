package com.example.adb

data class RemotePackageEntry(
    val packageName: String,
    val apkPath: String,
    val isUserApp: Boolean,
)

enum class RemotePackageFilter {
    USER_APPS,
    SYSTEM_APPS,
    ALL_APPS,
}

data class RemotePackageActionResult(
    val packageName: String,
    val actionLabel: String,
    val succeeded: Boolean,
    val rawOutput: String,
)

/**
 * Manages apps installed on Phone B over an active [AdbClient] session.
 */
object RemotePackageManager {

    private val SAFE_PACKAGE_REGEX = Regex("^[A-Za-z0-9._]+$")

    suspend fun listPackages(
        client: AdbClient,
        filter: RemotePackageFilter,
    ): List<RemotePackageEntry> {
        val userFlag = when (filter) {
            RemotePackageFilter.USER_APPS -> "-3"
            RemotePackageFilter.SYSTEM_APPS -> "-s"
            RemotePackageFilter.ALL_APPS -> ""
        }
        val cmd = if (userFlag.isEmpty()) "pm list packages -f" else "pm list packages $userFlag -f"
        val raw = client.executeShellCommand(cmd, timeoutMs = 20_000L)
        return parsePackageList(raw, isUserDefault = filter == RemotePackageFilter.USER_APPS)
    }

    suspend fun uninstallPackage(
        client: AdbClient,
        packageName: String,
        forCurrentUserOnly: Boolean = false,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        val cmd = if (forCurrentUserOnly) {
            "pm uninstall --user 0 $packageName"
        } else {
            "pm uninstall $packageName"
        }
        val output = client.executeShellCommand(cmd, timeoutMs = 30_000L).trim()
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = if (forCurrentUserOnly) "Uninstall (user 0)" else "Uninstall",
            succeeded = AdbClient.isPackageSuccess(output),
            rawOutput = output.ifEmpty { "(no output)" },
        )
    }

    suspend fun clearPackageData(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        val output = client.executeShellCommand("pm clear $packageName", timeoutMs = 20_000L).trim()
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Clear data",
            succeeded = AdbClient.isPackageSuccess(output),
            rawOutput = output.ifEmpty { "(no output)" },
        )
    }

    suspend fun forceStopPackage(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        val output = client.executeShellCommand("am force-stop $packageName", timeoutMs = 15_000L).trim()
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Force stop",
            succeeded = !output.contains("Error", ignoreCase = true) &&
                !output.contains("Exception", ignoreCase = true),
            rawOutput = output.ifEmpty { "Stopped $packageName" },
        )
    }

    suspend fun launchPackage(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        val output = client.executeShellCommand(
            "monkey -p $packageName -c android.intent.category.LAUNCHER 1",
            timeoutMs = 15_000L,
        ).trim()
        val succeeded = output.contains("Events injected: 1", ignoreCase = true) ||
            (!output.contains("No activities found", ignoreCase = true) &&
                !output.contains("Error", ignoreCase = true))
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Launch",
            succeeded = succeeded,
            rawOutput = output.ifEmpty { "Launched $packageName" },
        )
    }

    internal fun parsePackageList(
        rawOutput: String,
        isUserDefault: Boolean,
    ): List<RemotePackageEntry> {
        val entries = mutableListOf<RemotePackageEntry>()
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("package:")) continue
            val body = trimmed.removePrefix("package:")
            val lastEq = body.lastIndexOf('=')
            val pkg: String
            val path: String
            if (lastEq > 0) {
                path = body.substring(0, lastEq)
                pkg = body.substring(lastEq + 1).trim()
            } else {
                path = ""
                pkg = body.trim()
            }
            if (pkg.isEmpty()) continue
            val inferredUser = isUserDefault || path.startsWith("/data/app")
            entries.add(
                RemotePackageEntry(
                    packageName = pkg,
                    apkPath = path,
                    isUserApp = inferredUser,
                ),
            )
        }
        return entries.sortedBy { it.packageName.lowercase() }
    }

    private fun validatePackageName(packageName: String) {
        require(SAFE_PACKAGE_REGEX.matches(packageName)) {
            "Invalid Android package name: $packageName"
        }
    }
}

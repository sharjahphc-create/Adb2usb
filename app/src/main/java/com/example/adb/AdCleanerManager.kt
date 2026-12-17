package com.example.adb

enum class DebloatItemStatus {
    ACTIVE,
    DISABLED,
    REMOVED_FOR_USER,
}

data class DebloatPackageEntry(
    val packageName: String,
    val status: DebloatItemStatus,
    val classification: DebloatClassification,
) {
    val isProtected: Boolean get() = classification.safety == DebloatSafety.PROTECTED
    val isRecommendedBloat: Boolean
        get() = classification.safety == DebloatSafety.OEM_ADS ||
            classification.safety == DebloatSafety.SAFE_BLOAT
}

data class ForegroundAppInfo(
    val packageName: String,
    val activityName: String?,
    val rawLine: String,
)

data class OverlaySuspect(
    val packageName: String,
    val isUserApp: Boolean,
    val classification: DebloatClassification,
)

enum class PrivateDnsPreset(
    val hostname: String?,
) {
    ADGUARD("dns.adguard-dns.com"),
    MULLVAD("adblock.dns.mullvad.net"),
    AUTOMATIC(null),
}

data class PrivateDnsStatus(
    val mode: String,
    val specifier: String,
) {
    val activePreset: PrivateDnsPreset?
        get() = when {
            mode.equals("hostname", ignoreCase = true) &&
                specifier.equals(PrivateDnsPreset.ADGUARD.hostname, ignoreCase = true) -> PrivateDnsPreset.ADGUARD
            mode.equals("hostname", ignoreCase = true) &&
                specifier.equals(PrivateDnsPreset.MULLVAD.hostname, ignoreCase = true) -> PrivateDnsPreset.MULLVAD
            mode.equals("opportunistic", ignoreCase = true) ||
                mode.equals("off", ignoreCase = true) ||
                mode.isBlank() ||
                mode.equals("null", ignoreCase = true) -> PrivateDnsPreset.AUTOMATIC
            else -> null
        }

    val summaryText: String
        get() = when {
            mode.equals("hostname", ignoreCase = true) && specifier.isNotBlank() && specifier != "null" ->
                "Custom ($specifier)"
            mode.equals("off", ignoreCase = true) -> "Off"
            else -> "Automatic (Default)"
        }
}

/**
 * Pure-Kotlin ADB shell controller for Safe Debloating, Restore, Pop-Up Ad Hunting,
 * Overlay Permission auditing (`SYSTEM_ALERT_WINDOW`), and Private DNS Ad Filtering.
 */
object AdCleanerManager {

    private val SAFE_PACKAGE_REGEX = Regex("^[A-Za-z0-9._]+$")
    private val WINDOW_COMPONENT_REGEX = Regex("""([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)/([A-Za-z0-9_.$]+)""")
    private val APPOPS_PKG_REGEX = Regex("""^([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)$""")

    suspend fun loadDebloatPackages(client: AdbClient): List<DebloatPackageEntry> {
        val activeSystemRaw = client.executeShellCommand("pm list packages -s", timeoutMs = 20_000L)
        val disabledRaw = client.executeShellCommand("pm list packages -d", timeoutMs = 20_000L)
        val allIncludingUninstalledRaw = client.executeShellCommand("pm list packages -s -u", timeoutMs = 20_000L)

        val activeSystem = parseSimplePackageSet(activeSystemRaw)
        val disabled = parseSimplePackageSet(disabledRaw)
        val allSystemIncludingRemoved = parseSimplePackageSet(allIncludingUninstalledRaw)

        return buildDebloatEntries(
            activeSystem = activeSystem,
            disabled = disabled,
            allSystemIncludingRemoved = allSystemIncludingRemoved,
        )
    }

    suspend fun disablePackage(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        guardNotProtected(packageName)
        val output = client.executeShellCommand(
            "pm disable-user --user 0 $packageName",
            timeoutMs = 20_000L,
        ).trim()
        val ok = output.contains("disabled", ignoreCase = true) || AdbClient.isPackageSuccess(output)
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Disable",
            succeeded = ok,
            rawOutput = output.ifEmpty { "(no output)" },
        )
    }

    suspend fun removeForUserZero(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        guardNotProtected(packageName)
        val output = client.executeShellCommand(
            "pm uninstall -k --user 0 $packageName",
            timeoutMs = 25_000L,
        ).trim()
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Remove (user 0)",
            succeeded = AdbClient.isPackageSuccess(output),
            rawOutput = output.ifEmpty { "(no output)" },
        )
    }

    suspend fun restorePackage(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        val installOut = client.executeShellCommand(
            "cmd package install-existing $packageName",
            timeoutMs = 20_000L,
        ).trim()
        val enableOut = client.executeShellCommand(
            "pm enable $packageName",
            timeoutMs = 20_000L,
        ).trim()
        val combined = listOf(installOut, enableOut).filter { it.isNotBlank() }.joinToString(" | ")
        val ok = installOut.contains("installed", ignoreCase = true) ||
            enableOut.contains("enabled", ignoreCase = true) ||
            AdbClient.isPackageSuccess(installOut)
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Restore",
            succeeded = ok,
            rawOutput = combined.ifEmpty { "(no output)" },
        )
    }

    /**
     * Inspects Phone B's current focused window / resumed activity to catch whichever app
     * is displaying a pop-up ad on screen right now.
     */
    suspend fun detectForegroundApp(client: AdbClient): ForegroundAppInfo? {
        val raw = client.executeShellCommand(
            "dumpsys window 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -n 6; " +
                "dumpsys activity activities 2>/dev/null | grep -E 'topResumedActivity|mResumedActivity' | head -n 4",
            timeoutMs = 15_000L,
        )
        return parseForegroundApp(raw)
    }

    /**
     * Finds apps on Phone B currently granted `SYSTEM_ALERT_WINDOW` ("Display over other apps"),
     * prioritizing third-party user apps (the #1 source of rogue full-screen pop-up ads).
     */
    suspend fun scanOverlaySuspects(client: AdbClient): List<OverlaySuspect> {
        val userRaw = client.executeShellCommand("pm list packages -3", timeoutMs = 15_000L)
        val userPackages = parseSimplePackageSet(userRaw)

        // Android 10+ fast query
        val queryRaw = client.executeShellCommand(
            "appops query-op --user 0 SYSTEM_ALERT_WINDOW allow",
            timeoutMs = 15_000L,
        )
        var allowedPackages = parseAppOpsQueryOutput(queryRaw)

        // Fallback for older Android versions where `appops query-op` isn't available
        if (allowedPackages.isEmpty() && (queryRaw.contains("Unknown", ignoreCase = true) || queryRaw.isBlank())) {
            val fallbackRaw = client.executeShellCommand(
                "dumpsys appops 2>/dev/null | grep -E 'Package |SYSTEM_ALERT_WINDOW'",
                timeoutMs = 20_000L,
            )
            allowedPackages = parseDumpsysAppOpsOverlay(fallbackRaw)
        }

        return allowedPackages
            .filter { pkg ->
                val isUser = pkg in userPackages
                val classification = DebloatCatalog.classify(pkg, isSystemApp = !isUser)
                // Always show user apps with overlay access, plus any non-protected OEM ad app
                isUser || classification.safety == DebloatSafety.OEM_ADS
            }
            .map { pkg ->
                val isUser = pkg in userPackages
                OverlaySuspect(
                    packageName = pkg,
                    isUserApp = isUser,
                    classification = DebloatCatalog.classify(pkg, isSystemApp = !isUser),
                )
            }
            .sortedWith(compareByDescending<OverlaySuspect> { it.isUserApp }.thenBy { it.packageName.lowercase() })
    }

    suspend fun revokeOverlayPermission(
        client: AdbClient,
        packageName: String,
    ): RemotePackageActionResult {
        validatePackageName(packageName)
        val opOut = client.executeShellCommand(
            "appops set $packageName SYSTEM_ALERT_WINDOW deny",
            timeoutMs = 15_000L,
        ).trim()
        client.executeShellCommand("am force-stop $packageName", timeoutMs = 10_000L)
        val succeeded = !opOut.contains("Error", ignoreCase = true) &&
            !opOut.contains("Exception", ignoreCase = true)
        return RemotePackageActionResult(
            packageName = packageName,
            actionLabel = "Block overlays",
            succeeded = succeeded,
            rawOutput = opOut.ifEmpty { "Denied SYSTEM_ALERT_WINDOW & stopped $packageName" },
        )
    }

    suspend fun getPrivateDnsStatus(client: AdbClient): PrivateDnsStatus {
        val raw = client.executeShellCommand(
            "settings get global private_dns_mode; echo '---'; settings get global private_dns_specifier",
            timeoutMs = 10_000L,
        )
        return parsePrivateDnsStatus(raw)
    }

    suspend fun applyPrivateDnsPreset(
        client: AdbClient,
        preset: PrivateDnsPreset,
    ): PrivateDnsStatus {
        val cmd = if (preset.hostname != null) {
            "settings put global private_dns_mode hostname && " +
                "settings put global private_dns_specifier ${preset.hostname}"
        } else {
            "settings put global private_dns_mode opportunistic && " +
                "settings delete global private_dns_specifier"
        }
        client.executeShellCommand(cmd, timeoutMs = 10_000L)
        return getPrivateDnsStatus(client)
    }

    // region Pure Parsers & Builders (Unit-tested)

    internal fun buildDebloatEntries(
        activeSystem: Set<String>,
        disabled: Set<String>,
        allSystemIncludingRemoved: Set<String>,
    ): List<DebloatPackageEntry> {
        val union = (activeSystem + disabled + allSystemIncludingRemoved)
        return union.map { pkg ->
            val status = when {
                pkg in disabled -> DebloatItemStatus.DISABLED
                pkg !in activeSystem && pkg in allSystemIncludingRemoved -> DebloatItemStatus.REMOVED_FOR_USER
                else -> DebloatItemStatus.ACTIVE
            }
            val classification = DebloatCatalog.classify(pkg, isSystemApp = true)
            DebloatPackageEntry(
                packageName = pkg,
                status = status,
                classification = classification,
            )
        }.sortedWith(
            compareBy<DebloatPackageEntry> { safetySortRank(it.classification.safety) }
                .thenBy { it.packageName.lowercase() },
        )
    }

    internal fun parseSimplePackageSet(rawOutput: String): Set<String> {
        val result = LinkedHashSet<String>()
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("package:")) continue
            val pkg = trimmed.removePrefix("package:").trim()
            if (pkg.isNotEmpty() && SAFE_PACKAGE_REGEX.matches(pkg)) {
                result.add(pkg)
            }
        }
        return result
    }

    internal fun parseForegroundApp(rawOutput: String): ForegroundAppInfo? {
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val match = WINDOW_COMPONENT_REGEX.find(trimmed) ?: continue
            val pkg = match.groupValues[1]
            val activity = match.groupValues[2]
            if (pkg == "com.android.systemui" || pkg == "android") continue
            return ForegroundAppInfo(
                packageName = pkg,
                activityName = activity,
                rawLine = trimmed,
            )
        }
        // Fallback if only SystemUI was focused
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            val match = WINDOW_COMPONENT_REGEX.find(trimmed) ?: continue
            return ForegroundAppInfo(
                packageName = match.groupValues[1],
                activityName = match.groupValues[2],
                rawLine = trimmed,
            )
        }
        return null
    }

    internal fun parseAppOpsQueryOutput(rawOutput: String): Set<String> {
        val result = LinkedHashSet<String>()
        for (line in rawOutput.lineSequence()) {
            val token = line.trim()
            if (APPOPS_PKG_REGEX.matches(token)) {
                result.add(token)
            }
        }
        return result
    }

    internal fun parseDumpsysAppOpsOverlay(rawOutput: String): Set<String> {
        val result = LinkedHashSet<String>()
        var currentPackage: String? = null
        val pkgRegex = Regex("""Package\s+([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+):""")
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            val pkgMatch = pkgRegex.find(trimmed)
            if (pkgMatch != null) {
                currentPackage = pkgMatch.groupValues[1]
                continue
            }
            if (
                currentPackage != null &&
                trimmed.contains("SYSTEM_ALERT_WINDOW") &&
                trimmed.contains("allow", ignoreCase = true)
            ) {
                result.add(currentPackage)
            }
        }
        return result
    }

    internal fun parsePrivateDnsStatus(rawOutput: String): PrivateDnsStatus {
        val parts = rawOutput.split("---")
        val mode = parts.getOrNull(0)?.trim()?.takeIf { it != "null" }.orEmpty()
        val specifier = parts.getOrNull(1)?.trim()?.takeIf { it != "null" }.orEmpty()
        return PrivateDnsStatus(mode = mode, specifier = specifier)
    }

    private fun safetySortRank(safety: DebloatSafety): Int = when (safety) {
        DebloatSafety.OEM_ADS -> 0
        DebloatSafety.SAFE_BLOAT -> 1
        DebloatSafety.CAUTION -> 2
        DebloatSafety.UNKNOWN -> 3
        DebloatSafety.PROTECTED -> 4
    }

    private fun guardNotProtected(packageName: String) {
        val classification = DebloatCatalog.classify(packageName, isSystemApp = true)
        require(classification.safety != DebloatSafety.PROTECTED) {
            "$packageName is a protected core Android package and cannot be disabled or removed."
        }
    }

    private fun validatePackageName(packageName: String) {
        require(SAFE_PACKAGE_REGEX.matches(packageName)) {
            "Invalid Android package name: $packageName"
        }
    }
}

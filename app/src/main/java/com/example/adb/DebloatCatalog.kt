package com.example.adb

enum class DebloatSafety {
    OEM_ADS,
    SAFE_BLOAT,
    CAUTION,
    PROTECTED,
    UNKNOWN,
}

data class DebloatClassification(
    val safety: DebloatSafety,
    val label: String?,
    val vendor: String?,
    val description: String?,
)

/**
 * Curated safety catalog for Android system packages, OEM ad pushers, carrier bloatware,
 * and protected core Android components.
 *
 * All ADB debloat operations (`pm disable-user --user 0` and `pm uninstall -k --user 0`)
 * are reversible via `cmd package install-existing` / `pm enable`, while [DebloatSafety.PROTECTED]
 * packages are locked to prevent accidental crashes or bootloops.
 */
object DebloatCatalog {

    private data class Rule(
        val label: String,
        val vendor: String,
        val safety: DebloatSafety,
        val description: String,
    )

    private val EXACT_RULES: Map<String, Rule> = mapOf(
        // region OEM Ads & App-Pushers (Primary sources of system pop-ups)
        "com.miui.msa.global" to Rule("MIUI System Ads (MSA)", "Xiaomi", DebloatSafety.OEM_ADS, "Primary Xiaomi system ad service that pushes ads in menus."),
        "com.miui.systemAdSolution" to Rule("MIUI Ad Solution", "Xiaomi", DebloatSafety.OEM_ADS, "Xiaomi built-in ad network daemon."),
        "com.miui.analytics" to Rule("MIUI Analytics", "Xiaomi", DebloatSafety.OEM_ADS, "Xiaomi telemetry and ad tracking service."),
        "com.miui.daemon" to Rule("MIUI Daemon", "Xiaomi", DebloatSafety.OEM_ADS, "Background telemetry and usage collector."),
        "com.miui.hybrid" to Rule("Xiaomi Quick Apps", "Xiaomi", DebloatSafety.OEM_ADS, "Opens instant ad-heavy web apps without installing."),
        "com.miui.hybrid.accessory" to Rule("Quick Apps Helper", "Xiaomi", DebloatSafety.OEM_ADS, "Companion service for Xiaomi Quick Apps."),
        "com.xiaomi.mipicks" to Rule("Xiaomi GetApps", "Xiaomi", DebloatSafety.OEM_ADS, "OEM app store that sends promotional notifications."),
        "com.miui.android.fashiongallery" to Rule("Wallpaper Carousel", "Xiaomi", DebloatSafety.OEM_ADS, "Lock screen sponsored stories and ads."),
        "com.xiaomi.joyose" to Rule("Xiaomi Joyose", "Xiaomi", DebloatSafety.OEM_ADS, "Promotional/gaming telemetry service."),

        "com.transsion.phoenix" to Rule("Phoenix Browser", "Transsion", DebloatSafety.OEM_ADS, "Preinstalled browser known for frequent ad notifications."),
        "com.transsion.palmstore" to Rule("Palm Store", "Transsion", DebloatSafety.OEM_ADS, "OEM app store that pushes promotional alerts."),
        "com.transsion.aha" to Rule("AHA Games", "Transsion", DebloatSafety.OEM_ADS, "Preinstalled game promotion hub."),
        "com.transsion.trancare" to Rule("Carlcare / TranCare", "Transsion", DebloatSafety.OEM_ADS, "Promotional service app on Infinix/Tecno/Itel."),
        "com.transsion.smartpanel" to Rule("Smart Panel Ads", "Transsion", DebloatSafety.OEM_ADS, "Floating shortcut bar with recommendations."),
        "com.rlk.weathers" to Rule("Preinstalled Weather", "Transsion", DebloatSafety.OEM_ADS, "OEM weather app with ad banners."),

        "com.heytap.market" to Rule("App Market", "Oppo / Realme", DebloatSafety.OEM_ADS, "Preinstalled store with ad notifications."),
        "com.heytap.browser" to Rule("HeyTap Browser", "Oppo / Realme", DebloatSafety.OEM_ADS, "OEM browser with news & ad feeds."),
        "com.heytap.pictorial" to Rule("Lockscreen Magazine", "Oppo / Realme", DebloatSafety.OEM_ADS, "Sponsored lock screen content."),
        "com.nearme.statistics.rom" to Rule("ColorOS Telemetry", "Oppo / Realme", DebloatSafety.OEM_ADS, "Device usage analytics & ad metrics."),
        "com.oplus.ads" to Rule("Oplus Ad Service", "Oppo / OnePlus", DebloatSafety.OEM_ADS, "Built-in OEM advertising SDK."),
        "com.finshell.fin" to Rule("FinShell Pay", "Oppo / Realme", DebloatSafety.OEM_ADS, "Preinstalled finance/loan promo app."),

        "com.vivo.appstore" to Rule("V-Appstore", "Vivo", DebloatSafety.OEM_ADS, "OEM app store with promotional pop-ups."),
        "com.bbk.appstore" to Rule("Vivo App Store", "Vivo", DebloatSafety.OEM_ADS, "Legacy Vivo promotional store."),
        "com.vivo.browser" to Rule("Vivo Browser", "Vivo", DebloatSafety.OEM_ADS, "OEM browser with news feed ads."),
        "com.vivo.magazine" to Rule("Vivo Lockscreen Poster", "Vivo", DebloatSafety.OEM_ADS, "Lock screen sponsored stories."),
        "com.vivo.adservice" to Rule("Vivo Ad Service", "Vivo", DebloatSafety.OEM_ADS, "Built-in Vivo advertising service."),

        "com.samsung.android.app.spage" to Rule("Samsung Free", "Samsung", DebloatSafety.OEM_ADS, "Home screen feed with news and sponsored cards."),
        "com.aura.oobe.samsung" to Rule("AppCloud Installer", "Samsung / ironSource", DebloatSafety.OEM_ADS, "Recommends and installs sponsored apps."),
        "com.aura.oobe.samsung.gl" to Rule("AppCloud Global", "Samsung / ironSource", DebloatSafety.OEM_ADS, "Recommends and installs sponsored apps."),
        "com.dti.samsung" to Rule("Mobile Services Manager", "Digital Turbine", DebloatSafety.OEM_ADS, "Carrier/OEM sponsored app installer."),
        "com.dti.folderlauncher" to Rule("App Hub / Folder", "Digital Turbine", DebloatSafety.OEM_ADS, "Sponsored app recommendation folder."),
        "com.dti.att" to Rule("AT&T Mobile Services", "Digital Turbine", DebloatSafety.OEM_ADS, "Carrier sponsored app installer."),
        "com.dti.motorola" to Rule("Moto AppBox", "Digital Turbine", DebloatSafety.OEM_ADS, "Preinstalled sponsored app downloader."),
        "com.dti.tracfone" to Rule("Carrier App Manager", "Digital Turbine", DebloatSafety.OEM_ADS, "Carrier sponsored app installer."),
        "com.ironsource.appcloud.oobe" to Rule("ironSource AppCloud", "ironSource", DebloatSafety.OEM_ADS, "Sponsored app recommendation installer."),
        "com.ironsrc.aura.tmo" to Rule("T-Mobile AppSelector", "ironSource", DebloatSafety.OEM_ADS, "Carrier app promotion engine."),
        "com.glance.internet" to Rule("Glance Lock Screen", "Glance", DebloatSafety.OEM_ADS, "Lock screen ads and sponsored news."),
        "com.glance.lockscreenM" to Rule("Glance Wallpaper", "Glance", DebloatSafety.OEM_ADS, "Lock screen ad wallpaper service."),
        "com.LogiaGroup.LogiaDeck" to Rule("AppCloud / LogiaDeck", "Carrier", DebloatSafety.OEM_ADS, "Carrier ad & app recommendation engine."),
        // endregion

        // region Safe Preinstalled Bloat
        "com.facebook.system" to Rule("Meta App Installer", "Meta", DebloatSafety.SAFE_BLOAT, "Background stub that auto-updates Meta apps."),
        "com.facebook.appmanager" to Rule("Meta App Manager", "Meta", DebloatSafety.SAFE_BLOAT, "Background updater for Facebook preinstalls."),
        "com.facebook.services" to Rule("Meta Services", "Meta", DebloatSafety.SAFE_BLOAT, "Background notification & sync stub for Meta."),
        "com.facebook.katana" to Rule("Facebook", "Meta", DebloatSafety.SAFE_BLOAT, "Preinstalled Facebook app."),
        "com.netflix.partner.activation" to Rule("Netflix Partner Stub", "Netflix", DebloatSafety.SAFE_BLOAT, "Preinstalled Netflix activation helper."),
        "com.netflix.mediaclient" to Rule("Netflix", "Netflix", DebloatSafety.SAFE_BLOAT, "Preinstalled Netflix app."),
        "com.microsoft.appmanager" to Rule("Link to Windows", "Microsoft", DebloatSafety.SAFE_BLOAT, "Optional PC companion preinstall."),
        "com.microsoft.skydrive" to Rule("OneDrive", "Microsoft", DebloatSafety.SAFE_BLOAT, "Preinstalled cloud storage app."),
        "com.linkedin.android" to Rule("LinkedIn", "Microsoft", DebloatSafety.SAFE_BLOAT, "Preinstalled LinkedIn app."),
        "com.amazon.appmanager" to Rule("Amazon App Manager", "Amazon", DebloatSafety.SAFE_BLOAT, "Preinstalled Amazon background updater."),
        "com.amazon.mShop.android.shopping" to Rule("Amazon Shopping", "Amazon", DebloatSafety.SAFE_BLOAT, "Preinstalled shopping app."),
        "com.zhiliaoapp.musically" to Rule("TikTok", "ByteDance", DebloatSafety.SAFE_BLOAT, "Preinstalled TikTok stub."),
        "com.ss.android.ugc.trill" to Rule("TikTok Asia", "ByteDance", DebloatSafety.SAFE_BLOAT, "Preinstalled TikTok regional app."),
        "com.booking" to Rule("Booking.com", "Booking", DebloatSafety.SAFE_BLOAT, "Preinstalled travel promo app."),
        "com.opera.browser" to Rule("Opera Browser", "Opera", DebloatSafety.SAFE_BLOAT, "Preinstalled third-party browser."),
        "com.opera.mini.native" to Rule("Opera Mini", "Opera", DebloatSafety.SAFE_BLOAT, "Preinstalled third-party browser."),
        "com.samsung.android.bixby.agent" to Rule("Bixby Voice", "Samsung", DebloatSafety.SAFE_BLOAT, "Samsung voice assistant."),
        "com.samsung.android.bixby.service" to Rule("Bixby Service", "Samsung", DebloatSafety.SAFE_BLOAT, "Background Bixby assistant service."),
        "com.samsung.android.visionintelligence" to Rule("Bixby Vision", "Samsung", DebloatSafety.SAFE_BLOAT, "Camera shopping/vision add-on."),
        "com.samsung.android.arzone" to Rule("AR Zone", "Samsung", DebloatSafety.SAFE_BLOAT, "AR emoji and camera stickers."),
        "com.samsung.android.kidsinstaller" to Rule("Samsung Kids Installer", "Samsung", DebloatSafety.SAFE_BLOAT, "Optional kids mode downloader."),
        "com.miui.videoplayer" to Rule("Mi Video", "Xiaomi", DebloatSafety.SAFE_BLOAT, "Preinstalled video player with feeds."),
        "com.miui.player" to Rule("Mi Music", "Xiaomi", DebloatSafety.SAFE_BLOAT, "Preinstalled music player with online ads."),
        "com.miui.bugreport" to Rule("MIUI Feedback", "Xiaomi", DebloatSafety.SAFE_BLOAT, "Feedback and diagnostic reporter."),
        "com.miui.yellowpage" to Rule("MIUI Yellow Pages", "Xiaomi", DebloatSafety.SAFE_BLOAT, "Caller business directory service."),
        "com.mi.globalbrowser" to Rule("Mi Browser", "Xiaomi", DebloatSafety.SAFE_BLOAT, "Preinstalled Xiaomi browser."),
        "com.mi.globalminusscreen" to Rule("App Vault", "Xiaomi", DebloatSafety.SAFE_BLOAT, "Home screen widget feed."),
        "com.google.android.videos" to Rule("Google TV / Movies", "Google", DebloatSafety.SAFE_BLOAT, "Optional video store app."),
        "com.google.android.apps.magazines" to Rule("Google News", "Google", DebloatSafety.SAFE_BLOAT, "Optional news aggregator."),
        "com.google.android.apps.podcasts" to Rule("Google Podcasts", "Google", DebloatSafety.SAFE_BLOAT, "Optional podcast app."),
        "com.google.android.apps.subscriptions.red" to Rule("Google One", "Google", DebloatSafety.SAFE_BLOAT, "Optional cloud backup subscription app."),
        "com.google.android.feedback" to Rule("Market Feedback Agent", "Google", DebloatSafety.SAFE_BLOAT, "Crash/feedback submission helper."),
        "com.google.android.apps.wellbeing" to Rule("Digital Wellbeing", "Google", DebloatSafety.SAFE_BLOAT, "Optional screen time tracker."),
        // endregion

        // region Protected Core Android (Blocked from accidental debloating)
        "android" to Rule("Android System", "Android", DebloatSafety.PROTECTED, "Core Android framework — required to boot."),
        "com.android.systemui" to Rule("System UI", "Android", DebloatSafety.PROTECTED, "Status bar, lock screen, and navigation."),
        "com.android.settings" to Rule("Settings", "Android", DebloatSafety.PROTECTED, "System Settings app — required for USB & Wi-Fi controls."),
        "com.android.packageinstaller" to Rule("Package Installer", "Android", DebloatSafety.PROTECTED, "Required to install or remove apps."),
        "com.google.android.packageinstaller" to Rule("Package Installer", "Google", DebloatSafety.PROTECTED, "Required to install or remove apps."),
        "com.android.permissioncontroller" to Rule("Permission Controller", "Android", DebloatSafety.PROTECTED, "Manages runtime app permissions."),
        "com.google.android.permissioncontroller" to Rule("Permission Controller", "Google", DebloatSafety.PROTECTED, "Manages runtime app permissions."),
        "com.android.phone" to Rule("Phone Services", "Android", DebloatSafety.PROTECTED, "Cellular radio and calling core."),
        "com.android.shell" to Rule("ADB Shell", "Android", DebloatSafety.PROTECTED, "Required for ADB debugging connections."),
        "com.android.keychain" to Rule("Key Chain", "Android", DebloatSafety.PROTECTED, "System TLS/credential storage."),
        "com.android.webview" to Rule("Android WebView", "Android", DebloatSafety.PROTECTED, "Renders web content inside apps."),
        "com.google.android.webview" to Rule("Android System WebView", "Google", DebloatSafety.PROTECTED, "Renders web content inside apps."),
        "com.google.android.gms" to Rule("Google Play Services", "Google", DebloatSafety.PROTECTED, "Core Google APIs required by most apps."),
        "com.google.android.gsf" to Rule("Google Services Framework", "Google", DebloatSafety.PROTECTED, "Core Google account & push framework."),
        "com.android.vending" to Rule("Google Play Store", "Google", DebloatSafety.PROTECTED, "Primary app store and license verification."),
        "com.android.bluetooth" to Rule("Bluetooth", "Android", DebloatSafety.PROTECTED, "System Bluetooth stack."),
        "com.android.externalstorage" to Rule("External Storage", "Android", DebloatSafety.PROTECTED, "Required for storage access."),
        "com.android.documentsui" to Rule("Files Picker", "Android", DebloatSafety.PROTECTED, "System file picker dialog."),
        "com.google.android.documentsui" to Rule("Files Picker", "Google", DebloatSafety.PROTECTED, "System file picker dialog."),
        "com.android.networkstack" to Rule("Network Stack", "Android", DebloatSafety.PROTECTED, "Core Wi-Fi and IP connectivity."),
        "com.google.android.networkstack" to Rule("Network Stack", "Google", DebloatSafety.PROTECTED, "Core Wi-Fi and IP connectivity."),
        "com.android.inputmethod.latin" to Rule("System Keyboard", "Android", DebloatSafety.PROTECTED, "On-screen keyboard."),
        "com.google.android.inputmethod.latin" to Rule("Gboard", "Google", DebloatSafety.PROTECTED, "On-screen keyboard."),
        // endregion
    )

    private val PROTECTED_PREFIXES = listOf(
        "com.android.providers.",
        "com.android.internal.",
        "com.android.server.",
        "com.android.overlay.",
        "android.auto_generated_rro",
        "com.android.wifi.",
        "com.google.android.wifi.",
    )

    private val OEM_AD_PREFIXES = listOf(
        "com.aura.oobe.",
        "com.dti.",
        "com.ironsource.appcloud.",
        "com.glance.",
        "com.miui.msa",
    )

    fun classify(packageName: String, isSystemApp: Boolean = true): DebloatClassification {
        EXACT_RULES[packageName]?.let { rule ->
            return DebloatClassification(
                safety = rule.safety,
                label = rule.label,
                vendor = rule.vendor,
                description = rule.description,
            )
        }

        if (PROTECTED_PREFIXES.any { packageName.startsWith(it) }) {
            return DebloatClassification(
                safety = DebloatSafety.PROTECTED,
                label = "Core Android Component",
                vendor = "Android",
                description = "Core system provider or overlay — locked to keep Phone B stable.",
            )
        }

        if (OEM_AD_PREFIXES.any { packageName.startsWith(it) }) {
            return DebloatClassification(
                safety = DebloatSafety.OEM_ADS,
                label = "Preinstalled Ad / App Pusher",
                vendor = "OEM / Carrier",
                description = "Matches a known OEM or carrier ad recommendation package.",
            )
        }

        return if (isSystemApp) {
            DebloatClassification(
                safety = DebloatSafety.CAUTION,
                label = null,
                vendor = null,
                description = null,
            )
        } else {
            DebloatClassification(
                safety = DebloatSafety.UNKNOWN,
                label = null,
                vendor = null,
                description = null,
            )
        }
    }
}

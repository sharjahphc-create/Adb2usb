package com.example.adb

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AdCleanerAndDebloaterTest {

    @Test
    fun debloatCatalogClassifiesOemAdsSafeBloatProtectedAndCaution() {
        val msa = DebloatCatalog.classify("com.miui.msa.global")
        assertEquals(DebloatSafety.OEM_ADS, msa.safety)
        assertEquals("Xiaomi", msa.vendor)

        val prefixAd = DebloatCatalog.classify("com.aura.oobe.carrierxyz")
        assertEquals(DebloatSafety.OEM_ADS, prefixAd.safety)

        val fbStub = DebloatCatalog.classify("com.facebook.appmanager")
        assertEquals(DebloatSafety.SAFE_BLOAT, fbStub.safety)

        val sysUi = DebloatCatalog.classify("com.android.systemui")
        assertEquals(DebloatSafety.PROTECTED, sysUi.safety)

        val provider = DebloatCatalog.classify("com.android.providers.settings")
        assertEquals(DebloatSafety.PROTECTED, provider.safety)

        val genericSys = DebloatCatalog.classify("com.vendor.customservice", isSystemApp = true)
        assertEquals(DebloatSafety.CAUTION, genericSys.safety)
    }

    @Test
    fun buildDebloatEntriesTracksActiveDisabledAndRemovedStatusesAndSortsByPriority() {
        val entries = AdCleanerManager.buildDebloatEntries(
            activeSystem = setOf("com.android.systemui", "com.miui.msa.global", "com.vendor.tool"),
            disabled = setOf("com.facebook.appmanager"),
            allSystemIncludingRemoved = setOf(
                "com.android.systemui",
                "com.miui.msa.global",
                "com.vendor.tool",
                "com.facebook.appmanager",
                "com.transsion.phoenix",
            ),
        )

        val byPkg = entries.associateBy { it.packageName }
        assertEquals(DebloatItemStatus.ACTIVE, byPkg["com.miui.msa.global"]?.status)
        assertEquals(DebloatItemStatus.DISABLED, byPkg["com.facebook.appmanager"]?.status)
        assertEquals(DebloatItemStatus.REMOVED_FOR_USER, byPkg["com.transsion.phoenix"]?.status)

        // OEM_ADS should be sorted ahead of SAFE_BLOAT, CAUTION, and PROTECTED
        assertEquals(DebloatSafety.OEM_ADS, entries[0].classification.safety)
        assertEquals(DebloatSafety.PROTECTED, entries.last().classification.safety)
    }

    @Test
    fun parseForegroundAppCatchesPopupActivityAndSkipsSystemUi() {
        val sampleDumpsys = """
            mCurrentFocus=Window{4a9c210 u0 com.android.systemui/com.android.systemui.statusbar}
            mFocusedApp=ActivityRecord{9c2e1 u0 com.shady.cleaner/.FullscreenPopupAdActivity t42}
        """.trimIndent()

        val detected = AdCleanerManager.parseForegroundApp(sampleDumpsys)
        assertNotNull(detected)
        assertEquals("com.shady.cleaner", detected?.packageName)
        assertEquals(".FullscreenPopupAdActivity", detected?.activityName)

        assertNull(AdCleanerManager.parseForegroundApp("   \n  "))
    }

    @Test
    fun parseOverlaySuspectsHandlesAppOpsQueryAndDumpsysFallback() {
        val queryOut = """
            com.shady.adware
            com.facebook.orca
            not-a-package
        """.trimIndent()
        val parsedQuery = AdCleanerManager.parseAppOpsQueryOutput(queryOut)
        assertEquals(setOf("com.shady.adware", "com.facebook.orca"), parsedQuery)

        val dumpsysFallback = """
            Package com.shady.flashlight:
              SYSTEM_ALERT_WINDOW: allow; time=+2m
            Package com.safe.notes:
              SYSTEM_ALERT_WINDOW: ignore; time=+5d
            Package com.popup.booster:
              SYSTEM_ALERT_WINDOW: allow; time=+10s
        """.trimIndent()
        val parsedFallback = AdCleanerManager.parseDumpsysAppOpsOverlay(dumpsysFallback)
        assertEquals(setOf("com.shady.flashlight", "com.popup.booster"), parsedFallback)
    }

    @Test
    fun parsePrivateDnsStatusRecognizesPresetsAndAutomaticMode() {
        val adguard = AdCleanerManager.parsePrivateDnsStatus("hostname\n---\ndns.adguard-dns.com\n")
        assertEquals(PrivateDnsPreset.ADGUARD, adguard.activePreset)
        assertTrue(adguard.summaryText.contains("dns.adguard-dns.com"))

        val mullvad = AdCleanerManager.parsePrivateDnsStatus("hostname\n---\nadblock.dns.mullvad.net\n")
        assertEquals(PrivateDnsPreset.MULLVAD, mullvad.activePreset)

        val auto = AdCleanerManager.parsePrivateDnsStatus("opportunistic\n---\nnull\n")
        assertEquals(PrivateDnsPreset.AUTOMATIC, auto.activePreset)
        assertEquals("Automatic (Default)", auto.summaryText)
    }

    @Test
    fun protectedCorePackageIsBlockedFromDisableAndRemove() = runTest {
        val tempDir = createTempDirectory("adb_debloat_guard").toFile()
        try {
            val keyManager = AdbKeyManager(tempDir)
            val transport = DummyTransport()
            val client = AdbClient(transport, keyManager) { _, _, _ -> }

            try {
                AdCleanerManager.disablePackage(client, "com.android.systemui")
                fail("Expected IllegalArgumentException for protected package")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("protected", ignoreCase = true))
            }

            try {
                AdCleanerManager.removeForUserZero(client, "com.android.settings")
                fail("Expected IllegalArgumentException for protected package")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("protected", ignoreCase = true))
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private class DummyTransport : AdbTransport {
        override val description: String = "Dummy"
        private val queue = LinkedBlockingQueue<AdbMessage>()
        override fun writeMessage(message: AdbMessage, timeoutMs: Int) = Unit
        override fun readMessage(timeoutMs: Int, validateChecksum: Boolean): AdbMessage {
            return queue.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS) ?: throw AdbReadTimeoutException()
        }
        override fun close() = Unit
    }
}

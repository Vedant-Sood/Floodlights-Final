package org.floodlight.replay.packaging

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** Inspects the manifest after all libraries are merged in, so an update cannot quietly add to it. */
class ManifestTest {
    private fun xml(property: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(System.getProperty(property)!!)).documentElement
    private val manifest by lazy { xml("mergedManifest") }
    private fun all(tag: String, from: Element = manifest) =
        from.getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }
    private fun Element.name() = getAttribute("android:name")
    private val own = "org.floodlight.replay.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

    @Test fun onlyTheExpectedPermissionsAndNoneForTheNetwork() {
        val android = listOf("CAMERA", "RECORD_AUDIO", "VIBRATE", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION")
        // The last one is AndroidX's own signature permission; no other app can hold it.
        assertEquals((android.map { "android.permission.$it" } + own).toSet(), all("uses-permission").map { it.name() }.toSet())
        assertEquals(emptyList<Element>(), all("uses-permission-sdk-23"))
        assertEquals(listOf(own to "signature"), all("permission").map { it.name() to it.getAttribute("android:protectionLevel") })
    }

    @Test fun noUnexpectedComponents() {
        assertEquals(listOf("org.floodlight.replay.MainActivity"), all("activity").map { it.name() })
        assertEquals(emptyList<Element>(), all("activity-alias"))
        assertEquals(listOf("androidx.camera.core.impl.MetadataHolderService"), all("service").map { it.name() })
        assertEquals(listOf("androidx.startup.InitializationProvider"), all("provider").map { it.name() })
        assertEquals(emptyList<String>(), all("receiver").map { it.name() })
    }

    @Test fun onlyTheLauncherActivityIsExported() {
        val exported = listOf("activity", "service", "provider", "receiver").flatMap { all(it) }
            .filter { it.getAttribute("android:exported") == "true" }
        assertEquals(listOf("org.floodlight.replay.MainActivity"), exported.map { it.name() })
        assertEquals(listOf("android.intent.category.LAUNCHER"), all("category", exported.single()).map { it.name() })
    }

    @Test fun backupAndDeviceTransferTakeNothing() {
        val app = all("application").single()
        assertEquals("false", app.getAttribute("android:allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttribute("android:dataExtractionRules"))
        val rules = xml("backupRules")
        // Excluding "root" alone leaves files, databases and settings in a device transfer.
        val domains = listOf("root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref").toSet()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val part = all(section, rules).single()
            assertEquals(section, domains, all("exclude", part).filter { !it.hasAttribute("path") }.map { it.getAttribute("domain") }.toSet())
            assertEquals(section, emptyList<Element>(), all("include", part))
        }
    }
}

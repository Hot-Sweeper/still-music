package app.still.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Nothing of Still Music leaves the phone through a cloud backup or a transfer to a new phone (the home's token,
 * accounts, the device sync folder): Android 12 and later ignore allowBackup="false" for transfers, so the
 * manifest names the kit's data extraction rules (still_no_data_extraction), which exclude every domain from both.
 */
class NoDataExtractionTest {
    private val android = "http://schemas.android.com/apk/res/android"
    private val domains = setOf("root", "file", "database", "sharedpref", "external")

    private fun source(path: String): File =
        listOf(File(path), File("app/$path"), File("../$path"), File("android/$path")).firstOrNull { it.isFile } ?: error("$path not found")

    private fun parse(f: File) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(f).documentElement

    @Test fun manifestNamesTheRules() {
        val app = parse(source("src/main/AndroidManifest.xml")).getElementsByTagName("application").item(0) as Element
        assertEquals("false", app.getAttributeNS(android, "allowBackup"))
        assertEquals("false", app.getAttributeNS(android, "fullBackupContent"))
        assertEquals("@xml/still_no_data_extraction", app.getAttributeNS(android, "dataExtractionRules"))
    }

    @Test fun backupAndTransferTakeNothing() {
        val rules = parse(source("still-kit/src/main/res/xml/still_no_data_extraction.xml"))
        for (part in listOf("cloud-backup", "device-transfer")) {
            val el = rules.getElementsByTagName(part).item(0) as? Element ?: error("no $part")
            assertEquals("$part includes nothing", 0, el.getElementsByTagName("include").length)
            val excluded = (0 until el.getElementsByTagName("exclude").length)
                .map { (el.getElementsByTagName("exclude").item(it) as Element) }
                .filter { it.getAttribute("path").isEmpty() }
                .map { it.getAttribute("domain") }.toSet()
            assertTrue("$part excludes every domain whole: $excluded", excluded.containsAll(domains))
        }
    }
}

package com.sambasync.tool

import android.content.pm.PackageManager
import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
class PrivacySettingsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun bothBackupFormatsAllowOnlyTheSettingsFile() {
        fun rules(resource: Int): List<String> {
            val result = mutableListOf<String>()
            val parents = mutableListOf<String>()
            context.resources.getXml(resource).use { parser ->
                while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                    when (parser.eventType) {
                        XmlPullParser.START_TAG -> {
                            parents.add(parser.name)
                            if (parser.name == "include" || parser.name == "exclude") {
                                result.add(parents.joinToString("/") + "/" + parser.getAttributeValue(null, "domain") +
                                    "/" + parser.getAttributeValue(null, "path"))
                            }
                        }
                        XmlPullParser.END_TAG -> parents.removeAt(parents.lastIndex)
                    }
                    parser.next()
                }
            }
            return result
        }
        assertEquals(listOf("full-backup-content/include/sharedpref/app_settings.xml"), rules(R.xml.backup_rules))
        assertEquals(listOf("data-extraction-rules/cloud-backup/include/sharedpref/app_settings.xml",
            "data-extraction-rules/device-transfer/include/sharedpref/app_settings.xml"), rules(R.xml.data_extraction_rules))
    }

    @Test fun installedPackageLimitsStorageAccessAndRejectsCleartextHttp() {
        val permissions = context.packageManager.getPackageInfo(context.packageName,
            PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        for (name in listOf("MANAGE_EXTERNAL_STORAGE", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE")) {
            assertFalse(name, "android.permission.$name" in permissions)
        }
        assertFalse(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("localhost"))
    }
}

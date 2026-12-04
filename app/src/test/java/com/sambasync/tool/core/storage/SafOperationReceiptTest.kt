package com.sambasync.tool.core.storage

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class SafOperationReceiptTest {
    private val expected = SafOperationReceipt("provider/root", "folder/picture.jpg", "document-1",
        "device:inode", "ab".repeat(32), 4_194_304, "op-1", false)
    private val old = """{"a":"provider/root","b":"folder/picture.jpg","c":"document-1","d":"device:inode","e":"${expected.hash}","f":4194304,"g":"op-1","h":false}"""

    @Test fun readsTheEightKeysStoredByTheMinifiedRelease() {
        assertEquals(expected, SafOperationReceipt.decode(old))
        assertEquals(expected.copy(stage = true), SafOperationReceipt.decode(old.replace("false", "true")))
    }

    @Test fun newWritesAlwaysUseTheSameEightPublicKeys() {
        val json = expected.encode()
        assertEquals(setOf("root","path","id","token","hash","size","operation","stage"),
            JsonParser.parseString(json).asJsonObject.keySet())
        assertEquals(expected, SafOperationReceipt.decode(json))
    }

    @Test fun incompleteAmbiguousOrInvalidReceiptsCannotProveOwnership() {
        for (invalid in listOf("[]", "{", old.replace(",\"h\":false", ""), old.replace("4194304", "-1"),
                old.replace("\"f\":4194304", "\"f\":\"4194304\""), old.replace("false", "\"false\""),
                old.replace("\"a\":", "\"root\":"), old.replace("{", "{\"root\":\"other\","))) {
            assertNull(SafOperationReceipt.decode(invalid))
        }
    }
}

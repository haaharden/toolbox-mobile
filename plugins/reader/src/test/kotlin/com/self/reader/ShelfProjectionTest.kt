package com.self.reader

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ShelfProjectionTest {
    @Test fun devicePreferencesDoNotChangeSyncedShelf() {
        val base = Json.parseToJsonElement("""{"books":{},"revisions":{},"font":12}""").jsonObject
        val local = Json.parseToJsonElement("""{"font":20,"cached":["x"],"seen":["y"],"sort":"title","synced":123}""").jsonObject
        val changed = JsonObject(base + local)
        assertEquals(base.project(), changed.project())
        val updated = JsonObject(changed + ("revisions" to buildJsonObject { put("x", "y") }))
        assertNotEquals(base.project(), updated.project())
    }
}

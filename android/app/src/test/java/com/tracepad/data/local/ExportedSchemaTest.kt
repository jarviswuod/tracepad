package com.tracepad.data.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The exported Room schema holds every device table with the schema's column names. */
class ExportedSchemaTest {
    private val expected = mapOf(
        "notes" to listOf(
            "id", "user_id", "current_version_id", "is_pinned", "is_archived", "color", "trashed_at",
            "sort_position", "created_at", "updated_at", "server_updated_at",
        ),
        "note_versions" to listOf(
            "id", "note_id", "parent_version_id", "device_id", "kind", "title", "body", "checklist_items",
            "created_at", "received_at",
        ),
        "checklist_ticks" to listOf("note_id", "item_id", "ticked", "updated_at"),
        "drafts" to listOf(
            "note_id", "device_id", "base_version_id", "kind", "title", "body", "checklist_items", "updated_at",
        ),
        "conflicts" to listOf(
            "id", "note_id", "merged_version_id", "conflicting_version_id", "detected_at", "resolved_at",
            "chosen_version_id",
        ),
        "history_events" to listOf("id", "note_id", "device_id", "type", "payload", "occurred_at"),
        "labels" to listOf("id", "user_id", "name", "updated_at"),
        "note_labels" to listOf("note_id", "label_id", "is_removed", "updated_at"),
        "reminders" to listOf(
            "note_id", "user_id", "fire_at", "repeat_interval", "last_fired_at", "dismissed_at", "push_sent_at",
            "updated_at",
        ),
        "outbox" to listOf(
            "id", "user_id", "entity_type", "entity_id", "op", "payload", "created_at", "status", "attempts",
            "last_error",
        ),
        "local_sync_state" to listOf("device_id", "user_id", "bookmark", "last_sync_at"),
    )

    @Test
    fun versionOneIsExportedWithEveryTable() {
        // Unit tests run from the app module directory.
        val file = File("schemas/com.tracepad.data.local.TracepadDatabase/1.json")
        assertTrue("exported schema missing at ${file.absolutePath}", file.isFile)

        val database = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        assertEquals(1, database.getValue("version").jsonPrimitive.int)

        val tables = database.getValue("entities").jsonArray.associate { entity ->
            val table = entity.jsonObject
            table.getValue("tableName").jsonPrimitive.content to
                table.getValue("fields").jsonArray.map { it.jsonObject.getValue("columnName").jsonPrimitive.content }
        }
        assertEquals(expected, tables)
    }

    @Test
    fun versionTwoAddsOnlyDevicesForDraftSync() {
        val file = File("schemas/com.tracepad.data.local.TracepadDatabase/2.json")
        assertTrue("exported schema missing at ${file.absolutePath}", file.isFile)
        val database = Json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        assertEquals(2, database.getValue("version").jsonPrimitive.int)
        val tables = database.getValue("entities").jsonArray.associate { entity ->
            val table = entity.jsonObject
            table.getValue("tableName").jsonPrimitive.content to
                table.getValue("fields").jsonArray.map { it.jsonObject.getValue("columnName").jsonPrimitive.content }
        }
        assertEquals(expected + ("devices" to listOf("id", "name")), tables)
    }
}

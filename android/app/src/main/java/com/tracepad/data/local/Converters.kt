package com.tracepad.data.local

import androidx.room.TypeConverter
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.EntityType
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import com.tracepad.domain.OutboxStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/**
 * How Room stores the schema's types:
 * timestamptz as epoch milliseconds, jsonb as JSON text, and the CHECK-limited text
 * columns as the same text the server uses.
 */
class Converters {
    @TypeConverter
    fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    @TypeConverter
    fun jsonObjectToText(value: JsonObject?): String? = value?.toString()

    @TypeConverter
    fun textToJsonObject(value: String?): JsonObject? = value?.let { Json.parseToJsonElement(it).jsonObject }

    @TypeConverter
    fun checklistItemsToText(value: List<ChecklistItem>?): String? = value?.let { items ->
        JsonArray(
            items.map {
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(it.id),
                        "text" to JsonPrimitive(it.text),
                        "position" to JsonPrimitive(it.position),
                    ),
                )
            },
        ).toString()
    }

    @TypeConverter
    fun textToChecklistItems(value: String?): List<ChecklistItem>? = value?.let { text ->
        Json.parseToJsonElement(text).jsonArray.map {
            val item = it.jsonObject
            ChecklistItem(
                id = item.getValue("id").jsonPrimitive.content,
                text = item.getValue("text").jsonPrimitive.content,
                position = item.getValue("position").jsonPrimitive.double,
            )
        }
    }

    @TypeConverter
    fun noteKindToText(value: NoteKind?): String? = value?.value

    @TypeConverter
    fun textToNoteKind(value: String?): NoteKind? = value?.let { text -> NoteKind.entries.first { it.value == text } }

    @TypeConverter
    fun historyTypeToText(value: HistoryEventType?): String? = value?.value

    @TypeConverter
    fun textToHistoryType(value: String?): HistoryEventType? =
        value?.let { text -> HistoryEventType.entries.first { it.value == text } }

    @TypeConverter
    fun entityTypeToText(value: EntityType?): String? = value?.value

    @TypeConverter
    fun textToEntityType(value: String?): EntityType? = value?.let { text -> EntityType.entries.first { it.value == text } }

    @TypeConverter
    fun changeOpToText(value: ChangeOp?): String? = value?.value

    @TypeConverter
    fun textToChangeOp(value: String?): ChangeOp? = value?.let { text -> ChangeOp.entries.first { it.value == text } }

    @TypeConverter
    fun outboxStatusToText(value: OutboxStatus?): String? = value?.value

    @TypeConverter
    fun textToOutboxStatus(value: String?): OutboxStatus? =
        value?.let { text -> OutboxStatus.entries.first { it.value == text } }
}

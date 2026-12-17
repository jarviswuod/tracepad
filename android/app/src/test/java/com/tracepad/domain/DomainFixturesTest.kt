package com.tracepad.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/**
 * Runs the domain rules over contract/fixtures, the files the web and server tests use.
 * Every exchange is replayed in order. A push is applied to the pushing device first, as the
 * device saved those rows before sending them, then to a model of the server, which must flag
 * exactly the conflicts the fixture's response lists. A 2xx pull is applied to the pulling device.
 */
class DomainFixturesTest {
    private val fixtures = File("../../contract/fixtures")
    private val json = Json

    private val note = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    private val laptop = "11111111-1111-4111-8111-111111111111"
    private val phone = "22222222-2222-4222-8222-222222222222"
    private val v1 = "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    private val v2 = "bbbbbbb2-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    private val v3 = "bbbbbbb3-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
    private val home = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"

    private fun exchanges(file: String): List<JsonObject> =
        json.parseToJsonElement(File(fixtures, file).readText()).jsonObject
            .getValue("exchanges").jsonArray.map { it.jsonObject }

    /** Wire rows as (entity_type, op, payload). */
    private fun rows(list: JsonElement?): List<Row> = list?.jsonArray.orEmpty().map {
        val row = it.jsonObject
        Row(row.getValue("id").str(), row.str("entity_type")!!, row.str("op")!!, row.getValue("payload").jsonObject)
    }

    private fun pulled(list: JsonElement?): List<Row> = list?.jsonArray.orEmpty().map {
        val row = it.jsonObject
        Row(row.getValue("row_id").str(), row.str("entity_type")!!, row.str("op")!!, row.getValue("payload").jsonObject)
    }

    /** conflict.json starts after note N and V1 exist (its description), as push.json's first push leaves them. */
    private fun premise(file: String): List<Row> =
        if (file == "conflict.json") {
            rows(exchanges("push.json").first().getValue("request").jsonObject.getValue("body").jsonObject["rows"])
                .filter { it.entityType == "version" || (it.entityType == "note" && it.op == "create") }
        } else {
            emptyList()
        }

    /** Replays one fixture file and returns each device after every exchange, by exchange name. */
    private fun replay(file: String): Map<String, Map<String, Device>> {
        val devices = HashMap<String, Device>()
        val server = Device().also { d -> premise(file).forEach { d.apply(it) } }
        fun device(id: String) = devices.getOrPut(id) { Device().also { d -> premise(file).forEach { d.apply(it) } } }
        val after = LinkedHashMap<String, Map<String, Device>>()

        for (exchange in exchanges(file)) {
            val name = "$file: ${exchange.str("name")}"
            val status = exchange.getValue("status").jsonPrimitive.int
            val request = exchange.getValue("request").jsonObject
            val response = exchange.getValue("response").jsonObject.getValue("body").jsonObject
            when (exchange.str("operation")) {
                "pushSync" -> {
                    val body = request.getValue("body").jsonObject
                    val sent = rows(body["rows"])
                    val pusher = device(body.str("device_id")!!)
                    sent.forEach { pusher.apply(it) }
                    if (status in 200..299) serverReceives(name, server, sent, response)
                }
                "pullSync" -> {
                    val puller = device(request.getValue("query").jsonObject.str("device_id")!!)
                    if (status in 200..299) pulled(response["changes"]).forEach { puller.apply(it) }
                }
                else -> throw AssertionError("$name: unknown operation")
            }
            after[exchange.str("name")!!] = devices.mapValues { it.value.snapshot() }
        }
        return after
    }

    /** The server takes the accepted rows in order and must flag exactly the conflicts in [response]. */
    private fun serverReceives(name: String, server: Device, sent: List<Row>, response: JsonObject) {
        val accepted = response["accepted"]?.jsonArray.orEmpty().map { it.jsonObject.str("id") }.toSet()
        val expected = response["conflicts"]?.jsonArray.orEmpty().map { it.jsonObject }
        val flagged = mutableListOf<Pair<String, String?>>()
        for (row in sent.filter { it.id in accepted }) {
            val mergedBefore = server.current
            val arrival = server.apply(row)
            if (arrival == Arrival.CONFLICT || arrival == Arrival.EXTENDS_CONFLICT) {
                flagged += row.payload.str("id")!! to mergedBefore
            }
        }
        assertEquals(
            "$name: conflicts the domain rules flag",
            expected.map { it.str("conflicting_version_id") to it.str("merged_version_id") },
            flagged,
        )
        expected.forEach { server.apply(Row(it.str("id")!!, "conflict", "create", it)) }
    }

    @Test
    fun everyFixtureReplaysThroughTheDomainRules() {
        val files = fixtures.listFiles { f -> f.extension == "json" }!!.map { it.name }.sorted()
        assertEquals(listOf("conflict.json", "pull.json", "push.json"), files)
        for (file in files) assertTrue(file, replay(file).isNotEmpty())
    }

    @Test
    fun everyFixtureVersionIsACutOnItsParent() {
        val all = LinkedHashMap<String, JsonObject>()
        for (file in listOf("push.json", "pull.json", "conflict.json")) {
            for (exchange in exchanges(file)) {
                val request = exchange.getValue("request").jsonObject
                val response = exchange.getValue("response").jsonObject.getValue("body")
                val sent = request["body"]?.jsonObject?.get("rows")
                val got = (response as? JsonObject)?.get("changes")
                for (row in rows(sent) + pulled(got)) {
                    if (row.entityType == "version") all[row.payload.str("id")!!] = row.payload
                }
            }
        }
        assertEquals(setOf(v1, v2, v3), all.keys)
        for ((id, version) in all) {
            val parent = version.str("parent_version_id")
            val opened = parent?.let { all.getValue(it).content() } ?: TextContent(null, null)
            assertEquals(id, VersionDecision.Cut(parent), decideContentCut(parent, opened, version.content()))
            // Saving the same text again cuts nothing.
            assertEquals(id, VersionDecision.Unchanged, decideContentCut(id, version.content(), version.content()))
        }
    }

    @Test
    fun pushFixtureLeavesOneSearchableLabeledNote() {
        val laptopAfter = replay("push.json").getValue("retry of the same rows").getValue(laptop)
        assertEquals(v1, laptopAfter.current)
        assertTrue(laptopAfter.isPinned)
        assertEquals(setOf(home), laptopAfter.labels)
        val notes = listOf(laptopAfter.searchable(note))
        assertEquals(listOf(SearchMatch(note, false)), searchNotes(notes, SearchOptions("EGGS", false, null)))
        assertEquals(listOf(note), searchNotes(notes, SearchOptions("groceries", false, home)).map { it.id })
        assertEquals(emptyList<SearchMatch>(), searchNotes(notes, SearchOptions("groceries", false, null, SearchPage.TRASH)))
    }

    @Test
    fun pullFixtureBuildsTheNoteThenPurgeRemovesIt() {
        val steps = replay("pull.json")
        val first = steps.getValue("full download, first page").values.single()
        assertEquals(v1, first.current)
        assertEquals(listOf(note), searchNotes(listOf(first.searchable(note)), SearchOptions("milk", false, home)).map { it.id })

        val last = steps.getValue("full download, last page").values.single()
        assertTrue(last.purged)
        assertNull(last.current)
        // A pull that is refused changes nothing.
        assertTrue(steps.getValue("account deleted elsewhere").values.single().purged)
    }

    @Test
    fun conflictFixtureKeepsBothTextsAndThePickMovesThePointer() {
        val steps = replay("conflict.json")

        val phoneAfter = steps.getValue("phone comes online later").getValue(phone)
        assertEquals("the phone shows its own edit until it pulls", v3, phoneAfter.current)

        val pulled = steps.getValue("laptop pulls the conflict").getValue(laptop)
        assertEquals("while open, the merged edit stays current", v2, pulled.current)
        val badge = openConflict(pulled.conflicts.values.toList())
        assertNotNull(badge)
        assertEquals(v2, badge!!.mergedVersionId)
        assertEquals(v3, badge.conflictingVersionId)
        assertEquals(setOf(v1, v2, v3), pulled.versions.keys)
        val open = listOf(pulled.searchable(note))
        assertEquals(listOf(note), searchNotes(open, SearchOptions("bread", false, null)).map { it.id })
        assertEquals("the conflicting text is not current", emptyList<SearchMatch>(), searchNotes(open, SearchOptions("tea", false, null)))

        val picked = steps.getValue("later pick resolves it").getValue(laptop)
        assertEquals(v3, picked.current)
        assertNull(openConflict(picked.conflicts.values.toList()))
        assertEquals(setOf(v1, v2, v3), picked.versions.keys)
        val resolved = listOf(picked.searchable(note))
        assertEquals(listOf(note), searchNotes(resolved, SearchOptions("tea", false, null)).map { it.id })
        assertFalse(searchNotes(resolved, SearchOptions("bread", false, null)).any { it.id == note })
    }
}

private data class Row(val id: String, val entityType: String, val op: String, val payload: JsonObject)

/** One note as a device holds it, changed only through the domain rules. */
private class Device(
    val versions: LinkedHashMap<String, JsonObject> = LinkedHashMap(),
    val conflicts: LinkedHashMap<String, Conflict> = LinkedHashMap(),
    val labels: MutableSet<String> = mutableSetOf(),
    var current: String? = null,
    var isPinned: Boolean = false,
    var isArchived: Boolean = false,
    var trashedAt: Instant? = null,
    var purged: Boolean = false,
) {
    val parentOf: ParentOf get() = parentsOf(versions.values.map { VersionLink(it.str("id")!!, it.str("parent_version_id")) })

    fun snapshot(): Device = Device(
        LinkedHashMap(versions), LinkedHashMap(conflicts), labels.toMutableSet(),
        current, isPinned, isArchived, trashedAt, purged,
    )

    /** Applies one row. Returns the arrival when the row is a version. */
    fun apply(row: Row): Arrival? {
        val p = row.payload
        when (row.entityType) {
            "version" -> {
                val id = p.str("id")!!
                val parent = p.str("parent_version_id")
                versions[id] = p
                val badged = openConflict(conflicts.values.toList())?.conflictingVersionId
                val arrival = arrive(id, parent, current, openConflictOnParent = badged != null && badged == parent, parentOf)
                if (arrival == Arrival.FAST_FORWARD) current = id
                return arrival
            }
            "note" -> if (row.op == "purge") {
                purged = true
                current = null
                versions.clear()
                conflicts.clear()
                labels.clear()
            } else {
                current = pointerAfterNoteRow(p.str("current_version_id"), current, parentOf)
                isPinned = p.getValue("is_pinned").jsonPrimitive.boolean
                isArchived = p.getValue("is_archived").jsonPrimitive.boolean
                trashedAt = p.str("trashed_at")?.let(Instant::parse)
            }
            "conflict" -> {
                val conflict = Conflict(
                    id = p.str("id")!!,
                    noteId = p.str("note_id")!!,
                    mergedVersionId = p.str("merged_version_id")!!,
                    conflictingVersionId = p.str("conflicting_version_id")!!,
                    detectedAt = Instant.parse(p.str("detected_at")),
                    resolvedAt = p.str("resolved_at")?.let(Instant::parse),
                    chosenVersionId = p.str("chosen_version_id"),
                )
                conflicts[conflict.id] = conflict
                current = pointerAfterConflict(conflict, current, parentOf)
            }
            "note_label" -> {
                val label = p.str("label_id")!!
                if (p.getValue("is_removed").jsonPrimitive.boolean) labels.remove(label) else labels.add(label)
            }
        }
        return null
    }

    fun searchable(noteId: String): SearchableNote {
        val shown = versions.getValue(current!!)
        return SearchableNote(
            id = noteId,
            isArchived = isArchived,
            trashedAt = trashedAt,
            labelIds = labels.toList(),
            title = shown.str("title"),
            body = shown.str("body"),
            checklistItems = shown.items()?.map { it.text },
            previousVersions = versions.filterKeys { it != current }.values.map {
                SearchText(it.str("title"), it.str("body"), it.items()?.map { item -> item.text })
            },
        )
    }
}

private fun JsonElement.str(): String = jsonPrimitive.content

private fun JsonObject.str(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull

private fun JsonObject.items(): List<ChecklistItem>? =
    this["checklist_items"]?.takeIf { it !is JsonNull }?.jsonArray?.map {
        val item = it.jsonObject
        ChecklistItem(item.str("id")!!, item.str("text")!!, item.getValue("position").jsonPrimitive.double)
    }

/** A version payload's content, as the editor would hold it. */
private fun JsonObject.content(): NoteContent =
    if (str("kind") == NoteKind.CHECKLIST.value) {
        ChecklistContent(str("title"), items().orEmpty())
    } else {
        TextContent(str("title"), str("body"))
    }

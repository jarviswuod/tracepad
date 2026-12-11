package com.tracepad.sync

import com.tracepad.data.local.OutboxEntity
import com.tracepad.data.local.PulledChange
import com.tracepad.data.remote.model.Change
import com.tracepad.data.remote.model.EntityType as WireEntityType
import com.tracepad.data.remote.model.Op
import com.tracepad.data.remote.model.PushRow
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import kotlinx.serialization.json.JsonObject
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID

// Outbox rows to /sync/push rows, and /sync/pull rows to device changes. The same as web/src/sync/wire.ts.
// Outbox payloads are already in the contract's shape (data/local/OutboxPayloads.kt).

private val EMPTY = JsonObject(emptyMap())

/** One outbox row as a /sync/push row. A delete or purge sends an empty payload. */
fun toPushRow(row: OutboxEntity): PushRow = PushRow(
    id = UUID.fromString(row.id),
    entityType = WireEntityType.entries.first { it.value == row.entityType.value },
    entityId = UUID.fromString(row.entityId),
    op = Op.entries.first { it.value == row.op.value },
    payload = if (row.op == ChangeOp.CREATE || row.op == ChangeOp.UPDATE) row.payload else EMPTY,
    clientAt = row.createdAt.atOffset(ZoneOffset.UTC),
)

/** One change_log row from /sync/pull as a device change. */
fun fromWireChange(change: Change): PulledChange = PulledChange(
    seq = change.seq,
    entityType = EntityType.entries.first { it.value == change.entityType.value },
    entityId = change.entityId.toString(),
    op = ChangeOp.entries.first { it.value == change.op.value },
    payload = change.payload,
    receivedAt = change.receivedAt.toInstant().truncatedTo(ChronoUnit.MILLIS),
    deviceId = change.deviceId.toString(),
    deviceName = change.deviceName,
)

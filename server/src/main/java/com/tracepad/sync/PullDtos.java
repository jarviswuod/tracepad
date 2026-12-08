package com.tracepad.sync;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

/** Response body of GET /sync/pull, matching contract/openapi.yaml. */
final class PullDtos {

    private PullDtos() {
    }

    /** One change_log row as a device receives it. */
    record Change(long seq,
            @JsonProperty("row_id") UUID rowId,
            @JsonProperty("device_id") UUID deviceId,
            @JsonProperty("device_name") String deviceName,
            @JsonProperty("entity_type") String entityType,
            @JsonProperty("entity_id") UUID entityId,
            String op,
            JsonNode payload,
            @JsonProperty("client_at") OffsetDateTime clientAt,
            @JsonProperty("received_at") OffsetDateTime receivedAt) {
    }

    record PullResponse(List<Change> changes, long bookmark, @JsonProperty("has_more") boolean hasMore) {
    }
}

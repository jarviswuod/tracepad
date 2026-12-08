package com.tracepad.sync;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request and response bodies of POST /sync/push, matching
 * contract/openapi.yaml.
 */
final class PushDtos {
        private PushDtos() {
        }

        record PushRequest(
                        @NotNull(message = "Device id is required.") @JsonProperty("device_id") UUID deviceId,
                        @NotNull(message = "Rows are required.") @Size(min = 1, max = 100, message = "Send between 1 and 100 rows.") List<@NotNull(message = "A row is empty.") @Valid PushRow> rows) {
        }

        record PushRow(
                        @NotNull(message = "Row id is required.") UUID id,
                        @NotNull(message = "Entity type is required.") @Pattern(regexp = "note|version|draft|tick|conflict|history|label|note_label|reminder", message = "Entity type is not valid.") @JsonProperty("entity_type") String entityType,
                        @NotNull(message = "Entity id is required.") @JsonProperty("entity_id") UUID entityId,
                        @NotNull(message = "Op is required.") @Pattern(regexp = "create|update|delete|purge", message = "Op is not valid.") String op,
                        @NotNull(message = "Payload is required.") JsonNode payload,
                        @NotNull(message = "Client time is required.") @JsonProperty("client_at") OffsetDateTime clientAt) {
        }

        record Accepted(UUID id, long seq) {
        }

        record Rejected(UUID id, String code, String message) {
        }

        /**
         * {@code conflicts} holds each conflict this push created or moved, as logged.
         */
        record PushResponse(List<Accepted> accepted, List<Rejected> rejected, List<JsonNode> conflicts) {
        }
}

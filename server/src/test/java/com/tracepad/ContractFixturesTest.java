package com.tracepad;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validates contract/openapi.yaml and every contract/fixtures/*.json against
 * it.
 * The web test (web/src/api/contract.test.ts) does the same, so both sides fail
 * when a field changes.
 * Needs no database or Docker.
 */
class ContractFixturesTest {

    private static final Path CONTRACT = Path.of("..", "contract");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private static final JsonNode SPEC = load();
    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    private static JsonNode load() {
        try {
            return YAML.readTree(CONTRACT.resolve("openapi.yaml").toFile());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Wraps a schema node so its `#/components/...` references resolve against the
     * OpenAPI document.
     */
    private static JsonSchema schema(JsonNode node) {
        ObjectNode root = node.deepCopy();
        root.set("components", SPEC.get("components"));
        SchemaValidatorsConfig config = SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build();
        return FACTORY.getSchema(root, config);
    }

    private static JsonSchema named(String name) {
        return schema(JSON.createObjectNode().put("$ref", "#/components/schemas/" + name));
    }

    private static Set<ValidationMessage> check(JsonSchema schema, JsonNode value) {
        return schema.validate(value);
    }

    private static JsonNode deref(JsonNode node) {
        if (node.has("$ref")) {
            return SPEC.at(node.get("$ref").asText().substring(1));
        }
        return node;
    }

    private static JsonNode operation(String operationId) {
        for (JsonNode item : SPEC.get("paths")) {
            for (JsonNode op : item) {
                if (operationId.equals(op.path("operationId").asText())) {
                    return op;
                }
            }
        }
        throw new IllegalArgumentException("No operation " + operationId);
    }

    private static JsonNode readJson(String text) throws IOException {
        return JSON.readTree(text);
    }

    @Test
    void documentsEveryEndpoint() {
        List<String> operations = new ArrayList<>();
        SPEC.get("paths").fields().forEachRemaining(path -> path.getValue().fieldNames()
                .forEachRemaining(method -> operations.add(method.toUpperCase() + " " + path.getKey())));
        assertThat(SPEC.get("openapi").asText()).startsWith("3.1");
        assertThat(operations).containsExactlyInAnyOrder(
                "POST /auth/register",
                "POST /auth/login",
                "POST /auth/refresh",
                "POST /auth/logout",
                "POST /auth/password-reset/request",
                "POST /auth/password-reset/confirm",
                "POST /account/delete",
                "POST /sync/push",
                "GET /sync/pull",
                "GET /push/vapid-key",
                "POST /push/subscriptions");
    }

    @Test
    void documents409ForTakenEmailAnd410ForOldBookmark() {
        assertThat(operation("register").get("responses").has("409")).isTrue();
        assertThat(operation("pullSync").get("responses").get("410").get("description").asText())
                .contains("bookmark is too old");
        List<String> codes = new ArrayList<>();
        SPEC.at("/components/schemas/Error/properties/code/enum").forEach(c -> codes.add(c.asText()));
        assertThat(codes).contains("email_in_use", "bookmark_too_old");
    }

    @Test
    void everySchemaCompiles() {
        SPEC.at("/components/schemas").fieldNames()
                .forEachRemaining(name -> assertThat(named(name)).as(name).isNotNull());
    }

    @Test
    void authBodiesAreChecked() throws IOException {
        String device = "\"device_id\":\"11111111-1111-4111-8111-111111111111\","
                + "\"device_name\":\"Laptop\",\"platform\":\"web\"";
        JsonSchema register = named("RegisterRequest");
        assertThat(
                check(register, readJson("{" + device + ",\"email\":\"a@example.com\",\"password\":\"longenough\"}")))
                .isEmpty();
        assertThat(check(register, readJson("{" + device + ",\"email\":\"a@example.com\",\"password\":\"short\"}")))
                .isNotEmpty();
        assertThat(check(register, readJson("{" + device + ",\"email\":\"nope\",\"password\":\"longenough\"}")))
                .isNotEmpty();
        assertThat(check(named("DeleteAccountRequest"), readJson("{}"))).isNotEmpty();
        assertThat(check(named("PasswordResetConfirmRequest"),
                readJson("{\"token\":\"t\",\"new_password\":\"longenough\"}"))).isEmpty();
    }

    @Test
    void wrongFieldNamesAreRejected() throws IOException {
        JsonNode push = JSON.readTree(CONTRACT.resolve("fixtures/push.json").toFile());
        JsonNode rows = push.at("/exchanges/0/request/body/rows");
        ObjectNode note = null;
        for (JsonNode row : rows) {
            if ("note".equals(row.get("entity_type").asText())) {
                note = row.deepCopy();
                break;
            }
        }
        assertThat(note).isNotNull();
        JsonSchema pushRow = named("PushRow");
        assertThat(check(pushRow, note)).isEmpty();
        ((ObjectNode) note.get("payload")).put("isPinned", true);
        assertThat(check(pushRow, note)).isNotEmpty();
    }

    @TestFactory
    Stream<DynamicTest> fixturesMatchTheContract() throws IOException {
        List<Path> files;
        try (Stream<Path> listing = Files.list(CONTRACT.resolve("fixtures"))) {
            files = listing.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertThat(files.stream().map(p -> p.getFileName().toString()))
                .contains("push.json", "pull.json", "conflict.json");

        List<DynamicTest> tests = new ArrayList<>();
        for (Path file : files) {
            JsonNode fixture = JSON.readTree(file.toFile());
            assertThat(fixture.get("exchanges").size()).as(file.toString()).isGreaterThan(0);
            for (JsonNode exchange : fixture.get("exchanges")) {
                String title = file.getFileName() + ": " + exchange.get("name").asText();
                tests.add(DynamicTest.dynamicTest(title, () -> validateExchange(exchange)));
            }
        }
        return tests.stream();
    }

    private static void validateExchange(JsonNode exchange) {
        JsonNode op = operation(exchange.get("operation").asText());
        JsonNode request = exchange.get("request");

        if (request.has("body")) {
            JsonNode requestSchema = op.at("/requestBody/content/application~1json/schema");
            assertThat(check(schema(requestSchema), request.get("body"))).as("request body").isEmpty();
        }

        if (request.has("query")) {
            JsonNode query = request.get("query");
            List<JsonNode> params = new ArrayList<>();
            op.path("parameters").forEach(p -> {
                if ("query".equals(p.get("in").asText())) {
                    params.add(p);
                }
            });
            for (JsonNode p : params) {
                if (p.path("required").asBoolean(false)) {
                    assertThat(query.has(p.get("name").asText())).as("missing " + p.get("name").asText()).isTrue();
                }
            }
            query.fieldNames().forEachRemaining(name -> {
                JsonNode param = params.stream().filter(p -> name.equals(p.get("name").asText())).findFirst()
                        .orElseThrow(() -> new AssertionError("unknown query parameter " + name));
                assertThat(check(schema(param.get("schema")), query.get(name))).as("query " + name).isEmpty();
            });
        }

        int status = exchange.get("status").asInt();
        JsonNode response = deref(op.get("responses").get(String.valueOf(status)));
        assertThat(response).as("documented " + status + " response").isNotNull();
        // Success bodies are application/json. Error bodies are
        // application/problem+json.
        JsonNode responseSchema = response.at("/content/application~1json/schema");
        if (responseSchema.isMissingNode()) {
            responseSchema = response.at("/content/application~1problem+json/schema");
        }
        assertThat(check(schema(responseSchema), exchange.at("/response/body"))).as("response body").isEmpty();
    }

    @Test
    void conflictFixtureFlagsTheLaterPushOnly() throws IOException {
        JsonNode conflict = JSON.readTree(new File(CONTRACT.toFile(), "fixtures/conflict.json"));
        JsonNode first = conflict.at("/exchanges/0");
        JsonNode second = conflict.at("/exchanges/1");
        assertThat(first.at("/response/body/conflicts").size()).isZero();
        assertThat(second.at("/response/body/conflicts").size()).isEqualTo(1);
        JsonNode c = second.at("/response/body/conflicts/0");
        assertThat(c.get("merged_version_id").asText())
                .isEqualTo(first.at("/request/body/rows/0/payload/id").asText());
        assertThat(c.get("conflicting_version_id").asText())
                .isEqualTo(second.at("/request/body/rows/0/payload/id").asText());
    }
}

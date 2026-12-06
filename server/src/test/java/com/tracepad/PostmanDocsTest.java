package com.tracepad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Keeps contract/postman in step with the controllers. Every mapping in
 * server/src/main needs a markdown file in contract/postman/endpoints and a
 * request in the Postman collection, and neither may describe an endpoint the
 * server does not have. Needs no database or Docker.
 */
class PostmanDocsTest {
    private static final Path ROOT = Path.of("..");
    private static final Path MAIN = Path.of("src", "main", "java");
    private static final Path POSTMAN = ROOT.resolve("contract").resolve("postman");
    private static final Path ENDPOINTS = POSTMAN.resolve("endpoints");
    private static final String BASE_URL = "http://localhost:8080";

    private static final Pattern CLASS_MAPPING = Pattern
            .compile("@RequestMapping\\(\\s*\"([^\"]*)\"\\s*\\)\\s*(?:@\\w+(?:\\([^)]*\\))?\\s*)*(?:public\\s+)?(?:final\\s+)?class\\b");
    private static final Pattern METHOD_MAPPING = Pattern
            .compile("@(Get|Post|Put|Delete|Patch)Mapping(?:\\(([^)]*)\\))?");
    private static final Pattern ANY_MAPPING = Pattern.compile("@\\w*Mapping\\b");
    private static final Pattern JWT_SHAPE = Pattern.compile("eyJ[\\w-]{5,}\\.[\\w-]{5,}\\.[\\w-]{5,}");

    /** One controller mapping: an HTTP method and the full path. */
    record Endpoint(String method, String path) implements Comparable<Endpoint> {
        String file() {
            String slug = path.replaceAll("[{}]", "").replaceAll("[^A-Za-z0-9]+", "-").replaceAll("^-|-$", "");
            return method.toLowerCase() + "-" + slug + ".md";
        }

        String title() {
            return method + " " + path;
        }

        @Override
        public int compareTo(Endpoint o) {
            return title().compareTo(o.title());
        }
    }

    @Test
    void theScannerFindsTheLiveAuthEndpoints() throws IOException {
        // Guards the scan itself, so a changed annotation style can't make the other tests pass on nothing.
        assertThat(controllerMappings()).extracting(Endpoint::title).contains(
                "POST /auth/register", "POST /auth/login", "POST /auth/refresh", "POST /auth/logout");
    }

    @Test
    void everyMappingHasAMarkdownFile() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Endpoint e : controllerMappings()) {
            Path file = ENDPOINTS.resolve(e.file());
            if (!Files.isRegularFile(file)) {
                problems.add(e.title() + " has no file " + file);
                continue;
            }
            String text = Files.readString(file);
            if (!text.contains(e.method() + " " + BASE_URL + e.path())) {
                problems.add(file + " must contain \"" + e.method() + " " + BASE_URL + e.path() + "\"");
            }
            for (String section : List.of("## Headers", "## Input body", "## Outputs")) {
                if (!text.contains(section)) {
                    problems.add(file + " has no \"" + section + "\" section");
                }
            }
            if (!Pattern.compile("(?m)^### [1-5]\\d\\d ").matcher(text).find()) {
                problems.add(file + " documents no response (expected a \"### 200 OK\" style heading)");
            }
            if (JWT_SHAPE.matcher(text).find()) {
                problems.add(file + " contains something shaped like a real token");
            }
        }
        assertThat(problems).as("Update contract/postman/endpoints for every controller mapping").isEmpty();
    }

    @Test
    void everyMappingHasACollectionRequest() throws IOException {
        Set<String> inCollection = collectionRequests();
        List<String> missing = controllerMappings().stream()
                .map(e -> e.method() + " {{baseUrl}}" + e.path())
                .filter(r -> !inCollection.contains(r))
                .toList();
        assertThat(missing).as("Add these requests to Tracepad.postman_collection.json").isEmpty();
    }

    @Test
    void nothingIsDocumentedThatTheServerDoesNotHave() throws IOException {
        Set<Endpoint> live = new TreeSet<>(controllerMappings());
        Set<String> files = new TreeSet<>();
        live.forEach(e -> files.add(e.file()));
        Set<String> requests = new TreeSet<>();
        live.forEach(e -> requests.add(e.method() + " {{baseUrl}}" + e.path()));

        try (Stream<Path> list = Files.list(ENDPOINTS)) {
            List<String> extra = list.map(p -> p.getFileName().toString()).filter(n -> !files.contains(n)).sorted()
                    .toList();
            assertThat(extra).as("Files for endpoints that have no controller mapping").isEmpty();
        }
        Set<String> extraRequests = new TreeSet<>(collectionRequests());
        extraRequests.removeAll(requests);
        assertThat(extraRequests).as("Collection requests that have no controller mapping").isEmpty();
    }

    @Test
    void theCollectionIsPostmanV21WithABaseUrl() throws IOException {
        JsonNode collection = new ObjectMapper().readTree(POSTMAN.resolve("Tracepad.postman_collection.json").toFile());
        assertThat(collection.at("/info/schema").asText())
                .isEqualTo("https://schema.getpostman.com/json/collection/v2.1.0/collection.json");
        assertThat(collection.at("/info/description").asText()).contains("httpOnly cookie");
        JsonNode baseUrl = null;
        for (JsonNode v : collection.path("variable")) {
            if ("baseUrl".equals(v.path("key").asText())) {
                baseUrl = v;
            }
        }
        assertThat(baseUrl).as("baseUrl variable").isNotNull();
        assertThat(baseUrl.path("value").asText()).isEqualTo(BASE_URL);
        assertThat(JWT_SHAPE.matcher(collection.toString()).find()).as("real-looking token").isFalse();
    }

    /** Names such as "POST {{baseUrl}}/auth/login", read from each request's method and raw URL. */
    private static Set<String> collectionRequests() throws IOException {
        JsonNode collection = new ObjectMapper().readTree(POSTMAN.resolve("Tracepad.postman_collection.json").toFile());
        Set<String> found = new TreeSet<>();
        collect(collection.path("item"), found);
        return found;
    }

    private static void collect(JsonNode items, Set<String> found) {
        for (JsonNode item : items) {
            if (item.has("item")) {
                collect(item.get("item"), found);
            }
            JsonNode request = item.path("request");
            if (request.has("method")) {
                String raw = request.path("url").isTextual() ? request.path("url").asText()
                        : request.path("url").path("raw").asText();
                found.add(request.path("method").asText() + " " + raw);
            }
        }
    }

    /** Reads every @RestController or @Controller under server/src/main/java. */
    static List<Endpoint> controllerMappings() throws IOException {
        List<Endpoint> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file);
                if (!text.contains("@RestController") && !text.contains("@Controller")) {
                    continue;
                }
                Matcher base = CLASS_MAPPING.matcher(text);
                boolean hasPrefix = base.find();
                String prefix = hasPrefix ? base.group(1) : "";
                String body = text.substring(hasPrefix ? base.end() : 0);

                Matcher m = METHOD_MAPPING.matcher(body);
                int count = 0;
                while (m.find()) {
                    String args = m.group(2) == null ? "" : m.group(2).trim();
                    Matcher literal = Pattern.compile("^(?:(?:value|path)\\s*=\\s*)?\"([^\"]*)\"$").matcher(args);
                    String sub;
                    if (args.isEmpty()) {
                        sub = "";
                    } else if (literal.matches()) {
                        sub = literal.group(1);
                    } else {
                        throw new AssertionError(file + ": cannot read the mapping " + m.group()
                                + ". Use a single string path, or extend PostmanDocsTest.");
                    }
                    found.add(new Endpoint(m.group(1).toUpperCase(), join(prefix, sub)));
                    count++;
                }
                long all = ANY_MAPPING.matcher(body).results().count();
                assertThat(all).as(file + ": mapping annotations other than Get/Post/Put/Delete/Patch (or a second @RequestMapping)")
                        .isEqualTo(count);
            }
        }
        return found.stream().sorted().toList();
    }

    private static String join(String prefix, String sub) {
        String p = prefix.isEmpty() || prefix.startsWith("/") ? prefix : "/" + prefix;
        String s = sub.isEmpty() || sub.startsWith("/") ? sub : "/" + sub;
        String path = p + s;
        return path.isEmpty() ? "/" : path;
    }
}

package com.tracepad.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.JpaRepository;

import com.tracepad.user.UserRepository;

/** Checks the server rules that are about the code itself, not its behavior. */
class ServerRulesTest {

    private static final Path MAIN = Path.of("src/main/java");

    private static List<Path> mainFiles() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN)) {
            return files.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    @Test
    void repositoriesExtendJpaRepository() throws Exception {
        assertThat(JpaRepository.class).isAssignableFrom(UserRepository.class);
        assertThat(JpaRepository.class).isAssignableFrom(Class.forName("com.tracepad.auth.DeviceRepository"));
        assertThat(JpaRepository.class).isAssignableFrom(Class.forName("com.tracepad.auth.RefreshTokenRepository"));
    }

    @Test
    void noMainClassUsesJdbcTemplate() throws IOException {
        for (Path p : mainFiles())
            assertThat(Files.readString(p)).as(p.toString()).doesNotContain("JdbcTemplate");
    }

    @Test
    void apiErrorIsGone() throws IOException {
        assertThat(MAIN.resolve("com/tracepad/common/ApiError.java")).doesNotExist();
        for (Path p : mainFiles())
            assertThat(Files.readString(p)).as(p.toString()).doesNotContain("ApiError");
    }

    /** A log call may pass text and nothing else: no arguments, no exception object. */
    @Test
    void logCallsPassNoValues() throws IOException {
        Pattern call = Pattern.compile("\\blog\\.(trace|debug|info|warn|error)\\(([^;]*)\\);", Pattern.DOTALL);
        Pattern onlyText = Pattern.compile("\\s*\"[^\"]*\"\\s*");
        Pattern typeOnly = Pattern.compile("\\s*\"[^\"]*\\{}\"\\s*,\\s*e\\.getClass\\(\\)\\.getName\\(\\)\\s*");
        int seen = 0;
        for (Path p : mainFiles()) {
            Matcher m = call.matcher(Files.readString(p));
            while (m.find()) {
                seen++;
                String args = m.group(2);
                assertThat(onlyText.matcher(args).matches() || typeOnly.matcher(args).matches())
                        .as(p + ": log." + m.group(1) + "(" + args + ")").isTrue();
            }
        }
        assertThat(seen).isGreaterThan(5);
    }
}

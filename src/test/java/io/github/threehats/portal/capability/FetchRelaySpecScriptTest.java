package io.github.threehats.portal.capability;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs {@code scripts/fetch-relay-spec.sh --local} on a small git tree.
 *
 * <p>{@code SOURCES.sha256} names a relay commit. The pinned file must be the file of that
 * commit, also when the work tree of the relay has a change with no commit.
 */
class FetchRelaySpecScriptTest {

    private static final String COMMITTED = "{\"info\":{\"version\":\"committed\"}}\n";

    @TempDir
    Path work;

    @Test
    void theLocalPinIsTheFileOfTheCommitThatTheSourceLineNames() throws Exception {
        Assumptions.assumeTrue(runs("git", "--version") && runs("bash", "--version")
                && runs("python3", "--version") && runs("sha256sum", "--version"),
                "the script needs git, bash, python3 and sha256sum");

        // A copy of the script in a folder of its own, so that it does not write the real pin.
        Path bot = work.resolve("bot");
        Files.createDirectories(bot.resolve("scripts"));
        Files.copy(Path.of("scripts/fetch-relay-spec.sh"), bot.resolve("scripts/fetch-relay-spec.sh"));

        Path relay = work.resolve("relay");
        Files.createDirectories(relay.resolve("public"));
        Files.writeString(relay.resolve("public/openapi.json"), COMMITTED);
        git(relay, "init", "-q");
        git(relay, "add", "public/openapi.json");
        git(relay, "-c", "user.name=test", "-c", "user.email=test@example.com", "-c", "commit.gpgsign=false",
                "commit", "-q", "-m", "spec");
        String commit = output(relay, "git", "rev-parse", "HEAD").trim();
        Files.writeString(relay.resolve("public/openapi.json"), "{\"info\":{\"version\":\"not committed\"}}\n");

        String log = output(bot, "bash", "scripts/fetch-relay-spec.sh", "--local", relay.toString(), "test");

        Path pinned = bot.resolve("src/generator/resources/relay");
        assertEquals(COMMITTED, Files.readString(pinned.resolve("openapi.json")), log);
        assertTrue(Files.readString(pinned.resolve("SOURCES.sha256")).contains("relay commit " + commit), log);
    }

    private static boolean runs(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void git(Path dir, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        output(dir, command.toArray(String[]::new));
    }

    /** Runs a command that must succeed, and gives its output. */
    private String output(Path dir, String... command) throws Exception {
        Path log = Files.createTempFile(work, "run", ".log");
        ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        // The git settings of the developer must not change the result.
        builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        builder.environment().remove("GIT_DIR");
        builder.environment().remove("GIT_WORK_TREE");
        Process process = builder.start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "no end in 60 s: " + String.join(" ", command));
        String text = Files.readString(log);
        assertEquals(0, process.exitValue(), String.join(" ", command) + "\n" + text);
        return text;
    }
}

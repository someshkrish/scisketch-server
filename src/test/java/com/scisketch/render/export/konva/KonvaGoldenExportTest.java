package com.scisketch.render.export.konva;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dev tool, not a unit test: translates the golden sketches that scisketch-platform/tools/lean exported (outside the git repos,
 * default {@code <workspace>/tmp/golden}) into lean payloads, which tools/lean/compare.py then renders with the lean page and
 * compares with the editor's own rendering. Skipped when the golden folder is absent.
 */
class KonvaGoldenExportTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Path goldenDir() {
        String env = System.getenv("LEAN_GOLDEN_DIR");
        if (env != null && !env.isBlank()) return Path.of(env);
        // working directory is scisketch-server
        return Path.of("..", "tmp", "golden").toAbsolutePath().normalize();
    }

    @Test
    void translatesTheGoldenSketches() throws IOException {
        Path in = goldenDir().resolve("inlined");
        Assumptions.assumeTrue(Files.isDirectory(in), "no golden documents at " + in);
        Path out = goldenDir().resolve("lean");
        Files.createDirectories(out);
        int done = 0;
        try (Stream<Path> files = Files.list(in)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                JsonNode doc = MAPPER.readTree(file.toFile());
                KonvaTranslator translator = new KonvaTranslator();
                try {
                    JsonNode payload = translator.translate(doc);
                    Files.writeString(out.resolve(file.getFileName()), MAPPER.writeValueAsString(payload));
                    done++;
                    System.out.println("[golden] " + file.getFileName() + ": " + payload.get("slides").size() + " slide(s)"
                            + (translator.warnings().isEmpty() ? "" : " warnings=" + translator.warnings()));
                } catch (KonvaTranslator.UnsupportedForExportException e) {
                    System.out.println("[golden] " + file.getFileName() + ": UNSUPPORTED " + e.getMessage());
                }
            }
        }
        assertTrue(done > 0);
    }
}

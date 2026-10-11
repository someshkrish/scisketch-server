package com.scisketch.render.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the rule {@link SketchContent} exists for: which stored document a caller reads is decided in one
 * place. Production code must not download a sketch's document by reaching for {@code sketch.getFile()}
 * itself (writes by the editor's autosave and cleanup on delete are the only legitimate direct uses, and they
 * do not download).
 */
class SketchContentUsageTest {

    private static final Pattern DIRECT_READ =
            Pattern.compile("(?i)(download|copy)\\(\\s*(sketch|source)\\.getFile\\(\\)");

    @Test
    void noOneReadsASketchDocumentWithoutGoingThroughSketchContent() throws IOException {
        List<String> offenders;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            offenders = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> {
                        try {
                            return DIRECT_READ.matcher(Files.readString(p)).find();
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .map(Path::toString).toList();
        }
        assertTrue(offenders.isEmpty(), "Read a sketch's document through SketchContent, not sketch.getFile(): " + offenders);
    }
}

package com.scisketch.render.service;

import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;
import com.github.difflib.patch.Patch;

import java.util.Arrays;
import java.util.List;

/** A unified diff (the format {@code diff -u} and {@code git diff} print) of two documents rendered by {@link SceneGraphText}. */
public final class SceneGraphDiff {
    private static final int CONTEXT_LINES = 3;

    private SceneGraphDiff() {
    }

    /** The diff of the two texts, or an empty string when they are identical. */
    public static String unified(String aName, String bName, String aText, String bText) {
        List<String> a = lines(aText);
        List<String> b = lines(bText);
        Patch<String> patch = DiffUtils.diff(a, b);
        if (patch.getDeltas().isEmpty()) return "";
        return String.join("\n", UnifiedDiffUtils.generateUnifiedDiff(aName, bName, a, patch, CONTEXT_LINES)) + "\n";
    }

    /** Number of added ({@code +}) and removed ({@code -}) content lines in a unified diff. */
    public static int[] countChanges(String diff) {
        int added = 0;
        int removed = 0;
        for (String line : diff.split("\n")) {
            if (line.startsWith("+++") || line.startsWith("---")) continue;
            if (line.startsWith("+")) added++;
            else if (line.startsWith("-")) removed++;
        }
        return new int[] {added, removed};
    }

    private static List<String> lines(String text) {
        if (text.isEmpty()) return List.of();
        String[] parts = text.split("\n", -1);
        int n = text.endsWith("\n") ? parts.length - 1 : parts.length;
        return Arrays.asList(parts).subList(0, n);
    }
}

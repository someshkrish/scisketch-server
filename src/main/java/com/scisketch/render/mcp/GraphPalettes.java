package com.scisketch.render.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The graph editor's colour palettes (PALETTES in {@code GraphEditPanel.jsx}). A graph stores the palette's colours in its
 * style override ({@code colors}) and the palette id ({@code selectedPalette}), so picking a palette through a tool must write
 * both exactly as the editor does. Keep in step with the client list; {@code GraphPalettesTest} compares the two when the
 * client sources are present.
 */
final class GraphPalettes {
    static final Map<String, List<String>> BY_ID = new LinkedHashMap<>();

    static {
        BY_ID.put("scisketch", List.of("#2D4A3E", "#2F8F6A", "#4CAF8E", "#2ACC8B", "#5A6B63"));
        BY_ID.put("scisketch_ocean", List.of("#1E3A8A", "#3B82F6", "#60A5FA", "#93C5FD", "#1D4ED8"));
        BY_ID.put("scisketch_coral", List.of("#9C2A2A", "#E05A47", "#F0806E", "#F7B2A9", "#7C1F1F"));
        BY_ID.put("scisketch_amber", List.of("#744210", "#D69E2E", "#ECC94B", "#F6E05E", "#975A16"));
        BY_ID.put("pastel_candy", List.of("#FFB7B2", "#FFDAC1", "#E2F0CB", "#B5EAD7", "#C7CEEA"));
        BY_ID.put("pastel_spring", List.of("#FBC4AB", "#FFD8BE", "#ECE4B7", "#A9DEF9", "#E4C1F9"));
        BY_ID.put("pastel_forest", List.of("#D8E2DC", "#FFE5D9", "#FFCAD4", "#F4ACB7", "#9D8189"));
        BY_ID.put("ocean", List.of("#2563EB", "#0891B2", "#0284C7", "#6366F1", "#7C3AED"));
        BY_ID.put("warm", List.of("#DC2626", "#D97706", "#B45309", "#9333EA", "#E07272"));
        BY_ID.put("muted", List.of("#378ADD", "#E07272", "#3BAD7A", "#D47AC8", "#E09020"));
        BY_ID.put("mono_blue", List.of("#163E85", "#2563C4", "#4D8FDD", "#86B4EA", "#BFD7F5"));
        BY_ID.put("mono_green", List.of("#1B5A3A", "#2F8556", "#52A97F", "#8CC8A8", "#C4E3D2"));
        BY_ID.put("mono_red", List.of("#7E1E16", "#C0392B", "#E0695C", "#EE9D92", "#F6C9C2"));
        BY_ID.put("mono_purple", List.of("#3D1F7A", "#6439B0", "#8E6BCD", "#B59DE0", "#D9CCF0"));
        BY_ID.put("mono_amber", List.of("#7A4A05", "#B87208", "#E39F1E", "#F1C265", "#F8DFA8"));
        BY_ID.put("mono_grey", List.of("#2B3238", "#525B63", "#7F8991", "#AEB5BB", "#D9DDE0"));
    }

    /** Mono themes: one hue, dark to light; the chart service spreads any number of series along the ramp. */
    static boolean isMono(String id) {
        return id.startsWith("mono_");
    }

    static String[] ids() {
        return BY_ID.keySet().toArray(new String[0]);
    }

    private GraphPalettes() {
    }
}

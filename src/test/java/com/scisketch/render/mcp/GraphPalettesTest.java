package com.scisketch.render.mcp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class GraphPalettesTest {
    private static final Path CLIENT = Path.of("..", "scisketch-client", "src", "features", "graph", "components", "GraphEditPanel.jsx");

    @Test
    void everyPaletteHasFiveHexColours() {
        assertThat(GraphPalettes.BY_ID).hasSize(16);
        GraphPalettes.BY_ID.forEach((id, colors) -> {
            assertThat(colors).as(id).hasSize(5);
            colors.forEach(c -> assertThat(c).matches("#[0-9A-F]{6}"));
        });
    }

    @Test
    void theListMatchesTheEditorsPaletteListWhenTheClientSourcesAreAlongside() throws Exception {
        Assumptions.assumeTrue(Files.exists(CLIENT), "client sources are not next to the server in this checkout");
        String src = Files.readString(CLIENT);
        String block = src.substring(src.indexOf("const PALETTES = ["), src.indexOf("];", src.indexOf("const PALETTES = [")));
        Matcher m = Pattern.compile("id: '([a-z_]+)',\\s*labelKey: '[^']+',\\s*colors: \\[([^\\]]+)\\]").matcher(block);
        Map<String, List<String>> client = new LinkedHashMap<>();
        while (m.find()) {
            client.put(m.group(1), List.of(m.group(2).replace("'", "").replace(" ", "").split(",")));
        }
        assertThat(client).as("the editor's palettes, parsed from GraphEditPanel.jsx").isNotEmpty();
        assertThat(GraphPalettes.BY_ID).as("GraphPalettes must list the editor's palettes, same ids and colours, same order").isEqualTo(client);
    }

    private static double luminance(String hex) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c[i] = v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    @Test
    void everyMonoThemeIsASteadyDarkToLightRampSoItCanBeSpreadOverAnyNumberOfSeries() {
        long monos = GraphPalettes.BY_ID.keySet().stream().filter(GraphPalettes::isMono).count();
        assertThat(monos).isEqualTo(6);
        GraphPalettes.BY_ID.forEach((id, colors) -> {
            if (!GraphPalettes.isMono(id)) return;
            for (int i = 1; i < colors.size(); i++) {
                assertThat(luminance(colors.get(i))).as(id + " step " + i).isGreaterThan(luminance(colors.get(i - 1)) + 0.02);
            }
        });
    }
}

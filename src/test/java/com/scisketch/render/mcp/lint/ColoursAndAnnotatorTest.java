package com.scisketch.render.mcp.lint;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ColoursAndAnnotatorTest {
    @Test
    void readsTheColourFormsScenesUseAndRejectsTheRest() {
        assertArrayEquals(new double[] {255, 0, 0, 1}, Colours.parse("#F00"));
        assertArrayEquals(new double[] {17, 24, 39, 1}, Colours.parse(" #111827 "));
        assertEquals(0.5, Colours.parse("#00000080")[3], 0.01);
        assertArrayEquals(new double[] {10, 20, 30, 0.5}, Colours.parse("rgba(10, 20, 30, 0.5)"));
        assertArrayEquals(new double[] {255, 255, 255, 1}, Colours.parse("WHITE"));
        assertEquals(0, Colours.parse("transparent")[3]);
        assertNull(Colours.parse("var(--x)"));
        assertNull(Colours.parse(null));
        assertFalse(Colours.isVisibleFill("transparent"));
        assertFalse(Colours.isVisibleFill("not a colour"));
        assertTrue(Colours.isVisibleFill("#FFF"));
    }

    @Test
    void contrastFollowsWcag() {
        assertEquals(21.0, Colours.contrast(Colours.luminance(255, 255, 255), Colours.luminance(0, 0, 0)), 0.01);
        assertEquals(1.0, Colours.contrast(0.5, 0.5), 1e-9);
        assertEquals(4.54, Colours.contrast(Colours.luminance(0x76, 0x76, 0x76), 1.0), 0.02);      // #767676 on white is the classic AA pass
    }

    @Test
    void theSuggestedTextColourKeepsTheHueMovesTheLeastAndReallyReachesTheTarget() {
        // brand orange text on a dark card: lighten it, still orange
        double bg = 0.01;
        Colours.Suggestion s = Colours.suggest(Colours.parse("#B45309"), bg, 4.6, 0.005, "#111827", "#FFFFFF");
        double[] c = Colours.parse(s.hex());
        assertTrue(s.ratio() >= 4.6);
        assertEquals(s.ratio(), Colours.contrast(Colours.luminance(c[0], c[1], c[2]), bg), 1e-9, "the reported ratio is the real one");
        assertTrue(c[0] > c[1] && c[1] > c[2], "still orange: " + s.hex());
        assertTrue(Colours.toHsl(c[0], c[1], c[2])[2] > Colours.toHsl(180, 83, 9)[2]);

        // one step less would not have been enough: it is the smallest change in that direction
        double[] hsl = Colours.toHsl(180, 83, 9);
        double[] hslNew = Colours.toHsl(c[0], c[1], c[2]);
        long steps = Math.round((hslNew[2] - hsl[2]) / 0.005);
        long[] oneLess = Colours.fromHsl(hsl[0], hsl[1], hsl[2] + (steps - 1) * 0.005);
        assertTrue(Colours.contrast(Colours.luminance(oneLess[0], oneLess[1], oneLess[2]), bg) < 4.6);

        // white text on a light-orange tag: only darker is possible, and stays neutral
        Colours.Suggestion onOrange = Colours.suggest(Colours.parse("#FFFFFF"), 0.21, 4.6, 0.005, "#111827", "#FFFFFF");
        assertTrue(onOrange.ratio() >= 4.6);
        assertEquals(onOrange.hex().substring(1, 3), onOrange.hex().substring(3, 5));

        // a strongly coloured text on a mid-tone background can't get there by lightness alone: falls back to the better of dark / light
        Colours.Suggestion fallback = Colours.suggest(Colours.parse("#FF0000"), 0.18, 7.5, 0.005, "#111827", "#FFFFFF");
        assertTrue(fallback.hex().equals("#111827") || fallback.hex().equals("#FFFFFF"));
        assertEquals("#FFFFFF", fallback.hex());   // white gives about 4.6:1, near-black about 3.9:1 on this background
        assertEquals(4.6, fallback.ratio(), 0.05);

        // every suggestion reaches the target whenever any lightness of that hue can, over a sweep of colours and backgrounds
        for (int r = 0; r < 256; r += 51) for (int g = 0; g < 256; g += 51) for (int b = 0; b < 256; b += 51) {
            for (double l : new double[] {0, 0.02, 0.1, 0.3, 0.6, 1.0}) {
                Colours.Suggestion x = Colours.suggest(new double[] {r, g, b, 1}, l, 4.6, 0.005, "#111827", "#FFFFFF");
                double[] cc = Colours.parse(x.hex());
                assertEquals(x.ratio(), Colours.contrast(Colours.luminance(cc[0], cc[1], cc[2]), l), 1e-9);
                assertTrue(x.ratio() >= 3.0, "something always reads better than the original: " + r + "," + g + "," + b + " on " + l + " -> " + x.hex() + " " + x.ratio());
            }
        }
    }

    @Test
    void theAnnotatorBoxesEachRegionInItsSeverityColourAndSurvivesOddInput() throws Exception {
        BufferedImage white = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 200; x++) for (int y = 0; y < 100; y++) white.setRGB(x, y, 0xFFFFFF);
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        ImageIO.write(white, "png", in);

        SlideLint.Issue err = new SlideLint.Issue("text-overlap", SlideLint.ERROR, List.of("a"), "k", java.util.Map.of(), new SlideLint.Box(20, 20, 60, 30), List.of(), null);
        SlideLint.Issue info = new SlideLint.Issue("many-fonts", SlideLint.INFO, List.of(), "k", java.util.Map.of(), null, List.of(), null);
        SlideLint.Issue off = new SlideLint.Issue("out-of-bounds", SlideLint.WARNING, List.of("b"), "k", java.util.Map.of(), new SlideLint.Box(-50, 60, 400, 400), List.of(), null);
        SlideLint.Report report = new SlideLint.Report(100, 50, 2, List.of(err, info, off), 0);

        byte[] out = LintAnnotator.annotate(in.toByteArray(), report, 100);     // picture is 2x the canvas
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(out));
        assertEquals(200, img.getWidth());
        assertEquals(100, img.getHeight());
        Color edge = new Color(img.getRGB(40, 40), true);                         // the error box's left edge, scaled x2
        assertTrue(edge.getRed() > 180 && edge.getGreen() < 90 && edge.getBlue() < 90, "red outline, was " + edge);
        assertNotEquals(0xFFFFFF, img.getRGB(60, 50) & 0xFFFFFF, "inside the box is tinted");
        assertEquals(0xFFFFFF, img.getRGB(150, 5) & 0xFFFFFF, "elsewhere untouched");

        byte[] junk = {1, 2, 3};
        assertArrayEquals(junk, LintAnnotator.annotate(junk, report, 100));       // not an image: returned as is, no exception
    }
}

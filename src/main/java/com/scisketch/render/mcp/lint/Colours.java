package com.scisketch.render.mcp.lint;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the colour strings scene graphs and the renderer use (hex, rgb()/rgba(), a few names) and does WCAG contrast maths. */
final class Colours {
    private static final Pattern HEX = Pattern.compile("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");
    private static final Pattern RGB = Pattern.compile("^rgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*(?:,\\s*([0-9.]+)\\s*)?\\)$");

    private Colours() {
    }

    /** {r, g, b, alpha} with r/g/b 0-255 and alpha 0-1, or null when the string isn't a colour we can read. */
    static double[] parse(String c) {
        if (c == null) return null;
        String s = c.trim().toLowerCase(Locale.ROOT);
        switch (s) {
            case "white": return new double[] {255, 255, 255, 1};
            case "black": return new double[] {0, 0, 0, 1};
            case "transparent", "none": return new double[] {0, 0, 0, 0};
            default: break;
        }
        Matcher h = HEX.matcher(s);
        if (h.matches()) {
            String v = h.group(1);
            if (v.length() <= 4) {
                StringBuilder b = new StringBuilder();
                for (char ch : v.toCharArray()) b.append(ch).append(ch);
                v = b.toString();
            }
            double a = v.length() == 8 ? Integer.parseInt(v.substring(6, 8), 16) / 255.0 : 1;
            return new double[] {Integer.parseInt(v.substring(0, 2), 16), Integer.parseInt(v.substring(2, 4), 16), Integer.parseInt(v.substring(4, 6), 16), a};
        }
        Matcher m = RGB.matcher(s);
        if (m.matches()) {
            return new double[] {Math.min(255, Integer.parseInt(m.group(1))), Math.min(255, Integer.parseInt(m.group(2))), Math.min(255, Integer.parseInt(m.group(3))),
                    m.group(4) == null ? 1 : Math.max(0, Math.min(1, Double.parseDouble(m.group(4))))};
        }
        return null;
    }

    /** WCAG relative luminance, 0 (black) to 1 (white). */
    static double luminance(double r, double g, double b) {
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
    }

    private static double channel(double c) {
        double v = c / 255.0;
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** WCAG contrast ratio of two luminances, 1 to 21. */
    static double contrast(double l1, double l2) {
        double hi = Math.max(l1, l2);
        double lo = Math.min(l1, l2);
        return (hi + 0.05) / (lo + 0.05);
    }

    /** Whether a fill is visible at all: a readable colour with some alpha. */
    static boolean isVisibleFill(String c) {
        double[] p = parse(c);
        return p != null && p[3] > 0.05;
    }

    /** A suggested text colour and the contrast it reaches against the background. */
    record Suggestion(String hex, double ratio) {
    }

    private record Found(int steps, Suggestion suggestion) {
    }

    /**
     * The text colour closest to {@code fg} that reads on a background of luminance {@code bgLum}: keeps its hue and saturation and moves only its
     * HSL lightness, in whichever direction needs the smaller change, until the contrast reaches {@code target}. If neither direction can (a mid-tone
     * background with a strongly coloured text) it falls back to whichever of the dark / light fallback colours contrasts more. The same algorithm,
     * operation for operation, is in the client's colours.js (LintParityTest compares them).
     *
     * @param step lightness step, 0-1 (0.005 = half a percent)
     */
    static Suggestion suggest(double[] fg, double bgLum, double target, double step, String darkHex, String lightHex) {
        double[] hsl = toHsl(fg[0], fg[1], fg[2]);
        Found darker = scan(hsl, bgLum, target, step, -1);
        Found lighter = scan(hsl, bgLum, target, step, 1);
        if (darker != null && (lighter == null || darker.steps() <= lighter.steps())) return darker.suggestion();
        if (lighter != null) return lighter.suggestion();
        double[] d = parse(darkHex), l = parse(lightHex);
        double dr = contrast(luminance(d[0], d[1], d[2]), bgLum), lr = contrast(luminance(l[0], l[1], l[2]), bgLum);
        return lr >= dr ? new Suggestion(lightHex, lr) : new Suggestion(darkHex, dr);
    }

    private static Found scan(double[] hsl, double bgLum, double target, double step, int dir) {
        int n = (int) Math.ceil(1.0 / step);
        for (int k = 1; k <= n; k++) {
            double l = Math.max(0, Math.min(1, hsl[2] + dir * k * step));
            long[] rgb = fromHsl(hsl[0], hsl[1], l);
            double ratio = contrast(luminance(rgb[0], rgb[1], rgb[2]), bgLum);
            if (ratio >= target) return new Found(k, new Suggestion(String.format(Locale.ROOT, "#%02X%02X%02X", rgb[0], rgb[1], rgb[2]), ratio));
            if (l <= 0 || l >= 1) break;
        }
        return null;
    }

    /** {h in 0-360, s, l in 0-1}. */
    static double[] toHsl(double r8, double g8, double b8) {
        double r = r8 / 255, g = g8 / 255, b = b8 / 255;
        double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        double l = (max + min) / 2, h = 0, s = 0;
        if (max != min) {
            double d = max - min;
            s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
            if (max == r) h = (g - b) / d + (g < b ? 6 : 0);
            else if (max == g) h = (b - r) / d + 2;
            else h = (r - g) / d + 4;
            h *= 60;
        }
        return new double[] {h, s, l};
    }

    static long[] fromHsl(double h, double s, double l) {
        if (s == 0) {
            long v = Math.round(l * 255);
            return new long[] {v, v, v};
        }
        double q = l < 0.5 ? l * (1 + s) : l + s - l * s;
        double p = 2 * l - q;
        double hk = h / 360;
        return new long[] {Math.round(hue(p, q, hk + 1.0 / 3) * 255), Math.round(hue(p, q, hk) * 255), Math.round(hue(p, q, hk - 1.0 / 3) * 255)};
    }

    private static double hue(double p, double q, double t0) {
        double t = t0 < 0 ? t0 + 1 : t0 > 1 ? t0 - 1 : t0;
        if (t < 1.0 / 6) return p + (q - p) * 6 * t;
        if (t < 0.5) return q;
        if (t < 2.0 / 3) return p + (q - p) * (2.0 / 3 - t) * 6;
        return p;
    }
}

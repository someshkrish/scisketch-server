package com.scisketch.render.mcp.lint;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Draws the lint findings on the slide picture so the model can SEE them: a box around each problem region, red for errors, orange for warnings,
 * blue for info, with the issue's number in a corner badge (the same number as in the issue list). The numbers are drawn from a tiny built-in digit
 * bitmap, not a font, because a slim server image may have no fonts installed and AWT text would then fail.
 */
public final class LintAnnotator {
    private static final String[][] DIGITS = {
            {"111", "101", "101", "101", "111"}, {"010", "110", "010", "010", "111"}, {"111", "001", "111", "100", "111"}, {"111", "001", "111", "001", "111"},
            {"101", "101", "111", "001", "001"}, {"111", "100", "111", "001", "111"}, {"111", "100", "111", "101", "111"}, {"111", "001", "010", "010", "010"},
            {"111", "101", "111", "101", "111"}, {"111", "101", "111", "001", "111"}};

    private LintAnnotator() {
    }

    /** @param canvasWidth the slide's width in canvas px; the picture may be at any resolution */
    public static byte[] annotate(byte[] png, SlideLint.Report report, double canvasWidth) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        if (img == null || canvasWidth <= 0) return png;
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(img, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            double s = img.getWidth() / canvasWidth;
            int n = 0;
            for (SlideLint.Issue issue : report.issues()) {
                n++;
                if (issue.region() == null) continue;
                Color c = colour(issue.severity());
                SlideLint.Box b = issue.region();
                int x = (int) Math.round(b.x() * s), y = (int) Math.round(b.y() * s);
                int w = Math.max(6, (int) Math.round(b.width() * s)), h = Math.max(6, (int) Math.round(b.height() * s));
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 40));
                g.fillRect(x, y, w, h);
                g.setColor(c);
                g.setStroke(new BasicStroke(Math.max(2f, (float) (2 * s))));
                g.drawRect(x, y, w, h);
                badge(g, c, n, Math.max(0, x), Math.max(0, y), Math.max(2, (int) Math.round(2.5 * Math.max(1, s))));
            }
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bytes);
        return bytes.toByteArray();
    }

    private static Color colour(String severity) {
        return switch (severity) {
            case SlideLint.ERROR -> new Color(0xE0, 0x1E, 0x2B);
            case SlideLint.WARNING -> new Color(0xF2, 0x8C, 0x00);
            default -> new Color(0x25, 0x63, 0xEB);
        };
    }

    /** A filled badge holding the number, built from the digit bitmap at {@code px} pixels per cell. */
    private static void badge(Graphics2D g, Color c, int number, int x, int y, int px) {
        String text = Integer.toString(number);
        int pad = px, cell = px, gap = px;
        int width = pad * 2 + text.length() * 3 * cell + (text.length() - 1) * gap;
        int height = pad * 2 + 5 * cell;
        g.setColor(c);
        g.fillRect(x, y, width, height);
        g.setColor(Color.WHITE);
        for (int d = 0; d < text.length(); d++) {
            String[] glyph = DIGITS[text.charAt(d) - '0'];
            int ox = x + pad + d * (3 * cell + gap);
            for (int row = 0; row < 5; row++) {
                for (int col = 0; col < 3; col++) {
                    if (glyph[row].charAt(col) == '1') g.fillRect(ox + col * cell, y + pad + row * cell, cell, cell);
                }
            }
        }
    }

    static List<String> legend() {
        return List.of("red = error", "orange = warning", "blue = info");
    }
}

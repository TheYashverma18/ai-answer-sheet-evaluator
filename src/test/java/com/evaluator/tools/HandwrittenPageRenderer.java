package com.evaluator.tools;

import com.evaluator.model.AnswerBlock;
import com.evaluator.model.Box;
import com.evaluator.model.ContentItem;
import com.evaluator.model.DiagramInfo;
import com.evaluator.model.PageTranscript;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Draws a fake "handwritten" answer-sheet page from a transcript fixture: ruled paper, a
 * margin line, question labels in the margin, and every content item written INSIDE its box.
 * Because the ink is exactly where the fixture's boxes say, the annotated PDF can be checked
 * visually before the real Gemini integration exists.
 *
 * <p>Only used to make sample data and tests; never part of the real app.
 */
public final class HandwrittenPageRenderer {

    public static final int WIDTH = 1414;    // A4 at ~171 DPI, the size the real renderer produces
    public static final int HEIGHT = 2000;
    private static final Color PAPER = new Color(252, 251, 246);
    private static final Color RULING = new Color(205, 218, 238);
    private static final Color MARGIN_LINE = new Color(236, 160, 160);
    private static final Color INK = new Color(26, 36, 112);
    private static final int MARGIN_X = 115;

    private HandwrittenPageRenderer() {
    }

    public static BufferedImage render(PageTranscript page, String studentName, String usn, long seed) {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Random rnd = new Random(seed + page.page());
            drawPaper(g, page.page());

            if (page.page() == 1 && studentName != null) {
                handwrite(g, "Name: " + studentName + "      USN: " + usn, MARGIN_X + 30, 82, 34, rnd);
            }
            for (AnswerBlock block : page.blocks()) {
                Box first = block.boundingBox();
                if (first != null && !block.writtenLabel().isBlank()) {
                    drawMarginLabel(g, block.writtenLabel(), first, rnd);
                }
                for (ContentItem item : block.items()) {
                    if (item.box() != null && item.box().isValid()) {
                        drawItem(g, item, rnd);
                    }
                }
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private static void drawPaper(Graphics2D g, int pageNo) {
        g.setColor(PAPER);
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.setColor(RULING);
        g.setStroke(new BasicStroke(2f));
        for (int y = 150; y < HEIGHT - 60; y += 52) {
            g.drawLine(0, y, WIDTH, y);
        }
        g.setColor(MARGIN_LINE);
        g.drawLine(MARGIN_X, 0, MARGIN_X, HEIGHT);
        g.setColor(new Color(150, 150, 150));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 22));
        g.drawString("Page " + pageNo, WIDTH - 140, HEIGHT - 30);
    }

    /** "Q3", "5(b)", "Q1 contd." written in the left margin at the start of the answer. */
    private static void drawMarginLabel(Graphics2D g, String label, Box box, Random rnd) {
        int y = (int) (box.yMin() / 1000.0 * HEIGHT) + 38;
        int size = 34;
        g.setFont(handFont(size));
        while (g.getFontMetrics().stringWidth(label) > MARGIN_X - 14 && size > 18) {
            size -= 2;
            g.setFont(handFont(size));
        }
        handwrite(g, label, 8, y, size, rnd);
    }

    private static void drawItem(Graphics2D g, ContentItem item, Random rnd) {
        int x0 = (int) (item.box().xMin() / 1000.0 * WIDTH);
        int y0 = (int) (item.box().yMin() / 1000.0 * HEIGHT);
        int x1 = (int) (item.box().xMax() / 1000.0 * WIDTH);
        int y1 = (int) (item.box().yMax() / 1000.0 * HEIGHT);
        switch (item.type()) {
            case DIAGRAM -> drawTree(g, item.diagram(), x0, y0, x1, y1, rnd);
            case CODE -> drawLines(g, List.of(item.text().split("\n")), x0, y0, x1, y1, rnd, true);
            case MATH -> drawLines(g, List.of(latexToPlain(item.text())), x0, y0, x1, y1, rnd, false);
            default -> drawLines(g, List.of(item.text()), x0, y0, x1, y1, rnd, false);
        }
    }

    /** Writes text inside the box, wrapping words and shrinking the font until it fits. */
    private static void drawLines(Graphics2D g, List<String> paragraphs, int x0, int y0, int x1, int y1,
                                  Random rnd, boolean keepIndent) {
        int boxW = x1 - x0;
        int boxH = y1 - y0;
        for (int size = 34; size >= 16; size -= 2) {
            g.setFont(handFont(size));
            FontMetrics fm = g.getFontMetrics();
            List<String> lines = new ArrayList<>();
            for (String p : paragraphs) {
                lines.addAll(keepIndent ? List.of(p) : wrap(p, fm, boxW));
            }
            int lineH = (int) (size * 1.35);
            if (lines.size() * lineH <= boxH + 6 || size == 16) {
                int y = y0 + fm.getAscent();
                for (String line : lines) {
                    handwrite(g, line, x0, y, size, rnd);
                    y += lineH;
                }
                return;
            }
        }
    }

    private static List<String> wrap(String text, FontMetrics fm, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (fm.stringWidth(candidate) > width && !line.isEmpty()) {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(candidate);
            }
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        return lines;
    }

    /** Draws one line with a slight random tilt and wobble, like handwriting. */
    static void handwrite(Graphics2D g, String text, int x, int y, int size, Random rnd) {
        AffineTransform saved = g.getTransform();
        g.setFont(handFont(size));
        g.setColor(INK);
        g.rotate(Math.toRadians((rnd.nextDouble() - 0.5) * 1.2), x, y);
        int dx = x;
        for (String word : text.split("(?<= )")) {     // keep the spaces
            g.drawString(word, dx, y + rnd.nextInt(5) - 2);
            dx += g.getFontMetrics().stringWidth(word);
        }
        g.setTransform(saved);
    }

    private static Font handFont(int size) {
        return new Font(Font.SERIF, Font.ITALIC, size);
    }

    /** Very small LaTeX-to-text conversion, just enough for the sample maths. */
    static String latexToPlain(String latex) {
        return latex.replaceAll("\\\\frac\\{([^}]*)}\\{([^}]*)}", "$1/$2")
                .replace("\\times", "×")
                .replace("\\ ", " ")
                .replaceAll("_\\{([^}]*)}", "_$1")
                .replace("\\", "");
    }

    // ---- binary tree diagrams -------------------------------------------------------------

    /** Draws a tree from "A -> B" edges: first child on the left, second on the right. */
    static void drawTree(Graphics2D g, DiagramInfo diagram, int x0, int y0, int x1, int y1, Random rnd) {
        if (diagram == null || diagram.nodes().isEmpty()) {
            return;
        }
        Map<String, List<String>> children = new LinkedHashMap<>();
        Map<String, String> parent = new HashMap<>();
        for (String edge : diagram.edges()) {
            String[] parts = edge.split("->");
            String from = parts[0].trim();
            String to = parts[1].trim();
            children.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
            parent.put(to, from);
        }
        String root = diagram.nodes().stream().filter(n -> !parent.containsKey(n)).findFirst()
                .orElse(diagram.nodes().get(0));

        Map<String, int[]> pos = new HashMap<>();
        int levelGap = (y1 - y0 - 120) / 2;
        place(root, children, x0, x1, y0 + 60, levelGap, pos);

        int r = 38;
        g.setStroke(new BasicStroke(3.2f));
        g.setColor(INK);
        for (Map.Entry<String, List<String>> e : children.entrySet()) {
            int[] a = pos.get(e.getKey());
            for (String c : e.getValue()) {
                int[] b = pos.get(c);
                double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
                double ux = (b[0] - a[0]) / len;
                double uy = (b[1] - a[1]) / len;
                g.drawLine((int) (a[0] + ux * r), (int) (a[1] + uy * r), (int) (b[0] - ux * r), (int) (b[1] - uy * r));
            }
        }
        for (Map.Entry<String, int[]> e : pos.entrySet()) {
            int[] p = e.getValue();
            int wobble = rnd.nextInt(5) - 2;
            g.drawOval(p[0] - r, p[1] - r + wobble, 2 * r, 2 * r);
            g.setFont(handFont(32));
            int w = g.getFontMetrics().stringWidth(e.getKey());
            handwrite(g, e.getKey(), p[0] - w / 2, p[1] + 11, 32, rnd);
        }
        for (int i = 0; i < diagram.labels().size(); i++) {
            handwrite(g, diagram.labels().get(i), x0, y1 - 10 - i * 40, 30, rnd);
        }
    }

    private static void place(String node, Map<String, List<String>> children, int left, int right, int y,
                              int levelGap, Map<String, int[]> pos) {
        pos.put(node, new int[]{(left + right) / 2, y});
        List<String> kids = children.getOrDefault(node, List.of());
        int mid = (left + right) / 2;
        if (!kids.isEmpty()) {
            place(kids.get(0), children, left, mid, y + levelGap, levelGap, pos);
        }
        if (kids.size() > 1) {
            place(kids.get(1), children, mid, right, y + levelGap, levelGap, pos);
        }
    }
}

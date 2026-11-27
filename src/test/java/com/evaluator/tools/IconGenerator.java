package com.evaluator.tools;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Dev tool: draws the app icon (an answer sheet with a tick) and writes
 * {@code packaging/app.ico} (Windows shortcut icon) and {@code src/main/resources/icons/app-*.png}
 * (window icon). Run with: {@code ./mvnw -q test-compile exec:java -Dexec.mainClass=com.evaluator.tools.IconGenerator}
 */
public final class IconGenerator {

    private IconGenerator() {
    }

    public static void main(String[] args) throws IOException {
        int[] sizes = {256, 64, 48, 32, 16};
        List<byte[]> pngs = new ArrayList<>();
        Path icons = Path.of("src/main/resources/icons");
        Files.createDirectories(icons);
        for (int size : sizes) {
            BufferedImage img = draw(size);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(img, "png", bytes);
            pngs.add(bytes.toByteArray());
            if (size == 256 || size == 64 || size == 32) {
                ImageIO.write(img, "png", icons.resolve("app-" + size + ".png").toFile());
            }
        }
        Files.createDirectories(Path.of("packaging"));
        Files.write(Path.of("packaging/app.ico"), ico(sizes, pngs));
        Files.write(Path.of("packaging/app.icns"), icns());
        System.out.println("Wrote packaging/app.ico, packaging/app.icns and src/main/resources/icons/app-*.png");
    }

    /** Indigo rounded square, a white sheet with lines, and a green tick. */
    static BufferedImage draw(int s) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0, 0, new Color(99, 110, 230), s, s, new Color(52, 62, 170)));
        g.fillRoundRect(0, 0, s, s, s / 4, s / 4);
        // the sheet
        int x = s * 26 / 100, y = s * 16 / 100, w = s * 48 / 100, h = s * 64 / 100;
        g.setColor(Color.WHITE);
        g.fillRoundRect(x, y, w, h, s / 16, s / 16);
        // lines of "handwriting"
        g.setColor(new Color(160, 168, 200));
        g.setStroke(new BasicStroke(Math.max(1, s / 40f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 0; i < 4 && s >= 32; i++) {
            int ly = y + h * (22 + i * 16) / 100;
            g.drawLine(x + w / 7, ly, x + w * (i == 3 ? 55 : 85) / 100, ly);
        }
        // green tick circle
        int c = s * 40 / 100;
        int cx = s * 60 / 100, cy = s * 58 / 100;
        g.setColor(new Color(31, 157, 85));
        g.fillOval(cx, cy, c, c);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(Math.max(1.5f, s / 22f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawPolyline(new int[]{cx + c * 26 / 100, cx + c * 43 / 100, cx + c * 74 / 100},
                new int[]{cy + c * 52 / 100, cy + c * 69 / 100, cy + c * 34 / 100}, 3);
        g.dispose();
        return img;
    }

    /**
     * A macOS .icns file: "icns" + total length, then entries of (type, length, PNG data).
     * ic07 = 128 px, ic08 = 256 px, ic09 = 512 px.
     */
    static byte[] icns() throws IOException {
        String[] types = {"ic07", "ic08", "ic09"};
        int[] sizes = {128, 256, 512};
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (int i = 0; i < types.length; i++) {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(draw(sizes[i]), "png", png);
            body.write(types[i].getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            body.write(ByteBuffer.allocate(4).putInt(8 + png.size()).array());   // big-endian
            png.writeTo(body);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("icns".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write(ByteBuffer.allocate(4).putInt(8 + body.size()).array());
        body.writeTo(out);
        return out.toByteArray();
    }

    /** A .ico file is a small header, one 16-byte entry per size, then PNG data for each size. */
    static byte[] ico(int[] sizes, List<byte[]> pngs) {
        int headerSize = 6 + 16 * sizes.length;
        int total = headerSize + pngs.stream().mapToInt(p -> p.length).sum();
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);   // reserved, type=icon, count
        int offset = headerSize;
        for (int i = 0; i < sizes.length; i++) {
            int s = sizes[i];
            b.put((byte) (s >= 256 ? 0 : s)).put((byte) (s >= 256 ? 0 : s));   // 0 means 256
            b.put((byte) 0).put((byte) 0);                                       // palette, reserved
            b.putShort((short) 1).putShort((short) 32);                          // planes, bits per pixel
            b.putInt(pngs.get(i).length).putInt(offset);
            offset += pngs.get(i).length;
        }
        pngs.forEach(b::put);
        return b.array();
    }

}

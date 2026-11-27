package com.evaluator.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;

/**
 * Desktop notification when a batch finishes (Windows / macOS system tray). Where the OS has no
 * tray support it does nothing; the Batch screen always shows the summary as well.
 */
public final class Notifier {

    private static final Logger log = LoggerFactory.getLogger(Notifier.class);
    private static TrayIcon icon;

    private Notifier() {
    }

    public static synchronized void notify(String title, String message) {
        try {
            if (!SystemTray.isSupported()) {
                return;
            }
            if (icon == null) {
                icon = new TrayIcon(trayImage(), "AI Answer Sheet Evaluator");
                icon.setImageAutoSize(true);
                SystemTray.getSystemTray().add(icon);
            }
            icon.displayMessage(title, message, TrayIcon.MessageType.INFO);
        } catch (Exception | Error e) {
            log.info("System notification not available: {}", e.toString());
        }
    }

    /**
     * Removes the tray icon. Must be called on exit: a tray icon keeps Java's AWT thread alive,
     * which would leave an invisible process holding the database lock.
     */
    public static synchronized void shutdown() {
        if (icon != null) {
            try {
                SystemTray.getSystemTray().remove(icon);
            } catch (Exception | Error e) {
                log.debug("Could not remove tray icon", e);
            }
            icon = null;
        }
    }

    /** A small indigo square with a white tick, drawn in code (no image file needed). */
    private static BufferedImage trayImage() {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(79, 91, 213));
        g.fillRoundRect(0, 0, 32, 32, 8, 8);
        g.setColor(Color.WHITE);
        g.setStroke(new java.awt.BasicStroke(4));
        g.drawPolyline(new int[]{7, 13, 25}, new int[]{17, 23, 9}, 3);
        g.dispose();
        return img;
    }
}

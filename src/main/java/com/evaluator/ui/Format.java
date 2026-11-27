package com.evaluator.ui;

import java.util.Locale;

/** Number formatting for the screens: "4", "3.5", "17.5 / 25". */
final class Format {

    private Format() {
    }

    static String marks(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) {
            return String.valueOf((long) Math.rint(v));
        }
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    static String score(double awarded, double max) {
        return marks(awarded) + " / " + marks(max);
    }

    /** Parses a marks value typed by the teacher; accepts "3,5" too. Returns null if invalid. */
    static Double parseMarks(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Double.valueOf(text.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

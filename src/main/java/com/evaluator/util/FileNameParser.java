package com.evaluator.util;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the student from a file name in the form {@code USN_Name.pdf}, for example
 * {@code 1RV23CS001_Asha_Rao.pdf} → USN "1RV23CS001", name "Asha Rao".
 * If the name doesn't follow the pattern, the USN and name are read from the sheet instead.
 */
public final class FileNameParser {

    /** A USN: letters and digits only, at least one digit, 5-15 characters. */
    private static final Pattern PATTERN = Pattern.compile("^([A-Za-z0-9]*\\d[A-Za-z0-9]*)[_\\- ]+(.+)$");

    public record Student(String usn, String name) {
    }

    private FileNameParser() {
    }

    public static Optional<Student> parse(String fileName) {
        if (fileName == null) {
            return Optional.empty();
        }
        String base = fileName.replaceFirst("(?i)\\.pdf$", "").trim();
        Matcher m = PATTERN.matcher(base);
        if (!m.matches() || m.group(1).length() < 5 || m.group(1).length() > 15) {
            return Optional.empty();
        }
        String name = m.group(2).replace('_', ' ').replaceAll("\\s+", " ").trim();
        if (name.isEmpty() || name.chars().noneMatch(Character::isLetter)) {
            return Optional.empty();
        }
        return Optional.of(new Student(m.group(1).toUpperCase(), name));
    }
}

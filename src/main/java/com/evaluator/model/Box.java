package com.evaluator.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/**
 * A bounding box exactly as Gemini returns it: {@code [y_min, x_min, y_max, x_max]},
 * each value normalised to 0..1000, origin at the TOP-LEFT of the page image.
 *
 * <p>Stored in JSON as the same 4-number array. Converting to pixels or PDF points
 * is done in one place only: {@code pdf.CoordinateMapper}.
 */
@JsonFormat(shape = JsonFormat.Shape.ARRAY)
@JsonPropertyOrder({"yMin", "xMin", "yMax", "xMax"})
public record Box(int yMin, int xMin, int yMax, int xMax) {

    public static final int SCALE = 1000;

    /** Builds a box from Gemini's 4-number list; returns null if the list is malformed. */
    public static Box fromList(List<Integer> v) {
        if (v == null || v.size() != 4) {
            return null;
        }
        // Checked one by one: List.contains(null) throws on immutable lists.
        for (Integer n : v) {
            if (n == null) {
                return null;
            }
        }
        return new Box(v.get(0), v.get(1), v.get(2), v.get(3));
    }

    /** True if every value is in 0..1000 and the box has a positive area. */
    @JsonIgnore
    public boolean isValid() {
        return inRange(yMin) && inRange(xMin) && inRange(yMax) && inRange(xMax)
                && yMax > yMin && xMax > xMin;
    }

    /** Smallest box containing both boxes. */
    public Box union(Box other) {
        return new Box(Math.min(yMin, other.yMin), Math.min(xMin, other.xMin),
                Math.max(yMax, other.yMax), Math.max(xMax, other.xMax));
    }

    private static boolean inRange(int v) {
        return v >= 0 && v <= SCALE;
    }
}

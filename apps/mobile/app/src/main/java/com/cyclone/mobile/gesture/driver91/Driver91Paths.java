package com.cyclone.mobile.gesture.driver91;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Driver 9.1: exact one-stroke geometry. No device input, approval, model, UI lookup or timing policy.
 * Coordinates are basis points in one independently approved rectangular corridor, not full-screen coordinates.
 */
public final class Driver91Paths {
    public static final int FRACTION = 10_000;
    public static final int MAX_VERTICES = 8;
    public static final int MARGIN_PX = 8;
    public static final int MIN_SIDE_PX = 64;
    public static final long MIN_DURATION_MS = 60;
    public static final long MAX_DURATION_MS = 800;

    private Driver91Paths() {}

    public enum Direction { LEFT, RIGHT, UP, DOWN }
    public enum Shape { CARDINAL, WAYPOINT }
    public enum Travel { SHORT, PAGE }

    public record Rect(int left, int top, int right, int bottom) {
        public Rect {
            if (left < 0 || top < 0 || right <= left || bottom <= top || right > 32_768 || bottom > 32_768) {
                throw new IllegalArgumentException("Invalid positive screen rectangle");
            }
        }
        public int width() { return right - left; }
        public int height() { return bottom - top; }
        public boolean contains(Rect child) {
            return child.left >= left && child.top >= top && child.right <= right && child.bottom <= bottom;
        }
    }

    /** Precisely taught finite points: no raw pixels, invalid fraction, or NaN. */
    public record NormalPoint(int u, int v) {
        public NormalPoint {
            if (u < 0 || u > FRACTION || v < 0 || v > FRACTION) {
                throw new IllegalArgumentException("Waypoint outside authorized corridor");
            }
        }
    }
    public record Pixel(double x, double y) {}

    /** A dog-leg can be expressed by explicit waypoints. No smoothing, overshoot, jitter, remap or clamping. */
    public sealed interface Intent permits Cardinal, Waypoints {
        long durationMs();
    }

    public record Cardinal(Direction direction, long durationMs, Travel travel) implements Intent {
        public Cardinal(Direction direction, long durationMs) { this(direction, durationMs, Travel.PAGE); }
        public Cardinal {
            Objects.requireNonNull(direction);
            Objects.requireNonNull(travel);
            checkDuration(durationMs);
        }
    }

    /** One continuous swipe/movement only. Long-press pickup, multi-touch and signature APIs aren't provided. */
    public record Waypoints(List<NormalPoint> vertices, long durationMs) implements Intent {
        public Waypoints {
            if (vertices == null || vertices.size() < 2 || vertices.size() > MAX_VERTICES) {
                throw new IllegalArgumentException("Expected 2–8 waypoint vertices");
            }
            vertices = List.copyOf(vertices);
            checkDuration(durationMs);
        }
    }

    /** Constructor intentionally private; only the checked planner can make renderable motion. */
    public static final class Plan {
        private final Shape shape;
        private final int displayId;
        private final long durationMs;
        private final List<Pixel> vertices;
        private final double lengthPx;

        private Plan(Shape shape, int displayId, long durationMs, List<Pixel> vertices, double lengthPx) {
            this.shape = shape;
            this.displayId = displayId;
            this.durationMs = durationMs;
            this.vertices = List.copyOf(vertices);
            this.lengthPx = lengthPx;
        }

        public Shape shape() { return shape; }
        public int displayId() { return displayId; }
        public long durationMs() { return durationMs; }
        public List<Pixel> vertices() { return vertices; }
        public double lengthPx() { return lengthPx; }
    }

    public static Plan plan(Intent intent, Rect viewport, Rect corridor, int displayId) {
        Objects.requireNonNull(intent);
        Objects.requireNonNull(viewport);
        Objects.requireNonNull(corridor);
        if (displayId != 0) throw new IllegalArgumentException("Precision stroke is foreground display 0 only");
        if (!viewport.contains(corridor) || corridor.width() < MIN_SIDE_PX || corridor.height() < MIN_SIDE_PX) {
            throw new IllegalArgumentException("Corridor must fit the current viewport without resizing or clipping");
        }

        List<NormalPoint> vertices;
        Shape shape;
        if (intent instanceof Cardinal cardinal) {
            shape = Shape.CARDINAL;
            int lo = cardinal.travel() == Travel.SHORT ? 3_300 : 1_800;
            int hi = FRACTION - lo;
            int mid = FRACTION / 2;
            vertices = switch (cardinal.direction()) {
                case LEFT -> List.of(new NormalPoint(hi, mid), new NormalPoint(lo, mid));
                case RIGHT -> List.of(new NormalPoint(lo, mid), new NormalPoint(hi, mid));
                case UP -> List.of(new NormalPoint(mid, hi), new NormalPoint(mid, lo));
                case DOWN -> List.of(new NormalPoint(mid, lo), new NormalPoint(mid, hi));
            };
        } else if (intent instanceof Waypoints waypoints) {
            shape = Shape.WAYPOINT;
            vertices = waypoints.vertices();
        } else {
            throw new IllegalArgumentException("Unsupported motion");
        }

        int x0 = corridor.left() + MARGIN_PX;
        int y0 = corridor.top() + MARGIN_PX;
        int spanX = corridor.width() - 2 * MARGIN_PX - 1;
        int spanY = corridor.height() - 2 * MARGIN_PX - 1;
        ArrayList<Pixel> points = new ArrayList<>(vertices.size());
        for (NormalPoint p : vertices) {
            points.add(new Pixel(x0 + spanX * (p.u() / (double) FRACTION), y0 + spanY * (p.v() / (double) FRACTION)));
        }

        double length = 0;
        for (int i = 1; i < points.size(); i++) {
            double segment = distance(points.get(i - 1), points.get(i));
            if (segment < 4) throw new IllegalArgumentException("Repeated or tiny segment");
            length += segment;
        }
        if (distance(points.get(0), points.get(points.size() - 1)) < 24
                || length > 2 * Math.hypot(spanX, spanY)) {
            throw new IllegalArgumentException("Path too short, prolonged, or closed for a one-stroke move");
        }

        return new Plan(shape, displayId, intent.durationMs(), points, length);
    }

    private static double distance(Pixel a, Pixel b) {
        return Math.hypot(b.x() - a.x(), b.y() - a.y());
    }

    private static void checkDuration(long durationMs) {
        if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) {
            throw new IllegalArgumentException("Out-of-range duration; no silent timing change");
        }
    }
}

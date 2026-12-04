// SPDX-License-Identifier: GPL-3.0-only
package com.flipduo.module;

import android.graphics.Path;

/** A circle or capsule perimeter flexed by two local, independently settling lobes. */
final class DockLiquidContour {
    private static final int SAMPLES = 48;
    final Path body = new Path();
    final Path rim = new Path();
    private final float[] base = new float[SAMPLES * 2];
    private final float[] normals = new float[SAMPLES * 2];
    private final float[] vertices = new float[SAMPLES * 2];
    private int width, height;
    private float radius, nearX, nearY, farX, farY, lift, lag;
    private float minX, minY, maxX, maxY, blurOutset;
    float shiftX, shiftY;
    private boolean single;
    private boolean active;

    boolean active() { return active; }
    void clear() { active = false; shiftX = shiftY = 0f; }
    float liftLight() { return Math.max(0f, Math.min(1f, lift)); }
    int blurOutset() { return active ? (int) Math.floor(blurOutset) : 0; }

    void flex(int w, int h, float x, float y, float lift, float lag) {
        if (w != width || h != height) sampleCapsule(w, h);
        shiftX = shiftY = 0f;
        active = radius > 0f && (lift != 0f || lag != 0f);
        if (!active) return;
        this.lift = lift;
        this.lag = lag;
        nearX = x;
        // A centered touch still lifts the upper skin first rather than inflating uniformly.
        nearY = y - radius * .36f;
        farX = w - nearX;
        farY = h - nearY;
        minX = minY = blurOutset = Float.POSITIVE_INFINITY;
        maxX = maxY = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vertices.length; i += 2) {
            float near = weight(base[i], base[i + 1], nearX, nearY, 1.25f);
            float far = weight(base[i], base[i + 1], farX, farY, 1.5f);
            // Lift the whole skin outwards. The point of contact adds extra curvature;
            // the other end carries a smaller, later bulge as the skin settles.
            float bodyLift = single ? .24f + .18f * near : .12f + .26f * near;
            float offset = radius * (bodyLift * lift + (.11f * far - .029f * near) * lag);
            vertices[i] = base[i] + normals[i] * offset;
            vertices[i + 1] = base[i + 1] + normals[i + 1] * offset;
            minX = Math.min(minX, vertices[i]); maxX = Math.max(maxX, vertices[i]);
            minY = Math.min(minY, vertices[i + 1]); maxY = Math.max(maxY, vertices[i + 1]);
            blurOutset = Math.min(blurOutset, offset);
        }
        trace(body);
        for (int i = 0; i < vertices.length; i++) vertices[i] -= normals[i] * radius * .028f;
        trace(rim);
    }

    void fit(float left, float top, float right, float bottom) {
        shiftX = Math.max(left - minX, Math.min(0, right - maxX));
        shiftY = Math.max(top - minY, Math.min(0, bottom - maxY));
        body.offset(shiftX, shiftY);
        rim.offset(shiftX, shiftY);
    }

    float placeGlyph(float[] center) {
        float x = center[0], y = center[1];
        float near = weight(x, y, nearX, nearY, 1.5f);
        float far = weight(x, y, farX, farY, 1.8f);
        float pull = .115f * lift * near;
        float trail = .064f * lag * far;
        center[0] += shiftX + (nearX - x) * pull + (farX - x) * trail;
        center[1] += shiftY + (nearY - y - radius * .38f) * pull + (farY - y - radius * .22f) * trail;
        return 1f + lift * (single ? .18f + .05f * near : .05f + .067f * near) + .018f * lag * far;
    }

    private float weight(float x, float y, float centerX, float centerY, float spread) {
        float dx = (x - centerX) / (radius * spread), dy = (y - centerY) / (radius * spread);
        float distance = 1f + dx * dx + dy * dy;
        return 1f / (distance * distance);
    }

    private void sampleCapsule(int w, int h) {
        width = w;
        height = h;
        radius = Math.min(w, h) / 2f;
        single = Math.max(w, h) <= Math.min(w, h) * 1.15f;
        if (radius <= 0f) return;
        boolean horizontal = w >= h;
        float span = Math.abs(w - h), arc = (float) Math.PI * radius;
        for (int i = 0; i < SAMPLES; i++) {
            float distance = i * (span + arc) * 2f / SAMPLES;
            float major, majorNormal, minorNormal;
            if (distance < span) {
                major = distance - span / 2f;
                majorNormal = 0f;
                minorNormal = -1f;
            } else if (distance < span + arc) {
                float angle = (distance - span) / radius;
                majorNormal = (float) Math.sin(angle);
                minorNormal = -(float) Math.cos(angle);
                major = span / 2f + radius * majorNormal;
            } else if (distance < 2f * span + arc) {
                major = span * 1.5f + arc - distance;
                majorNormal = 0f;
                minorNormal = 1f;
            } else {
                float angle = (distance - 2f * span - arc) / radius;
                majorNormal = -(float) Math.sin(angle);
                minorNormal = (float) Math.cos(angle);
                major = -span / 2f + radius * majorNormal;
            }
            float minor = radius * minorNormal;
            int j = i * 2;
            base[j] = w / 2f + (horizontal ? major : minor);
            base[j + 1] = h / 2f + (horizontal ? minor : major);
            normals[j] = horizontal ? majorNormal : minorNormal;
            normals[j + 1] = horizontal ? minorNormal : majorNormal;
        }
    }

    private void trace(Path path) {
        path.rewind();
        path.moveTo(vertices[0], vertices[1]);
        int count = vertices.length;
        // The closed spline shares tangents across adjacent spans, including the cap seams.
        for (int point = 0; point < count; point += 2) {
            int before = (point + count - 2) % count;
            int next = (point + 2) % count;
            int after = (point + 4) % count;
            path.cubicTo(vertices[point] + (vertices[next] - vertices[before]) / 6f,
                    vertices[point + 1] + (vertices[next + 1] - vertices[before + 1]) / 6f,
                    vertices[next] - (vertices[after] - vertices[point]) / 6f,
                    vertices[next + 1] - (vertices[after + 1] - vertices[point + 1]) / 6f,
                    vertices[next], vertices[next + 1]);
        }
        path.close();
    }
}

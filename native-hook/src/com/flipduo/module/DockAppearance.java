package com.flipduo.module;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Fixed black native side region, with subtle dark glass controls. Only the application's seam corners are masked. */
final class DockAppearance {
    boolean dark;
    int ink, secondary, shadow;
    float immersion, darkness;
    boolean desktopGlass;
    private Integer wallpaper;
    private int toneVersion;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RectF[] groups;
    private Drawable[] surfaces;

    DockAppearance() {
        this(false, true);
    }
    DockAppearance(boolean immersive, boolean dark) {
        tone(immersive ? 1 : 0, dark ? 1 : 0, dark ? 0xfff3f4f6 : 0xff20252c,
                dark ? 0xffd7dde5 : 0xff454e58);
        layout(new DockLayout());
    }

    void tone(float immersion, float darkness, int ink, int secondary) {
        if (this.immersion != immersion || this.darkness != darkness) toneVersion++;
        this.immersion = immersion; this.darkness = darkness; dark = darkness > .5f;
        this.ink = ink; this.secondary = secondary;
        shadow = blend(0x50000000, 0x24000000, immersion);
    }
    void desktopGlass(boolean desktop, Integer color) {
        if (desktopGlass == desktop && java.util.Objects.equals(wallpaper, color)) return;
        desktopGlass = desktop;
        wallpaper = color;
        toneVersion++;
    }
    static int blend(int from, int to, float p) {
        int result = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int a = (from >>> shift) & 255, b = (to >>> shift) & 255;
            result |= Math.round(a + (b - a) * p) << shift;
        }
        return result;
    }

    void layout(DockLayout layout) {
        java.util.ArrayList<RectF> result = new java.util.ArrayList<>();
        for (int anchor : DockLayout.UNITS) result.add(new RectF(layout.x[anchor], layout.y[anchor],
                layout.x[anchor] + 156, layout.y[anchor] + 156 * DockLayout.members(anchor)));
        groups = result.toArray(new RectF[0]); surfaces = new Drawable[groups.length];
        for (int i = 0; i < groups.length; i++) surfaces[i] = surface();
    }

    void drawGroups(Canvas canvas, float scale) {
        for (int i = 0; i < groups.length; i++) {
            RectF group = groups[i]; canvas.save(); canvas.scale(scale, scale, group.centerX(), group.centerY());
            canvas.translate(group.left, group.top);
            surfaces[i].setBounds(0, 0, Math.round(group.width()), Math.round(group.height())); surfaces[i].draw(canvas);
            canvas.restore();
        }
        paint.setShader(null);
    }

    Drawable surface() { return surface(false); }
    Drawable surface(boolean blurred) { return surface(blurred, null); }
    Drawable surface(boolean blurred, DockLiquidContour contour) { return new GlassSurface(this, blurred, contour); }

    private static final class GlassSurface extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DockAppearance tone;
        private final boolean blurred;
        private final DockLiquidContour contour;
        private int version = -1, alpha = 255;
        private Shader fill, rim, insetShade, innerLight;
        GlassSurface(DockAppearance tone, boolean blurred, DockLiquidContour contour) {
            this.tone = tone; this.blurred = blurred; this.contour = contour;
        }
        private int[] palette(int[] normal, int[] light, int[] dark) {
            int[] values = new int[normal.length];
            for (int i = 0; i < values.length; i++)
                values[i] = blend(normal[i], blend(light[i], dark[i], tone.darkness), tone.immersion);
            return values;
        }
        private int[] desktopFace() {
            int[] light = blurred ? new int[]{0x7efbfeff, 0x52f4f8fb, 0x66e7f1f8} : new int[]{0xb7fbfeff, 0xa2edf5fc, 0xace0eaf3};
            int[] dark = blurred ? new int[]{0x34485969, 0x30203243, 0x42172433} : new int[]{0x75465768, 0x77253646, 0x8f171f2b};
            for (int i = 0; i < light.length; i++) {
                int color = blend(light[i], dark[i], tone.darkness);
                if (tone.wallpaper != null) {
                    // Its neutral variant adds wallpaper hue without replacing the live backdrop or its luminance.
                    int accent = 0xff000000 | tone.wallpaper;
                    color = (color & 0xff000000) | (blend(color, accent, .32f) & 0xffffff);
                }
                light[i] = color;
            }
            return light;
        }
        @Override protected void onBoundsChange(Rect b) {
            version = tone.toneVersion;
            fill = new LinearGradient(0, 0, b.width() * .67f, b.height(), tone.desktopGlass ? desktopFace() : palette(
                    new int[]{0xff29292c,0xff1d1d20,0xff171719},
                    blurred ? new int[]{0x9cffffff,0x66ffffff,0x81fafbfd} : new int[]{0xfffdfdfe,0xfff5f6f7,0xffeceef1},
                    blurred ? new int[]{0x555b6069,0x412c3037,0x4d20252b} : new int[]{0xf43a3c42,0xf126272b,0xf41c1d20}),
                    new float[]{0,.46f,1}, Shader.TileMode.CLAMP);
            float edge = Math.min(b.width(), b.height());
            // Keep the glint's width tied to the short axis. A two-key capsule has the same
            // glass thickness as a circle, even when the whole layout rotates.
            rim = new LinearGradient(0, 0, b.width(), b.height(), palette(
                    new int[]{0x90ffffff,0x26ffffff,0x12ffffff,0x58ffffff},
                    new int[]{0x64ffffff,0x240e131b,0x220e131b,0x70ffffff},
                    new int[]{0x99ffffff,0x2affffff,0x18ffffff,0x65ffffff}),
                    new float[]{0,.29f,.68f,1}, Shader.TileMode.CLAMP);
            insetShade = new LinearGradient(0, 0, 0, b.height(), tone.desktopGlass ? new int[]{0x1e101923, 0x00101923, 0x21101923} : palette(
                    new int[]{0x24000000,0x00000000,0x47000000},
                    new int[]{0x17000000,0x00000000,0x2b293443},
                    new int[]{0x25000000,0x00000000,0x43000000}), new float[]{0,.48f,1}, Shader.TileMode.CLAMP);
            innerLight = new LinearGradient(0, 0, b.width() * .35f, edge, palette(
                    new int[]{0x3cffffff,0x13ffffff,0x00ffffff},
                    new int[]{0xe0ffffff,0x65ffffff,0x14ffffff},
                    new int[]{0x4affffff,0x18ffffff,0x00ffffff}), new float[]{0,.36f,1}, Shader.TileMode.CLAMP);
        }
        @Override public void draw(Canvas c) {
            if (version != tone.toneVersion) onBoundsChange(getBounds());
            Rect b = getBounds(); float r = Math.min(b.width(), b.height()) / 2f;
            p.setAlpha(alpha);
            p.setStyle(Paint.Style.FILL); p.setShader(fill);
            boolean flexed = contour != null && contour.active();
            if (flexed) c.drawPath(contour.body, p);
            else c.drawRoundRect(0, 0, b.width(), b.height(), r, r, p);
            if (flexed && tone.desktopGlass) {
                p.setShader(null); p.setColor(0xfff4fbff);
                p.setAlpha(Math.round(alpha * contour.liftLight() * (.18f - .09f * tone.darkness)));
                c.drawPath(contour.body, p);
                p.setAlpha(alpha);
            }
            if (r > 2f) {
                float edge = r * .022f;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(edge * 2.6f); p.setShader(insetShade);
                drawRim(c, b, r, edge * 2, flexed);
                p.setStrokeWidth(edge); p.setShader(innerLight);
                drawRim(c, b, r, edge * 1.65f, flexed);
                p.setStrokeWidth(edge); p.setShader(rim);
                drawRim(c, b, r, edge / 2, flexed);
            }
            p.setShader(null);
        }
        private void drawRim(Canvas canvas, Rect bounds, float radius, float inset, boolean flexed) {
            if (flexed) canvas.drawPath(contour.rim, p);
            else canvas.drawRoundRect(inset, inset, bounds.width() - inset, bounds.height() - inset, radius - inset, radius - inset, p);
        }
        @Override public void setAlpha(int alpha) { this.alpha = alpha; p.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { p.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    Drawable column(boolean bottomControls, CoverGeometry geometry, boolean rounded, boolean symmetric) {
        return new Column(bottomControls, geometry, rounded, symmetric);
    }

    static final class Column extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int alpha = 255;
        private final boolean bottom;
        private final int topRadius, bottomRadius, nominalExtension;
        private int extension;
        private final int physicalTop, physicalBottom;
        private final Path corners = new Path();
        private final Path outline = new Path();
        private final Matrix mirror = new Matrix();
        Column(boolean bottom, CoverGeometry geometry, boolean rounded, boolean symmetric) {
            this.bottom = bottom;
            topRadius = geometry.appTop(bottom, rounded, symmetric); bottomRadius = geometry.appBottom(bottom, rounded, symmetric);
            physicalTop = geometry.top(bottom); physicalBottom = geometry.bottom(bottom);
            nominalExtension = geometry.appExtension(rounded, symmetric); extension = nominalExtension;
        }
        @Override protected void onBoundsChange(Rect b) {
            // A large read-only ring may need transparent app-side room even with seam corners disabled.
            extension = Math.max(nominalExtension, b.width() - DockSpec.WIDTH - DockSpec.SEAM_BLEED);
            corners.reset();
            if (extension > 0) {
                // Corner-only masks over the app boundary. Middle content and all input remain untouched.
                corners.moveTo(extension - topRadius, 0); corners.lineTo(extension, 0); corners.lineTo(extension, topRadius);
                corners.arcTo(new RectF(extension - 2 * topRadius, 0, extension, 2 * topRadius), 0, -90); corners.close();
                corners.moveTo(extension - bottomRadius, b.height()); corners.lineTo(extension, b.height()); corners.lineTo(extension, b.height() - bottomRadius);
                corners.arcTo(new RectF(extension - 2 * bottomRadius, b.height() - 2 * bottomRadius, extension, b.height()), 0, 90); corners.close();
            }
            outline.set(corners);
            Path body = new Path(); body.addRect(extension, 0, b.width(), b.height(), Path.Direction.CW);
            outline.op(body, Path.Op.UNION);
            if (bottom) { mirror.setScale(-1, 1); mirror.postTranslate(b.width(), 0); outline.transform(mirror); }
            // This is the exact ink boundary, not an intersection with the physical panel mask.
            // Hardware clips the settled panel once; pre-clipping here would attenuate edge pixels twice.
        }
        Path outline() { return outline; }
        /** Concave app seam masks are correct while touching the screen edge, but become pointed
         * wedges when peeled away. Blend them into the convex sheet caps before the main movement.
         */
        void materialPoint(float x, float y, float release, float[] out) {
            float width = getBounds().width(), height = getBounds().height();
            if (bottom) { x = width - x; y = height - y; }
            float appTop = bottom ? bottomRadius : topRadius, appBottom = bottom ? topRadius : bottomRadius;
            float panelTop = bottom ? physicalBottom : physicalTop, panelBottom = bottom ? physicalTop : physicalBottom;
            float originalLeft = extension, materialLeft = extension, materialRight = width;
            if (appTop > 0 && y < appTop) originalLeft -= appTop - arc(appTop, y);
            else if (appBottom > 0 && height - y < appBottom) originalLeft -= appBottom - arc(appBottom, height - y);
            if (panelTop > 0 && y < panelTop) {
                float inset = panelTop - arc(panelTop, y); materialLeft += inset; materialRight -= inset;
            } else if (panelBottom > 0 && height - y < panelBottom) {
                float inset = panelBottom - arc(panelBottom, height - y); materialLeft += inset; materialRight -= inset;
            }
            float left = originalLeft + (materialLeft - originalLeft) * release;
            float right = width + (materialRight - width) * release;
            x = left + (x - originalLeft) / (width - originalLeft) * (right - left);
            out[0] = bottom ? width - x : x; out[1] = bottom ? height - y : y;
        }
        private static float arc(float radius, float distance) {
            return (float) Math.sqrt(Math.max(0, radius * radius - (distance - radius) * (distance - radius)));
        }
        @Override public void draw(Canvas c) {
            c.save();
            if (bottom) { c.translate(getBounds().width(), 0); c.scale(-1, 1); }
            paint.setShader(null); paint.setColor(Color.BLACK); paint.setAlpha(alpha);
            c.drawPath(corners, paint);
            c.drawRect(extension, 0, getBounds().width(), getBounds().height(), paint);
            c.restore();
        }
        @Override public void setAlpha(int a) { alpha = a; invalidateSelf(); }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}

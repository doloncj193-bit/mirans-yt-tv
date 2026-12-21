package com.noredirect.yttv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Crystal-clear iOS-style Liquid Glass pill background.
 * Captures the live strip behind the bar at higher resolution with a gentle optical blur,
 * subtle saturation boost, slight lens zoom refraction, sheer translucent glass tint,
 * thin specular rim lighting, and crisp top/bottom edge reflections.
 * Compatible with Android 4.4 (API 19) through Android 15+.
 */
public class LiquidGlassNavBackground extends View {

    private static final int DOWNSCALE = 6;
    private static final int BLUR_RADIUS = 2;
    private static final float LENS_ZOOM = 1.07f;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint diagSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint topHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outerRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cornerGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path clipPath = new Path();
    private final RectF pillRect = new RectF();
    private final RectF outerRimRect = new RectF();
    private final RectF innerRimRect = new RectF();
    private final RectF srcDestRect = new RectF();
    private final int[] targetLoc = new int[2];
    private final int[] selfLoc = new int[2];

    private View blurTarget;
    private Bitmap snapshot;
    private Canvas snapshotCanvas;
    private int[] pixels;
    private int[] tempPixels;
    private boolean isCapturing = false;
    private float density = 1f;

    public LiquidGlassNavBackground(Context context) {
        super(context);
        init(context);
    }

    public LiquidGlassNavBackground(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;

        // Boost color saturation behind the glass so thumbnails glow vividly through it.
        ColorMatrix satMatrix = new ColorMatrix();
        satMatrix.setSaturation(1.38f);
        bitmapPaint.setColorFilter(new ColorMatrixColorFilter(satMatrix));

        outerRimPaint.setStyle(Paint.Style.STROKE);
        outerRimPaint.setStrokeWidth(Math.max(1f, 1.05f * density));

        innerRimPaint.setStyle(Paint.Style.STROKE);
        innerRimPaint.setStrokeWidth(Math.max(1f, 1.4f * density));

        topHighlightPaint.setStyle(Paint.Style.STROKE);
        topHighlightPaint.setStrokeWidth(Math.max(1.5f, 1.8f * density));

        setWillNotDraw(false);
    }

    public void setBlurTarget(View target) {
        this.blurTarget = target;
        invalidate();
    }

    public void refreshGlass() {
        if (getVisibility() == VISIBLE) {
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        float radius = h / 2f;
        pillRect.set(0f, 0f, w, h);

        float outerHalf = outerRimPaint.getStrokeWidth() / 2f;
        outerRimRect.set(outerHalf, outerHalf, w - outerHalf, h - outerHalf);

        float innerInset = outerRimPaint.getStrokeWidth() + (innerRimPaint.getStrokeWidth() * 0.55f);
        innerRimRect.set(innerInset, innerInset, w - innerInset, h - innerInset);

        // Slight zoom gives the subtle curved-lens refraction feel of iOS Liquid Glass.
        float extraW = w * (LENS_ZOOM - 1f) * 0.5f;
        float extraH = h * (LENS_ZOOM - 1f) * 0.5f;
        srcDestRect.set(-extraW, -extraH, w + extraW, h + extraH);

        clipPath.reset();
        clipPath.addRoundRect(pillRect, radius, radius, Path.Direction.CW);

        // Sheer crystal tint (very light, never muddy black).
        tintPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{
                        Color.argb(46, 255, 255, 255),
                        Color.argb(26, 24, 24, 30),
                        Color.argb(58, 12, 12, 18)
                },
                new float[]{0f, 0.34f, 1f},
                Shader.TileMode.CLAMP
        ));

        // Subtle diagonal optical sheen across the glass surface.
        diagSheenPaint.setShader(new LinearGradient(
                0f, 0f, w * 0.65f, h * 0.9f,
                new int[]{
                        Color.argb(42, 255, 255, 255),
                        Color.argb(8, 255, 255, 255),
                        Color.argb(0, 255, 255, 255)
                },
                new float[]{0f, 0.42f, 1f},
                Shader.TileMode.CLAMP
        ));

        // Soft corner specular glints like bent light inside thick glass.
        cornerGlowPaint.setShader(new RadialGradient(
                w * 0.22f, -h * 0.25f, w * 0.48f,
                Color.argb(52, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Shader.TileMode.CLAMP
        ));

        // Razor-crisp specular rim stroke: bright top & bottom bounce, transparent mid edges.
        outerRimPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{
                        Color.argb(220, 255, 255, 255),
                        Color.argb(66, 255, 255, 255),
                        Color.argb(26, 255, 255, 255),
                        Color.argb(128, 255, 255, 255)
                },
                new float[]{0f, 0.28f, 0.62f, 1f},
                Shader.TileMode.CLAMP
        ));

        // Soft inner refraction bevel right inside the bright rim.
        innerRimPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{
                        Color.argb(88, 255, 255, 255),
                        Color.argb(0, 255, 255, 255),
                        Color.argb(46, 255, 255, 255)
                },
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP
        ));

        // Crisp concentrated top specular lip.
        topHighlightPaint.setShader(new LinearGradient(
                w * 0.08f, 0f, w * 0.92f, 0f,
                new int[]{
                        Color.argb(0, 255, 255, 255),
                        Color.argb(190, 255, 255, 255),
                        Color.argb(72, 255, 255, 255),
                        Color.argb(150, 255, 255, 255),
                        Color.argb(0, 255, 255, 255)
                },
                new float[]{0f, 0.22f, 0.52f, 0.80f, 1f},
                Shader.TileMode.CLAMP
        ));

        int bw = Math.max(12, w / DOWNSCALE);
        int bh = Math.max(8, h / DOWNSCALE);
        if (snapshot == null || snapshot.getWidth() != bw || snapshot.getHeight() != bh) {
            if (snapshot != null && !snapshot.isRecycled()) {
                snapshot.recycle();
            }
            snapshot = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            snapshotCanvas = new Canvas(snapshot);
            int total = bw * bh;
            pixels = new int[total];
            tempPixels = new int[total];
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        if (!isCapturing && blurTarget != null && snapshot != null && blurTarget.getWidth() > 0 && blurTarget.getHeight() > 0) {
            captureAndBlurTarget();
        }

        float radius = h / 2f;
        canvas.save();
        canvas.clipPath(clipPath);

        if (snapshot != null) {
            canvas.drawBitmap(snapshot, null, srcDestRect, bitmapPaint);
        } else {
            canvas.drawColor(Color.argb(64, 24, 24, 30));
        }

        // Sheer optical tint + diagonal light sheen + top-left corner glint.
        canvas.drawRect(pillRect, tintPaint);
        canvas.drawRect(pillRect, diagSheenPaint);
        canvas.drawRect(pillRect, cornerGlowPaint);

        // Soft inner glass bevel.
        canvas.drawRoundRect(innerRimRect, radius, radius, innerRimPaint);

        // Crisp thin top specular lip.
        float lipInset = radius * 0.82f;
        canvas.drawLine(lipInset, outerRimPaint.getStrokeWidth() + 1f, w - lipInset, outerRimPaint.getStrokeWidth() + 1f, topHighlightPaint);
        canvas.restore();

        // Outer optical hairline rim.
        canvas.drawRoundRect(outerRimRect, radius, radius, outerRimPaint);
    }

    private void captureAndBlurTarget() {
        isCapturing = true;
        try {
            int bw = snapshot.getWidth();
            int bh = snapshot.getHeight();
            blurTarget.getLocationOnScreen(targetLoc);
            getLocationOnScreen(selfLoc);

            float dx = targetLoc[0] - selfLoc[0];
            float dy = targetLoc[1] - selfLoc[1];
            float scaleX = (float) bw / getWidth();
            float scaleY = (float) bh / getHeight();

            snapshot.eraseColor(Color.rgb(18, 18, 22));
            int saveCount = snapshotCanvas.save();
            snapshotCanvas.scale(scaleX, scaleY);
            snapshotCanvas.translate(dx, dy);
            blurTarget.draw(snapshotCanvas);
            snapshotCanvas.restoreToCount(saveCount);

            // Light single-pass separable box blur keeps shapes & colors clearly recognizable.
            snapshot.getPixels(pixels, 0, bw, 0, 0, bw, bh);
            boxBlurPass(pixels, tempPixels, bw, bh, BLUR_RADIUS, true);
            boxBlurPass(tempPixels, pixels, bw, bh, BLUR_RADIUS, false);
            snapshot.setPixels(pixels, 0, bw, 0, 0, bw, bh);
        } catch (Throwable ignored) {
            // Fall back to sheer translucent tint if target cannot be drawn.
        } finally {
            isCapturing = false;
        }
    }

    private static void boxBlurPass(int[] src, int[] dst, int w, int h, int radius, boolean horizontal) {
        if (horizontal) {
            for (int y = 0; y < h; y++) {
                int rowOffset = y * w;
                for (int x = 0; x < w; x++) {
                    int rSum = 0;
                    int gSum = 0;
                    int bSum = 0;
                    int count = 0;
                    int start = Math.max(0, x - radius);
                    int end = Math.min(w - 1, x + radius);
                    for (int ix = start; ix <= end; ix++) {
                        int c = src[rowOffset + ix];
                        rSum += (c >> 16) & 0xFF;
                        gSum += (c >> 8) & 0xFF;
                        bSum += c & 0xFF;
                        count++;
                    }
                    dst[rowOffset + x] = 0xFF000000
                            | ((rSum / count) << 16)
                            | ((gSum / count) << 8)
                            | (bSum / count);
                }
            }
        } else {
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    int rSum = 0;
                    int gSum = 0;
                    int bSum = 0;
                    int count = 0;
                    int start = Math.max(0, y - radius);
                    int end = Math.min(h - 1, y + radius);
                    for (int iy = start; iy <= end; iy++) {
                        int c = src[iy * w + x];
                        rSum += (c >> 16) & 0xFF;
                        gSum += (c >> 8) & 0xFF;
                        bSum += c & 0xFF;
                        count++;
                    }
                    dst[y * w + x] = 0xFF000000
                            | ((rSum / count) << 16)
                            | ((gSum / count) << 8)
                            | (bSum / count);
                }
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (snapshot != null && !snapshot.isRecycled()) {
            snapshot.recycle();
            snapshot = null;
        }
        snapshotCanvas = null;
        pixels = null;
        tempPixels = null;
        super.onDetachedFromWindow();
    }
}

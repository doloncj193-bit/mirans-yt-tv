package com.noredirect.yttv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Lightweight frosted liquid-glass pill background that captures and blurs
 * the strip of scrolling video content directly underneath it in real time.
 * Zero external dependencies; works cleanly on Android 4.4 (API 19) through Android 15+.
 */
public class LiquidGlassNavBackground extends View {

    private static final int DOWNSCALE = 12;
    private static final int BLUR_RADIUS = 3;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF pillRect = new RectF();
    private final RectF rimRect = new RectF();
    private final Rect destRect = new Rect();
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
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, 1.15f * density));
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
        float halfStroke = rimPaint.getStrokeWidth() / 2f;
        rimRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);
        destRect.set(0, 0, w, h);

        clipPath.reset();
        clipPath.addRoundRect(pillRect, radius, radius, Path.Direction.CW);

        tintPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                Color.argb(122, 18, 18, 22),
                Color.argb(168, 10, 10, 14),
                Shader.TileMode.CLAMP
        ));
        sheenPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h * 0.55f,
                Color.argb(56, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Shader.TileMode.CLAMP
        ));
        rimPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{
                        Color.argb(138, 255, 255, 255),
                        Color.argb(58, 255, 255, 255),
                        Color.argb(102, 255, 255, 255)
                },
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP
        ));

        int bw = Math.max(8, w / DOWNSCALE);
        int bh = Math.max(6, h / DOWNSCALE);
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
            canvas.drawBitmap(snapshot, null, destRect, bitmapPaint);
        } else {
            canvas.drawColor(Color.argb(190, 16, 16, 20));
        }
        canvas.drawRect(pillRect, tintPaint);
        canvas.drawRect(0f, 0f, w, h * 0.55f, sheenPaint);
        canvas.restore();

        canvas.drawRoundRect(rimRect, radius, radius, rimPaint);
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

            snapshot.eraseColor(Color.rgb(15, 15, 18));
            int saveCount = snapshotCanvas.save();
            snapshotCanvas.scale(scaleX, scaleY);
            snapshotCanvas.translate(dx, dy);
            blurTarget.draw(snapshotCanvas);
            snapshotCanvas.restoreToCount(saveCount);

            // 2-pass separable box blur gives a smooth Gaussian-like frosted glow at tiny cost.
            snapshot.getPixels(pixels, 0, bw, 0, 0, bw, bh);
            boxBlurPass(pixels, tempPixels, bw, bh, BLUR_RADIUS, true);
            boxBlurPass(tempPixels, pixels, bw, bh, BLUR_RADIUS, false);
            boxBlurPass(pixels, tempPixels, bw, bh, BLUR_RADIUS, true);
            boxBlurPass(tempPixels, pixels, bw, bh, BLUR_RADIUS, false);
            snapshot.setPixels(pixels, 0, bw, 0, 0, bw, bh);
        } catch (Throwable ignored) {
            // Fall back to translucent dark glass tint if target cannot be drawn.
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

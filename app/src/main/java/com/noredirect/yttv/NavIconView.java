package com.noredirect.yttv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Crisp Canvas-drawn navigation icons (Home, Shorts, Categories, Library, Profile)
 * with active filled YouTube red and inactive crisp white outline states.
 * 100% compatible with Android 4.4 (API 19) through Android 15+.
 */
public class NavIconView extends View {

    public static final int ICON_HOME = 0;
    public static final int ICON_SHORTS = 1;
    public static final int ICON_CATEGORIES = 2;
    public static final int ICON_LIBRARY = 3;
    public static final int ICON_PROFILE = 4;
    public static final int ICON_BACK = 5;
    public static final int ICON_VOL_ON = 6;
    public static final int ICON_VOL_OFF = 7;
    public static final int ICON_PREV_TRACK = 8;
    public static final int ICON_NEXT_TRACK = 9;

    private static final int COLOR_ACTIVE = Color.parseColor("#FF2636");
    private static final int COLOR_INACTIVE = Color.parseColor("#F2F2F2");

    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private int iconType = ICON_HOME;
    private boolean isActive = false;

    public NavIconView(Context context) {
        super(context);
        init();
    }

    public NavIconView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint.setStyle(Paint.Style.FILL);
        cutPaint.setStyle(Paint.Style.FILL);
        cutPaint.setColor(Color.parseColor("#241518"));
    }

    public void setIconType(int iconType) {
        this.iconType = iconType;
        invalidate();
    }

    public void setActive(boolean active) {
        if (this.isActive != active) {
            this.isActive = active;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float size = Math.min(w, h);
        float ox = (w - size) / 2f;
        float oy = (h - size) / 2f;
        float sw = Math.max(1.5f, size * 0.075f);

        int color = isActive ? COLOR_ACTIVE : COLOR_INACTIVE;
        strokePaint.setColor(color);
        strokePaint.setStrokeWidth(sw);
        fillPaint.setColor(color);

        canvas.save();
        canvas.translate(ox, oy);
        float s = size / 24f;
        canvas.scale(s, s);
        strokePaint.setStrokeWidth(1.8f);

        switch (iconType) {
            case ICON_HOME:
                drawHome(canvas);
                break;
            case ICON_SHORTS:
                drawShorts(canvas);
                break;
            case ICON_CATEGORIES:
                drawCategories(canvas);
                break;
            case ICON_LIBRARY:
                drawLibrary(canvas);
                break;
            case ICON_PROFILE:
                drawProfile(canvas);
                break;
            case ICON_BACK:
                drawBackArrow(canvas);
                break;
            case ICON_VOL_ON:
                drawVolume(canvas, false);
                break;
            case ICON_VOL_OFF:
                drawVolume(canvas, true);
                break;
            case ICON_PREV_TRACK:
                drawPrevTrack(canvas);
                break;
            case ICON_NEXT_TRACK:
                drawNextTrack(canvas);
                break;
            default:
                break;
        }

        canvas.restore();
    }

    private void drawHome(Canvas canvas) {
        path.reset();
        path.moveTo(3.5f, 10.5f);
        path.lineTo(12f, 3.2f);
        path.lineTo(20.5f, 10.5f);
        path.lineTo(19f, 10.5f);
        path.lineTo(19f, 20f);
        path.lineTo(14.5f, 20f);
        path.lineTo(14.5f, 14f);
        path.lineTo(9.5f, 14f);
        path.lineTo(9.5f, 20f);
        path.lineTo(5f, 20f);
        path.lineTo(5f, 10.5f);
        path.close();

        if (isActive) {
            canvas.drawPath(path, fillPaint);
        } else {
            canvas.drawPath(path, strokePaint);
        }
    }

    private void drawShorts(Canvas canvas) {
        path.reset();
        path.moveTo(15.6f, 2.8f);
        path.lineTo(8.3f, 6.9f);
        path.cubicTo(6.3f, 8.0f, 6.2f, 10.9f, 8.2f, 12.1f);
        path.lineTo(9.5f, 12.9f);
        path.lineTo(8.2f, 13.7f);
        path.cubicTo(6.2f, 14.9f, 6.3f, 17.8f, 8.3f, 18.9f);
        path.lineTo(10.8f, 20.3f);
        path.cubicTo(12.2f, 21.1f, 14.0f, 20.9f, 15.1f, 19.7f);
        path.lineTo(17.7f, 16.5f);
        path.cubicTo(18.7f, 15.2f, 18.4f, 13.2f, 16.9f, 12.4f);
        path.lineTo(15.2f, 11.4f);
        path.lineTo(16.6f, 10.6f);
        path.cubicTo(18.4f, 9.6f, 18.8f, 7.2f, 17.5f, 5.6f);
        path.cubicTo(17.0f, 4.9f, 16.3f, 3.3f, 15.6f, 2.8f);
        path.close();

        if (isActive) {
            canvas.drawPath(path, fillPaint);
            path.reset();
            path.moveTo(10.4f, 9.6f);
            path.lineTo(15.2f, 12.2f);
            path.lineTo(10.4f, 14.8f);
            path.close();
            cutPaint.setColor(Color.WHITE);
            canvas.drawPath(path, cutPaint);
        } else {
            canvas.drawPath(path, strokePaint);
            path.reset();
            path.moveTo(10.5f, 9.6f);
            path.lineTo(15.0f, 12.2f);
            path.lineTo(10.5f, 14.8f);
            path.close();
            canvas.drawPath(path, fillPaint);
        }
    }

    private void drawCategories(Canvas canvas) {
        Paint p = isActive ? fillPaint : strokePaint;
        float r = 1.6f;
        rect.set(3.8f, 3.8f, 10.2f, 10.2f);
        canvas.drawRoundRect(rect, r, r, p);
        rect.set(13.8f, 3.8f, 20.2f, 10.2f);
        canvas.drawRoundRect(rect, r, r, p);
        rect.set(3.8f, 13.8f, 10.2f, 20.2f);
        canvas.drawRoundRect(rect, r, r, p);
        rect.set(13.8f, 13.8f, 20.2f, 20.2f);
        canvas.drawRoundRect(rect, r, r, p);
    }

    private void drawLibrary(Canvas canvas) {
        // Back stacked card outline
        path.reset();
        path.moveTo(4f, 7.5f);
        path.lineTo(4f, 19.5f);
        path.lineTo(16.5f, 19.5f);
        canvas.drawPath(path, strokePaint);

        // Front video card
        rect.set(7.5f, 4f, 20.2f, 16f);
        if (isActive) {
            canvas.drawRoundRect(rect, 2f, 2f, fillPaint);
            path.reset();
            path.moveTo(12.2f, 7.7f);
            path.lineTo(16.4f, 10f);
            path.lineTo(12.2f, 12.3f);
            path.close();
            cutPaint.setColor(Color.WHITE);
            canvas.drawPath(path, cutPaint);
        } else {
            canvas.drawRoundRect(rect, 2f, 2f, strokePaint);
            path.reset();
            path.moveTo(12.2f, 7.7f);
            path.lineTo(16.4f, 10f);
            path.lineTo(12.2f, 12.3f);
            path.close();
            canvas.drawPath(path, fillPaint);
        }
    }

    private void drawProfile(Canvas canvas) {
        if (isActive) {
            canvas.drawCircle(12f, 7.8f, 3.8f, fillPaint);
            path.reset();
            path.moveTo(4.2f, 20.2f);
            path.cubicTo(4.2f, 15.6f, 7.7f, 13.5f, 12f, 13.5f);
            path.cubicTo(16.3f, 13.5f, 19.8f, 15.6f, 19.8f, 20.2f);
            path.close();
            canvas.drawPath(path, fillPaint);
        } else {
            canvas.drawCircle(12f, 7.8f, 3.7f, strokePaint);
            path.reset();
            path.moveTo(4.5f, 20f);
            path.cubicTo(4.5f, 15.7f, 7.8f, 13.6f, 12f, 13.6f);
            path.cubicTo(16.2f, 13.6f, 19.5f, 15.7f, 19.5f, 20f);
            path.close();
            canvas.drawPath(path, strokePaint);
        }
    }

    private void drawBackArrow(Canvas canvas) {
        strokePaint.setColor(Color.WHITE);
        strokePaint.setStrokeWidth(2.15f);
        // Centered chevron + shaft (YouTube Shorts back arrow)
        path.reset();
        path.moveTo(11.6f, 5.5f);
        path.lineTo(5.2f, 12f);
        path.lineTo(11.6f, 18.5f);
        canvas.drawPath(path, strokePaint);
        canvas.drawLine(5.8f, 12f, 19.2f, 12f, strokePaint);
    }

    private void drawVolume(Canvas canvas, boolean muted) {
        strokePaint.setColor(Color.WHITE);
        strokePaint.setStrokeWidth(1.9f);
        // Speaker body
        path.reset();
        path.moveTo(4f, 9.2f);
        path.lineTo(8.2f, 9.2f);
        path.lineTo(13f, 5.2f);
        path.lineTo(13f, 18.8f);
        path.lineTo(8.2f, 14.8f);
        path.lineTo(4f, 14.8f);
        path.close();
        canvas.drawPath(path, strokePaint);

        if (muted) {
            canvas.drawLine(16.2f, 9.2f, 20.6f, 14.8f, strokePaint);
            canvas.drawLine(20.6f, 9.2f, 16.2f, 14.8f, strokePaint);
        } else {
            rect.set(12.2f, 8.6f, 17.6f, 15.4f);
            canvas.drawArc(rect, -52f, 104f, false, strokePaint);
            rect.set(11.2f, 5.8f, 20.8f, 18.2f);
            canvas.drawArc(rect, -50f, 100f, false, strokePaint);
        }
    }

    private void drawPrevTrack(Canvas canvas) {
        fillPaint.setColor(Color.WHITE);
        rect.set(5.2f, 5.6f, 7.6f, 18.4f);
        canvas.drawRoundRect(rect, 0.9f, 0.9f, fillPaint);

        path.reset();
        path.moveTo(18.6f, 5.8f);
        path.lineTo(9.4f, 12f);
        path.lineTo(18.6f, 18.2f);
        path.close();
        canvas.drawPath(path, fillPaint);
    }

    private void drawNextTrack(Canvas canvas) {
        fillPaint.setColor(Color.WHITE);
        path.reset();
        path.moveTo(5.4f, 5.8f);
        path.lineTo(14.6f, 12f);
        path.lineTo(5.4f, 18.2f);
        path.close();
        canvas.drawPath(path, fillPaint);

        rect.set(16.4f, 5.6f, 18.8f, 18.4f);
        canvas.drawRoundRect(rect, 0.9f, 0.9f, fillPaint);
    }
}

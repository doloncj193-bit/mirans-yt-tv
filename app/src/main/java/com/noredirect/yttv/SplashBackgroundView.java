package com.noredirect.yttv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Smooth atmospheric gradient background for SplashActivity matching the
 * dark plum-to-slate lighting with a soft warm upper-left ambient glow.
 */
public class SplashBackgroundView extends View {

    private final Paint basePaint = new Paint(Paint.DITHER_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint warmGlowPaint = new Paint(Paint.DITHER_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint coolGlowPaint = new Paint(Paint.DITHER_FLAG | Paint.ANTI_ALIAS_FLAG);

    public SplashBackgroundView(Context context) {
        super(context);
    }

    public SplashBackgroundView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }

        basePaint.setShader(new LinearGradient(
                0f, 0f, w * 0.45f, h,
                new int[]{
                        Color.parseColor("#211A27"),
                        Color.parseColor("#2A2232"),
                        Color.parseColor("#1D1B2A"),
                        Color.parseColor("#161A28")
                },
                new float[]{0f, 0.36f, 0.72f, 1f},
                Shader.TileMode.CLAMP
        ));

        float maxDim = Math.max(w, h);
        warmGlowPaint.setShader(new RadialGradient(
                w * 0.34f,
                h * 0.28f,
                maxDim * 0.56f,
                new int[]{
                        Color.argb(145, 92, 58, 68),
                        Color.argb(72, 68, 44, 58),
                        Color.argb(0, 42, 34, 50)
                },
                new float[]{0f, 0.48f, 1f},
                Shader.TileMode.CLAMP
        ));

        coolGlowPaint.setShader(new RadialGradient(
                w * 0.85f,
                h * 0.92f,
                maxDim * 0.65f,
                new int[]{
                        Color.argb(135, 19, 28, 48),
                        Color.argb(0, 19, 28, 48)
                },
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP
        ));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        canvas.drawRect(0f, 0f, w, h, basePaint);
        canvas.drawRect(0f, 0f, w, h, warmGlowPaint);
        canvas.drawRect(0f, 0f, w, h, coolGlowPaint);
    }
}

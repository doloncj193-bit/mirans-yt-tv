package com.noredirect.yttv;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * FrameLayout that enforces a fixed width/height aspect ratio (16:9 by default).
 */
public class AspectRatioFrameLayout extends FrameLayout {

    private float aspectRatio = 16f / 9f;

    public AspectRatioFrameLayout(Context context) {
        super(context);
    }

    public AspectRatioFrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AspectRatioFrameLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setAspectRatio(float ratio) {
        if (ratio > 0f && Math.abs(this.aspectRatio - ratio) > 0.001f) {
            this.aspectRatio = ratio;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        if (widthMode != MeasureSpec.UNSPECIFIED && widthSize > 0 && aspectRatio > 0f) {
            int targetHeight = Math.round(widthSize / aspectRatio);
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(widthSize, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(targetHeight, MeasureSpec.EXACTLY)
            );
            return;
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}

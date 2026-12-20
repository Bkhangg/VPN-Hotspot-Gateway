package com.bkggds.vpnhostpot;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

/** Minimal iOS-style switch: pill track, white thumb, smooth slide animation. */
public final class IosSwitch extends View {
    public interface OnCheckedChangeListener {
        void onCheckedChanged(boolean isChecked);
    }

    private static final float TRACK_W_DP = 52f;
    private static final float TRACK_H_DP = 32f;
    private static final float INSET_DP = 2f;

    private final float density;
    private final int offColor;
    private final int onColor;
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private boolean checked = false;
    private float fraction = 0f;
    private ValueAnimator animator;
    private OnCheckedChangeListener listener;

    public IosSwitch(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        offColor = Color.parseColor("#2C394D");
        onColor = Ui.ACCENT;
        shadowPaint.setColor(Color.parseColor("#38000000"));
        setClickable(true);
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener l) {
        listener = l;
    }

    /** Programmatic update; does not notify the listener. */
    public void setChecked(boolean value) {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        checked = value;
        fraction = value ? 1f : 0f;
        invalidate();
    }

    public boolean isChecked() {
        return checked;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = Math.round(60f * density);
        int h = Math.round(44f * density);
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    public boolean performClick() {
        super.performClick();
        if (isEnabled()) {
            checked = !checked;
            animateTo(checked ? 1f : 0f, true);
            if (listener != null) listener.onCheckedChanged(checked);
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                setPressed(true);
                return true;
            case MotionEvent.ACTION_UP:
                setPressed(false);
                if (event.getX() >= 0 && event.getX() <= getWidth()
                        && event.getY() >= 0 && event.getY() <= getHeight()) {
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                setPressed(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void animateTo(float target, boolean animate) {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!animate || !isLaidOut()) {
            fraction = target;
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(fraction, target);
        animator.setDuration(200);
        animator.setInterpolator(new DecelerateInterpolator(1.6f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator animation) {
                fraction = (Float) animation.getAnimatedValue();
                invalidate();
            }
        });
        animator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float tw = TRACK_W_DP * density;
        float th = TRACK_H_DP * density;
        float left = (getWidth() - tw) / 2f;
        float top = (getHeight() - th) / 2f;
        trackRect.set(left, top, left + tw, top + th);

        int alpha = isEnabled() ? 255 : 115;
        float t = Math.max(0f, Math.min(1f, fraction));
        trackPaint.setColor(blendColor(offColor, onColor, t));
        trackPaint.setAlpha(alpha);
        float radius = th / 2f;
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        float thumbRadius = th / 2f - INSET_DP * density;
        float cx = left + th / 2f + t * (tw - th);
        float cy = top + th / 2f;

        shadowPaint.setAlpha(Math.round(0x38 * alpha / 255f));
        canvas.drawCircle(cx, cy + 1.3f * density, thumbRadius + 0.6f * density, shadowPaint);

        thumbPaint.setColor(Color.WHITE);
        thumbPaint.setAlpha(alpha);
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint);

        if (isPressed()) {
            Paint pressed = new Paint(Paint.ANTI_ALIAS_FLAG);
            pressed.setColor(Color.parseColor("#220B1220"));
            canvas.drawCircle(cx, cy, thumbRadius, pressed);
        }
    }

    private static int blendColor(int from, int to, float t) {
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return android.widget.Switch.class.getName();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setCheckable(true);
        info.setChecked(checked);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }
}

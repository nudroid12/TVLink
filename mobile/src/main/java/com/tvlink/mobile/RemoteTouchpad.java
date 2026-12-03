package com.tvlink.mobile;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

final class RemoteTouchpad extends View {
    interface Input {
        void move(float x, float y);
        void scroll(float x, float y);
        void click();
    }
    private final Input input;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float slop;
    private float lastX;
    private float lastY;
    private float travel;
    private boolean scrolling;
    private long downTime;

    RemoteTouchpad(Context context, Input input) {
        super(context);
        this.input = input;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setContentDescription("Touchpad. Slide to move, tap to click, two fingers to scroll.");
        setClickable(true);
        setFocusable(true);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * density);
        paint.setColor(0xffafbdff);
        canvas.drawRoundRect(density, density, getWidth() - density, getHeight() - density,
                24 * density, 24 * density, paint);
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        canvas.drawRoundRect(x - 12 * density, y - 18 * density, x + 12 * density,
                y + 18 * density, 12 * density, 12 * density, paint);
        canvas.drawLine(x, y - 18 * density, x, y - 4 * density, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            getParent().requestDisallowInterceptTouchEvent(true);
            lastX = event.getX();
            lastY = event.getY();
            travel = 0;
            scrolling = false;
            downTime = event.getEventTime();
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            scrolling = true;
            lastX = event.getX();
            lastY = event.getY();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - lastX;
            float dy = event.getY() - lastY;
            lastX = event.getX();
            lastY = event.getY();
            travel += Math.abs(dx) + Math.abs(dy);
            if (event.getPointerCount() > 1) input.scroll(clamp(dx / getWidth()), clamp(dy / getHeight()));
            else if (!scrolling) input.move(clamp(dx / getWidth()), clamp(dy / getHeight()));
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            getParent().requestDisallowInterceptTouchEvent(false);
            if (action == MotionEvent.ACTION_UP && !scrolling && travel <= slop
                    && event.getEventTime() - downTime < ViewConfiguration.getLongPressTimeout()) {
                performClick();
            }
            return true;
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        input.click();
        return true;
    }

    private float clamp(float value) { return Math.max(-1, Math.min(1, value)); }
}

package com.miroir.egg;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.content.res.AppCompatResources;

/** The site's misted lake, over the whole app, to wipe with a finger. Back or a while untouched lets it go. */
@SuppressLint("ViewConstructor")
public final class Mist extends View {

    private static final int FOG = 0xDBD6E6EE;
    // Width as a share of the height and alpha, from the soft edge in to the clear middle
    private static final float[][] EDGE = {{.2f, .1f}, {.185f, .12f}, {.17f, .15f}, {.155f, .2f}, {.14f, .3f}, {.12f, 1}};
    private static final int SCALE = 2;
    private static final long IDLE_MS = 6000;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OnBackPressedCallback back;
    private final Drawable lake;
    private ValueAnimator demo;
    private Bitmap fog;
    private Canvas canvas;
    private float lastX, lastY;
    private final Runnable leave = this::leave;

    /** Counts taps on {@code view}; seven in a row, like the developer options, bring the mist.
     *  A touch listener rather than a click one, so the version doesn't turn into a button. */
    @SuppressLint("ClickableViewAccessibility")
    public static void hideIn(View view) {
        long[] state = new long[2];
        view.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
            long now = e.getEventTime();
            state[0] = now - state[1] < 600 ? state[0] + 1 : 1;
            state[1] = now;
            if (state[0] >= 7 && v.getContext() instanceof ComponentActivity) {
                state[0] = 0;
                new Mist((ComponentActivity) v.getContext());
            }
            return true;
        });
    }

    private Mist(ComponentActivity a) {
        super(a);
        lake = AppCompatResources.getDrawable(a, R.drawable.lake);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        back = new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        };
        a.getOnBackPressedDispatcher().addCallback(back);
        ((ViewGroup) a.getWindow().getDecorView()).addView(this,
            new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setAlpha(0);
        animate().alpha(1).setDuration(700);
        postDelayed(leave, IDLE_MS * 2);
    }

    private void leave() {
        back.remove();
        removeCallbacks(leave);
        if (demo != null) demo.cancel();
        animate().alpha(0).setDuration(500).withEndAction(() -> {
            ViewGroup p = (ViewGroup) getParent();
            if (p != null) p.removeView(this);
            if (fog != null) fog.recycle();
        });
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (w == 0 || h == 0) return;
        if (fog != null) fog.recycle();
        fog = Bitmap.createBitmap(Math.max(1, w / SCALE), Math.max(1, h / SCALE), Bitmap.Config.ARGB_8888);
        fog.eraseColor(FOG);
        canvas = new Canvas(fog);
        // The lake is square: cover the screen with it, centred
        int side = Math.max(w, h);
        if (lake != null) lake.setBounds((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2);
        if (oldW == 0) show();
    }

    /** One wipe by itself, the same as the site's on load, to show what to do. */
    private void show() {
        int steps = 60;
        int[] done = {0};
        demo = ValueAnimator.ofFloat(0, 1).setDuration(1500);
        demo.setStartDelay(600);
        demo.addUpdateListener(an -> {
            float t = an.getAnimatedFraction();
            // With animations off this comes once, at the end: the whole wipe at once
            for (; done[0] <= t * steps; done[0]++) {
                float u = done[0] / (float) steps;
                float x = fog.getWidth() * (.1f + .8f * u), y = fog.getHeight() * (.5f + .24f * (float) Math.sin(u * Math.PI * 3));
                if (done[0] == 0) { lastX = x; lastY = y; }
                wipe(x, y);
            }
        });
        demo.start();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (fog == null) return;
        if (lake != null) lake.draw(c);
        c.save();
        c.scale(SCALE, SCALE);
        c.drawBitmap(fog, 0, 0, null);
        c.restore();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (canvas == null) return true;
        float x = e.getX() / SCALE, y = e.getY() / SCALE;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                removeCallbacks(leave);
                if (demo != null) demo.cancel();
                lastX = x; lastY = y;
                wipe(x, y);
                break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getHistorySize(); i++) {
                    wipe(e.getHistoricalX(i) / SCALE, e.getHistoricalY(i) / SCALE);
                }
                wipe(x, y);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                postDelayed(leave, IDLE_MS);
                break;
        }
        return true;
    }

    private void wipe(float x, float y) {
        // Sized against the shorter side, so a tablet or landscape gets the same finger
        float side = Math.min(fog.getWidth(), fog.getHeight()) * .6f;
        for (float[] s : EDGE) {
            paint.setStrokeWidth(side * s[0]);
            paint.setAlpha(Math.round(255 * s[1]));
            canvas.drawLine(lastX, lastY, x + .01f, y, paint);
        }
        lastX = x; lastY = y;
        invalidate();
    }
}

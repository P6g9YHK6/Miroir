package com.miroir.diagnostics;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** The last minute of one value, as a line. */
public final class Spark extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float[] values = new float[0];

    public Spark(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setColor(int color) { paint.setColor(color); }

    /** Oldest first; the line fills from the right as the minute goes by. */
    public void setValues(float[] v, int slots) {
        values = v;
        setTag(slots);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int slots = getTag() instanceof Integer ? (Integer) getTag() : 60;
        if (values.length < 2 || slots < 2) return;
        float max = 1;
        for (float v : values) max = Math.max(max, v);
        float pad = paint.getStrokeWidth();
        float w = getWidth() - 2 * pad, h = getHeight() - 2 * pad;
        path.reset();
        int first = slots - values.length;
        for (int i = 0; i < values.length; i++) {
            float x = pad + w * (first + i) / (slots - 1);
            float y = pad + h * (1 - values[i] / max * 0.9f);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        c.drawPath(path, paint);
    }
}

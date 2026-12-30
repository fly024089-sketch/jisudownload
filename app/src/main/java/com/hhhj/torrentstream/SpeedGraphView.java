package com.hhhj.torrentstream;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayDeque;
import java.util.Deque;

/** Small live download-speed sparkline. */
public class SpeedGraphView extends View {
    private static final int MAX_POINTS = 60;
    private final Deque<Long> points = new ArrayDeque<>();
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint();

    public SpeedGraphView(Context context) {
        super(context);
        linePaint.setColor(Color.parseColor("#3FA7FF"));
        linePaint.setStrokeWidth(3f);
        linePaint.setStyle(Paint.Style.STROKE);
        fillPaint.setColor(Color.parseColor("#263FA7FF"));
        fillPaint.setStyle(Paint.Style.FILL);
        gridPaint.setColor(Color.parseColor("#2A3440"));
        gridPaint.setStrokeWidth(1f);
        setBackgroundColor(Color.parseColor("#161C23"));
    }

    public synchronized void addPoint(long bytesPerSecond) {
        points.addLast(Math.max(0, bytesPerSecond));
        while (points.size() > MAX_POINTS) points.removeFirst();
        postInvalidate();
    }

    public synchronized void clear() {
        points.clear();
        postInvalidate();
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        for (int i = 1; i < 4; i++) {
            float y = h * i / 4f;
            canvas.drawLine(0, y, w, y, gridPaint);
        }
        if (points.size() < 2) return;
        long max = 1;
        for (long p : points) max = Math.max(max, p);
        Path line = new Path();
        Path fill = new Path();
        int i = 0;
        for (long p : points) {
            float x = w * i / (float) (MAX_POINTS - 1);
            float y = h - (h * 0.9f * p / (float) max) - h * 0.05f;
            if (i == 0) {
                line.moveTo(x, y);
                fill.moveTo(x, h);
                fill.lineTo(x, y);
            } else {
                line.lineTo(x, y);
                fill.lineTo(x, y);
            }
            i++;
        }
        float lastX = w * (i - 1) / (float) (MAX_POINTS - 1);
        fill.lineTo(lastX, h);
        fill.close();
        canvas.drawPath(fill, fillPaint);
        canvas.drawPath(line, linePaint);
    }
}

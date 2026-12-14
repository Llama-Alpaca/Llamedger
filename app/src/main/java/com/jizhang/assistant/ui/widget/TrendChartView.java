package com.jizhang.assistant.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

/** 收支趋势：折线 + 渐变面积 + 最高点气泡，纯自绘，无第三方依赖 */
public class TrendChartView extends View {

    private float[] values = new float[0];
    private String[] labels = new String[0];
    private int direction = 0;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubble = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path area = new Path();

    public TrendChartView(Context c, AttributeSet a) {
        super(c, a);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(2.4f));
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(0xFFC2847A);
        fill.setStyle(Paint.Style.FILL);
        dot.setStyle(Paint.Style.FILL);
        dot.setColor(0xFFC2847A);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(dp(1));
        grid.setColor(0xFFE9E6E0);
        text.setTextSize(dp(10));
        text.setColor(0xFFA8A59E);
        bubble.setStyle(Paint.Style.FILL);
        bubble.setColor(0xFFC2847A);
        bubbleText.setTextSize(dp(10));
        bubbleText.setColor(0xFFFFFFFF);
        bubbleText.setTextAlign(Paint.Align.CENTER);
    }

    public void setData(float[] v, String[] l) {
        this.values = v == null ? new float[0] : v;
        this.labels = l == null ? new String[0] : l;
        invalidate();
    }

    public void setDirection(int d) {
        this.direction = d;
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float left = dp(10), right = w - dp(10);
        float top = dp(26), bottom = h - dp(22);
        if (values.length == 0) {
            text.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("暂无数据", w / 2f, (top + bottom) / 2f, text);
            return;
        }

        float max = 0;
        for (float f : values) if (f > max) max = f;
        if (max <= 0) max = 1;

        // 三条基准线
        for (int i = 0; i < 3; i++) {
            float y = top + (bottom - top) * i / 2f;
            canvas.drawLine(left, y, right, y, grid);
        }

        float step = values.length > 1 ? (right - left) / (values.length - 1) : 0;
        path.reset();
        area.reset();
        float peakX = left, peakY = bottom;
        for (int i = 0; i < values.length; i++) {
            float x = left + step * i;
            float y = bottom - (values[i] / max) * (bottom - top) * 0.82f;
            if (i == 0) {
                path.moveTo(x, y);
                area.moveTo(x, bottom);
            } else {
                path.lineTo(x, y);
            }
            area.lineTo(x, y);
            if (values[i] == max) { peakX = x; peakY = y; }
        }
        area.lineTo(left + step * (values.length - 1), bottom);
        area.close();

        int semantic = direction == 1 ? 0xFF6FA08E : 0xFFC2847A;
        line.setColor(semantic);
        dot.setColor(semantic);
        bubble.setColor(semantic);
        fill.setShader(null);
        fill.setColor(direction == 1 ? 0x226FA08E : 0x22C2847A);
        canvas.drawPath(area, fill);
        canvas.drawPath(path, line);

        // 数据点与峰值气泡
        for (int i = 0; i < values.length; i++) {
            float x = left + step * i;
            float y = bottom - (values[i] / max) * (bottom - top) * 0.82f;
            canvas.drawCircle(x, y, dp(2.6f), dot);
        }
        if (max > 0) {
            float bw = dp(64), bh = dp(20);
            float bx = Math.max(left + bw / 2, Math.min(right - bw / 2, peakX));
            float by = Math.max(top - dp(4), peakY - dp(16));
            canvas.drawRoundRect(bx - bw / 2, by - bh / 2, bx + bw / 2, by + bh / 2,
                    dp(6), dp(6), bubble);
            canvas.drawText("峰值 " + fmt(max), bx, by + dp(3.5f), bubbleText);
        }

        // 横轴标签（最多 5 个）
        text.setTextAlign(Paint.Align.CENTER);
        int stride = (int) Math.ceil(labels.length / 5.0);
        if (stride < 1) stride = 1;
        for (int i = 0; i < labels.length; i += stride) {
            float x = left + step * i;
            canvas.drawText(labels[i], x, h - dp(6), text);
        }
    }

    private String fmt(float v) {
        if (v >= 10000) return String.format("%.1fw", v / 10000f);
        return String.format("%.0f", v);
    }
}

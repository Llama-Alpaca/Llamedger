package com.jizhang.assistant.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** 分类占比环形图：支出雾玫瑰 / 收入灰豆绿，同色系深浅排开 + 引出线标签 */
public class DonutChartView extends View {

    private static final int[] EXPENSE_COLORS = {
            0xFFC2847A, 0xFFD3A399, 0xFFB07269, 0xFFE0B8B0,
            0xFFC99A8F, 0xFFE8C7C0, 0xFFA6665E, 0xFFEFD8D3
    };
    private static final int[] INCOME_COLORS = {
            0xFF6FA08E, 0xFF8DB5A5, 0xFF5C8C7B, 0xFFA8C7BB,
            0xFF7EAB9A, 0xFFC0D8CE, 0xFF4F7D6D, 0xFFD6E5DE
    };

    private float[] values = new float[0];
    private String[] names = new String[0];
    private int direction = 0;
    private String centerText = "";
    private String centerLabel = "总支出";
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint leader = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    public DonutChartView(Context c, AttributeSet a) {
        super(c, a);
        arc.setStyle(Paint.Style.STROKE);
        hole.setStyle(Paint.Style.FILL);
        hole.setColor(0xFFFFFFFF);
        title.setTextAlign(Paint.Align.CENTER);
        title.setColor(0xFF37352F);
        label.setTextAlign(Paint.Align.CENTER);
        label.setColor(0xFF78756F);
        leader.setStyle(Paint.Style.STROKE);
        leader.setColor(0xFFE9E6E0);
        leader.setStrokeWidth(dp(1));
        tag.setColor(0xFF78756F);
    }

    public void setData(float[] v, String center, String centerSub) {
        setData(v, null, center, centerSub);
    }

    public void setData(float[] v, String[] n, String center, String centerSub) {
        this.values = v == null ? new float[0] : v;
        this.names = n == null ? new String[0] : n;
        this.centerText = center == null ? "" : center;
        this.centerLabel = centerSub == null ? "总支出" : centerSub;
        invalidate();
    }

    public void setDirection(int d) {
        this.direction = d;
        invalidate();
    }

    /** 0 = 支出（绿），1 = 收入（橙） */
    public static int colorOf(int i, int d) {
        int[] palette = d == 1 ? INCOME_COLORS : EXPENSE_COLORS;
        return palette[i % palette.length];
    }


    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float total = 0;
        for (float f : values) total += f;
        float cx = w / 2f, cy = h / 2f;
        float radius = Math.min(w, h) / 2f - dp(52);
        if (radius < dp(30)) radius = dp(30);
        float ring = dp(13);
        arc.setStrokeWidth(ring);
        box.set(cx - radius, cy - radius, cx + radius, cy + radius);

        title.setTextSize(dp(13));
        label.setTextSize(dp(10));
        tag.setTextSize(dp(10));

        if (total <= 0 || values.length == 0) {
            arc.setColor(0xFFE9E6E0);
            canvas.drawArc(box, 0, 360, false, arc);
        } else {
            float start = -90;
            for (int i = 0; i < values.length; i++) {
                if (values[i] <= 0) continue;
                float sweep = values[i] / total * 360f;
                arc.setColor(colorOf(i, direction));
                canvas.drawArc(box, start, Math.max(1.5f, sweep - 1.2f), false, arc);
                start += sweep;
            }
        }
        canvas.drawCircle(cx, cy, radius - ring / 2, hole);
        canvas.drawText(centerText, cx, cy + dp(2), title);
        canvas.drawText(centerLabel, cx, cy + dp(16), label);

        // 引出线标签：占比 >= 3.5% 且最多 6 个
        if (total > 0 && names.length > 0) {
            float start = -90;
            int shown = 0;
            for (int i = 0; i < values.length && shown < 6; i++) {
                float sweep = values[i] / total * 360f;
                float pct = values[i] / total * 100f;
                if (values[i] > 0 && pct >= 3.5f) {
                    double rad = Math.toRadians(start + sweep / 2);
                    float cs = (float) Math.cos(rad), sn = (float) Math.sin(rad);
                    float x1 = cx + (radius + dp(2)) * cs;
                    float y1 = cy + (radius + dp(2)) * sn;
                    float x2 = cx + (radius + dp(10)) * cs;
                    float y2 = cy + (radius + dp(10)) * sn;
                    canvas.drawLine(x1, y1, x2, y2, leader);
                    String name = i < names.length && names[i] != null ? names[i] : "其他";
                    String text = name + " " + (pct >= 10 ? Math.round(pct) : Math.round(pct * 10) / 10f) + "%";
                    tag.setTextAlign(cs >= 0 ? Paint.Align.LEFT : Paint.Align.RIGHT);
                    canvas.drawText(text, x2 + (cs >= 0 ? dp(4) : -dp(4)), y2 + dp(4), tag);
                    shown++;
                }
                start += sweep;
            }
        }
    }
}

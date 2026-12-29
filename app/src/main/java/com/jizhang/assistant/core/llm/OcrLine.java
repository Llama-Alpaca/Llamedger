package com.jizhang.assistant.core.llm;

/** 一行离线 OCR 文字及其像素外框。纯 Java，便于电脑端验证切分逻辑。 */
public final class OcrLine {
    public final String text;
    public final int left;
    public final int top;
    public final int right;
    public final int bottom;
    public final float confidence;

    public OcrLine(String text, int left, int top, int right, int bottom, float confidence) {
        this.text = text == null ? "" : text;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        this.confidence = confidence;
    }

    public int centerY() { return (top + bottom) / 2; }
    public int height() { return Math.max(1, bottom - top); }
}

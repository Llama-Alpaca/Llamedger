package com.jizhang.assistant.core.llm;

import java.util.ArrayList;
import java.util.List;

/** 大模型语义结果与本地时间合并后的候选集。是否入账仍由本地安全匹配器决定。 */
public final class LlmOutcome {
    public static final double MIN_AUTO_CONFIDENCE = 0.85;

    public static final class Entry {
        public final boolean detail;
        public final String kind;       // expense / refund / income / other
        public final String merchant;
        public final long amountCents;
        public final long occurredAt;   // 本地换算的交易时间，未知为 -1
        public final String account;    // 尾号xxxx 或 微信零钱，可空
        public final double confidence; // 0~1
        public final String reason;

        public Entry(boolean detail, String kind, String merchant, long amountCents,
                     long occurredAt, String account, double confidence, String reason) {
            this.detail = detail;
            this.kind = kind;
            this.merchant = merchant;
            this.amountCents = amountCents;
            this.occurredAt = occurredAt;
            this.account = account;
            this.confidence = confidence;
            this.reason = reason;
        }
    }

    public final String pkg;
    public final List<Entry> entries = new ArrayList<>();
    public final int cardCount;

    public LlmOutcome(String pkg, int cardCount) {
        this.pkg = pkg;
        this.cardCount = cardCount;
    }
}

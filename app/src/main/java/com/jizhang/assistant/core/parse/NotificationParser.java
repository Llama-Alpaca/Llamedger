package com.jizhang.assistant.core.parse;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微信 / 支付宝 / 云闪付 通知解析器。
 *
 * 微信典型通知： 标题「微信支付」 正文「已支付¥100.00」
 * 支付宝典型通知：标题「支付宝」   正文「支付成功 100.00元」
 * 退款通知：     正文「退款到账 ￥100.00」「转账已退回 ￥100.00」
 */
public final class NotificationParser {

    private NotificationParser() {}

    private static final Pattern[] MERCHANT_PATTERNS = {
            // 「美团外卖 已支付¥25.00」 -> 美团外卖
            Pattern.compile("^([^\\d¥￥]{2,20}?)\\s*(?:已支付|支付成功|付款成功|消费|扣款)"),
            Pattern.compile("(?:在|向)\\s*([^,，。;；\\d]{2,20}?)\\s*(?:消费|支付|付款|购买)"),
            Pattern.compile("(?:商户|收款方|付款给|收款人)\\s*[:：]?\\s*([^,，。;；\\d]{1,20})"),
            Pattern.compile("(?:收款方|商户名称)\\s*[:：]?\\s*([^,，。;；]{1,20})")
    };

    public static ParseResult parse(String pkg, String title, String body, long receivedAt) {
        String t = Lexicon.normalize(title);
        String b = Lexicon.normalize(body);
        String all = (t + " " + b).trim();
        ParseResult r = TransactionEvidence.detect(all, false);
        if (!r.success) return r;

        b = TransactionEvidence.transactionText(b, false);
        r.merchant = Payee.extract(b);
        if (r.merchant == null) r.merchant = Payee.clean(extractMerchant(t, b));
        r.account = Lexicon.pkgLabel(pkg);   // 支付渠道：微信 / 支付宝
        r.occurredAt = TimeExtractor.extract(all, receivedAt);
        r.category = null;

        int conf = 75;
        if (r.merchant != null) conf += 10;
        if (r.occurredAt > 0) conf += 5;
        r.confidence = Math.min(100, conf);
        r.success = true;
        return r;
    }

    private static String extractMerchant(String title, String body) {
        // 标题通常就是商户名（微信支付的商户通知），先试正文再试标题
        String m = tryPatterns(body);
        if (m != null) return m;
        m = tryPatterns(title);
        if (m != null) return m;
        // 标题若是渠道名则丢弃
        if (title.length() >= 2 && title.length() <= 20
                && !title.contains("支付") && !title.equals("微信")
                && !title.equals("支付宝") && !title.contains("退款")) {
            return title;
        }
        return null;
    }

    private static String tryPatterns(String s) {
        if (s == null || s.length() == 0) return null;
        for (Pattern p : MERCHANT_PATTERNS) {
            Matcher mm = p.matcher(s);
            if (mm.find()) {
                String v = mm.group(1).trim();
                if (v.length() > 0) return v;
            }
        }
        return null;
    }
}

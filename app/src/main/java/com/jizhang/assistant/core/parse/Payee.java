package com.jizhang.assistant.core.parse;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只把明确的交易字段带入账本，不拼接通知摘要里的多笔金额。 */
public final class Payee {
    private Payee() {}
    private static final String CHANNEL = "(?:微信支付|微信|财付通|支付宝(?:中国)?|云闪付|tenpay|alipay|wechat)";
    private static final Pattern LABEL = Pattern.compile(
            "(?:商户全称|商户名称|商家名称|收款商户|收款方|收款人(?!民币)|交易对方|对方户名|商户|商家)\\s*[:：]\\s*([^,，。;；|\\n]{1,60})");
    private static final Pattern TO = Pattern.compile(
            "(?:向|付给|付款给|支付给|转给)\\s*([^,，。;；|\\n]{1,48}?)(?=\\s*(?:支付|付款|消费|转账|[¥￥]|[,，。;；|\\n]|$))");
    private static final Pattern PRODUCT = Pattern.compile(
            "(?:商品说明|商品名称|商品|交易说明)\\s*[:：]\\s*([^,，。;；|\\n]{1,50})");

    public static String clean(String raw) {
        String s = Lexicon.normalize(raw);
        s = s.split("\\s*(?:商品说明|商品名称|商品|金额|付款方式|支付方式|交易时间|订单号|交易单号|商户单号|备注|余额|实付|支付金额)\\s*[:：]|[¥￥]", 2)[0];
        s = s.replaceFirst("(?i)^" + CHANNEL + "\\s*[-—*/·:]+\\s*", "")
             .replaceAll("^[【「『]|[】」』]$", "").trim();
        if (s.isEmpty() || s.length() > 60 || s.matches("[\\d .+\\-]+元?")
                || s.matches(".*(?:验证码|密码|卡号|尾号|支付成功|付款成功|已支付|点击查看|查看详情).*")) return null;
        return s;
    }

    public static boolean known(String name) {
        String s = clean(name);
        return s != null && !s.matches("(?i)" + CHANNEL + "(?:快捷支付|支付|消费)?|转账|支付|付款|快捷支付|交易提醒|付款凭证|支付凭证|服务通知|未知商户|商户|银行卡");
    }

    public static boolean platform(String name) {
        return name != null && name.matches("美团|美团外卖|美团闪购|饿了么|京东|淘宝|天猫|拼多多|抖音");
    }

    public static String extract(String text) {
        if (text == null) return null;
        for (Pattern rule : new Pattern[]{LABEL, TO}) {
            Matcher m = rule.matcher(text);
            if (m.find()) {
                String name = clean(m.group(1));
                if (known(name)) return name;
            }
        }
        return null;
    }

    public static String product(String text) {
        Matcher m = PRODUCT.matcher(text == null ? "" : text);
        return m.find() ? clean(m.group(1)) : null;
    }

    public static String supplement(String body, String field) {
        if (body == null || field == null || field.length() > 100 || field.contains("\n")
                || body.contains(field) || field.matches(".*(?:\\d{6,}|元|[¥￥]|验证码|密码).*")) return body;
        String merchant = extract(field);
        String product = product(field);
        if (merchant != null && extract(body) == null) body += "，商户名称:" + merchant;
        if (product != null && product(body) == null) body += "，商品:" + product;
        return body;
    }
}

package com.jizhang.assistant.core.engine;

import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.Lexicon;
import com.jizhang.assistant.core.parse.Payee;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** 本地最近邻分类。样本直接来自用户已标注的账单，不另存一份商户档案。 */
public final class LocalClassifier {
    private LocalClassifier() {}

    private static final String[][] EXAMPLES = {
        {"餐饮", "仟吉西饼", "老乡鸡", "绝味鸭脖", "华莱士", "茶颜悦色", "霸王茶姬", "奈雪的茶", "库迪", "热干面", "兰州牛肉面", "黄焖鸡米饭", "沙县小吃", "鸡排饭", "小碗菜", "杨国福", "达美乐", "汉堡王", "串串香", "拿铁"},
        {"交通", "青桔单车", "武汉通", "铁路客运", "出租汽车", "轨道交通", "停车场", "网约车", "顺风车", "骑行月卡"},
        {"医疗", "海王星辰", "益丰大药房", "同仁堂", "国大药房", "大参林", "口腔门诊", "体检中心"},
        {"购物", "中百仓储", "罗森", "全家便利", "名创优品", "优衣库", "朴朴", "叮咚买菜", "百货店", "机械键盘", "蓝牙耳机", "运动鞋"},
        {"旅行", "全季酒店", "汉庭", "亚朵", "如家商旅", "青年旅舍"},
        {"娱乐", "万达影城", "电影院", "猫眼", "淘票票", "健身房", "台球厅", "游乐园"}
    };

    static String key(String name) {
        return Lexicon.normalize(name).toLowerCase(Locale.ROOT)
                .replaceFirst("^(美团闪购|美团外卖|饿了么|美团|京东到家|淘宝|京东)[*·: /—-]+", "")
                .replaceAll("[\\s()【】·\\-—*]", "");
    }

    private static Set<String> grams(String s) {
        Set<String> out = new HashSet<>();
        for (int i = 1; i < s.length(); i++) out.add(s.substring(i - 1, i + 1));
        return out;
    }

    // 字符二元组余弦相似度。短名称必须完全匹配，避免同姓、同街道误学。
    private static double similarity(String a, String b) {
        if (a.equals(b)) return 1;
        if (Math.min(a.length(), b.length()) < 4) return 0;
        Set<String> x = grams(a), y = grams(b);
        int common = 0;
        for (String item : x) if (y.contains(item)) common++;
        return common / Math.sqrt((double) x.size() * y.size());
    }

    private static String learned(Txn t, TxnStore store, String name) {
        if (name.length() < 2 || Payee.platform(name) || name.equals("个人收款码")) return null;
        double best = 0, second = 0;
        String label = null;
        for (Txn sample : store.correctedExpenses()) {
            if ((t.id != 0 && t.id == sample.id) || !Payee.known(sample.merchant)
                    || sample.category == null || sample.category.matches("其他|退款|转账|收入")) continue;
            if ((double)t.amountCents > sample.amountCents * 5.0 || t.amountCents * 5.0 < sample.amountCents) continue;
            double score = similarity(name, key(sample.merchant));
            if (score > best) {
                if (!sample.category.equals(label)) second = best;
                best = score;
                label = sample.category;
            } else if (!sample.category.equals(label)) second = Math.max(second, score);
        }
        return best >= .82 && best - second >= .10 ? label : null;
    }

    private static String classify(String text) {
        if (text.isEmpty()) return null;
        String best = null;
        double score = 0;
        for (String[] group : EXAMPLES) {
            for (int i = 1; i < group.length; i++) {
                String sample = group[i];
                double s = text.contains(sample) ? 1 : similarity(text, sample);
                if (s > score) {
                    best = group[0];
                    score = s;
                }
            }
        }
        if (score >= .80) return best;
        String cat = CategoryGuesser.guess(text, null, Txn.DIR_OUT);
        return cat.matches("其他|转账|退款|收入") ? null : cat;
    }

    public static String predict(Txn t, String text, TxnStore store) {
        if (!t.isOut() || t.isTransfer || t.originalTxnId != 0 || t.categoryEdited) return t.category;
        String name = Payee.known(t.merchant) ? key(t.merchant) : "";
        String item = classify(key(Payee.product(text)));
        String personal = learned(t, store, name);
        if (personal != null) return personal;
        if (item != null) return item;
        String merchant = classify(name);
        if (merchant != null) return merchant;
        String fallback = CategoryGuesser.guess(null, Lexicon.normalize(text)
                .replaceAll("收款方|收款人|收款商户|信用卡|银行卡|储蓄卡", ""), t.direction);
        return "收入".equals(fallback) ? "其他" : fallback;
    }
}

import com.jizhang.assistant.core.engine.*;
import com.jizhang.assistant.core.model.*;
import com.jizhang.assistant.core.parse.*;
import java.util.Arrays;

public final class SmartTest {
    private static final String WX = "com.tencent.mm", ALI = "com.eg.android.AlipayGphone";
    private static final long NOW = System.currentTimeMillis();
    private static int total;
    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
        System.out.println("  [PASS] " + name);
        total++;
    }
    private static Txn pay(MemoryStore store, String pkg, String body) {
        RawEvent raw = new RawEvent();
        raw.receivedAt = NOW;
        raw.kind = RawEvent.KIND_NOTIFICATION;
        raw.pkg = pkg;
        raw.title = Lexicon.pkgLabel(pkg) + (WX.equals(pkg) ? "支付" : "");
        raw.body = body;
        IngestEngine.Result result = IngestEngine.ingest(raw, store, RefundEngine.Policy.defaults());
        if (result.txn == null) throw new AssertionError(body);
        return result.txn;
    }
    private static Txn bank(MemoryStore store) {
        return pay(store, "cmb.pb", "您尾号1234的账户在【微信支付】发生快捷支付扣款，人民币35.00元");
    }
    private static Txn page(String... lines) {
        return PaymentPage.parse(WX, Arrays.asList(lines), NOW);
    }
    public static void main(String[] args) {
        String wx = "支付成功￥35.00，商户名称：麦当劳光谷店";
        MemoryStore a = new MemoryStore();
        Txn first = bank(a);
        check("其他".equals(first.category), "仅有渠道名时不猜分类");
        Txn merged = pay(a, WX, wx);
        check(merged.id == first.id && a.txns.size() == 1 && "麦当劳光谷店".equals(merged.merchant)
                && "餐饮".equals(merged.category) && "尾号1234".equals(merged.account), "银行先到后补商户和分类");
        MemoryStore b = new MemoryStore();
        pay(b, WX, wx);
        Txn back = bank(b);
        check(b.txns.size() == 1 && "尾号1234".equals(back.account) && "餐饮".equals(back.category)
                && "麦当劳光谷店".equals(back.merchant), "支付先到后补卡尾号");
        check("医疗".equals(pay(new MemoryStore(), ALI, "支付成功35元，收款方：美团闪购-海王星辰药房").category), "平台下药房");
        check("购物".equals(pay(new MemoryStore(), ALI, "支付成功35元，商户：美团，商品说明：机械键盘").category), "多用途平台按商品判断");
        check("交通".equals(pay(new MemoryStore(), WX, "向美团单车付款35元").category), "美团单车");
        check("旅行".equals(pay(new MemoryStore(), WX, "向美团-全季酒店付款35元").category), "美团酒店");
        check("7-Eleven".equals(pay(new MemoryStore(), ALI, "收款方：7-Eleven，支付成功35.00元").merchant), "数字店名");
        check(pay(new MemoryStore(), WX, "收到35.00元").direction == Txn.DIR_IN, "支付标题不污染收款方向");
        check("丙记".equals(Payee.extract(Payee.supplement("支付成功35元", "商户：丙记"))), "副文本带标记商户");
        check("原文".equals(Payee.supplement("原文","张三：今晚见")), "过滤普通聊天文本");
        MemoryStore memory = new MemoryStore();
        Txn example = pay(memory, WX, "向老地方付款18元");
        example.categoryEdited = true;
        example.category = "餐饮";
        check("餐饮".equals(pay(memory, WX, "向老地方付款21元").category), "手动修正后学习");
        check("其他".equals(pay(memory, WX, "向老地方付款3000元").category), "金额异常不照搬");
        example.status = Txn.STATUS_VOIDED;
        check("其他".equals(pay(memory, WX, "向老地方付款19元").category), "已撤销样本不再学习");
        MemoryStore locked = new MemoryStore();
        Txn saved = bank(locked);
        saved.category = "教育";
        saved.categoryEdited = true;
        saved.note = "手动备注";
        pay(locked, WX, wx);
        check("教育".equals(saved.category) && "手动备注".equals(saved.note), "人工分类和备注优先");
        MemoryStore different = new MemoryStore();
        pay(different, WX, wx);
        pay(different, ALI, "支付成功35元");
        check(different.txns.size() == 2, "不同钱包不凭金额合并");
        Txn evidence = page("支付成功", "¥35.00", "收款方", "瑞幸咖啡", "招商银行(1234)");
        check(evidence != null && "瑞幸咖啡".equals(evidence.merchant) && "尾号1234".equals(evidence.account), "结构化支付页");
        check(page("付款成功","某某餐馆","￥35.00") != null, "无标签门店");
        check(page("付款成功","￥35.00","商户","某某","优惠","¥2.00") == null, "多金额拒绝补全");
        check(page("交易详情","￥35.00","收款方","某某") == null && page("支付成功","￥35.00","退款成功","商户","某某") == null, "旧账及退款不采集");
        PageMatcher matcher = new PageMatcher();
        MemoryStore before = new MemoryStore();
        check(matcher.offer(evidence, NOW, before) == null && before.txns.isEmpty(), "页面不单独造账");
        bank(before);
        Txn fill = matcher.offer(null, NOW + 1000, before);
        check(fill != null && "瑞幸咖啡".equals(fill.merchant) && "餐饮".equals(fill.category), "先页面后通知补全");
        fill.createdAt -= 12000;
        pay(before, WX, "支付成功35元，商户：瑞幸咖啡");
        check(before.txns.size() == 1 && fill.viaWechat(), "页面先补全、钱包通知晚到仍只记一笔");
        MemoryStore crossWallet = new MemoryStore();
        bank(crossWallet);
        pay(crossWallet, ALI, "支付成功35元，商户：瑞幸咖啡");
        check(crossWallet.txns.size() == 2, "银行指明微信时不合并支付宝");
        MemoryStore wrong = new MemoryStore();
        Txn x = bank(wrong);
        x.account = "尾号2222";
        check(matcher.offer(evidence, NOW, wrong) == null, "不同卡拒绝补全");
        matcher.clear();
        Txn y = x.copy();
        y.id = 0;
        x.account = y.account = "尾号1234";
        wrong.insertTxn(y);
        check(matcher.offer(evidence, NOW, wrong) == null, "多候选不盲配");
        check(matcher.offer(evidence, NOW + 100000, before) == null, "过期页面作废");
        Txn prefixed = pay(new MemoryStore(), "cmb.pb", "您账户1234在【微信支付-瑞幸咖啡】发生快捷支付扣款，人民币9.90元");
        check("瑞幸咖啡".equals(prefixed.merchant), "去掉平台前缀后保留店名");
        MemoryStore after = new MemoryStore();
        Txn platform = pay(after, WX, "支付成功35元，商户：美团");
        Txn got = matcher.offer(page("支付成功", "海王星辰", "￥", "35.00"), NOW, after);
        check(got != null && got.id == platform.id && "医疗".equals(got.category)
                && "海王星辰".equals(got.merchant), "平台名由支付页门店补全");
        MemoryStore conflict = new MemoryStore();
        Txn c1 = pay(conflict, WX, "向张阿姨付款15元");
        c1.categoryEdited = true;
        c1.category = "餐饮";
        Txn c2 = pay(conflict, WX, "向张阿姨付款17元");
        c2.categoryEdited = true;
        c2.category = "购物";
        check("其他".equals(pay(conflict, WX, "向张阿姨付款16元").category), "个人分类冲突不强行复用");
        Txn unrelated = bank(new MemoryStore());
        unrelated.isTransfer = true;
        check("其他".equals(LocalClassifier.predict(unrelated, "美团外卖", conflict)), "分类器不改动内部转账");
        MemoryStore transfer = new MemoryStore();
        Txn moved = bank(transfer);
        moved.isTransfer = true;
        check(matcher.offer(evidence, NOW, transfer) == null, "页面不会修改转账");
        matcher.clear();
        MemoryStore refund = new MemoryStore();
        Txn spent = bank(refund);
        spent.status = Txn.STATUS_VOIDED;
        check(matcher.offer(evidence, NOW, refund) == null, "页面不会修改已撤销支出");
        MemoryStore scan = new MemoryStore();
        Txn existing = bank(scan);
        Txn snap = evidence.copy();
        snap.createdAt = existing.createdAt + 1000;
        check(PageMatcher.matchWindow(snap, snap.createdAt, scan) != null
                && scan.txns.size() == 1 && "瑞幸咖啡".equals(existing.merchant)
                && "餐饮".equals(existing.category) && existing.amountCents == 3500, "截图只补全唯一扣款");
        check(PageMatcher.matchWindow(snap, snap.createdAt, scan) == null, "重复截屏不覆盖已有商户");
        MemoryStore next = new MemoryStore();
        check(PageMatcher.matchWindow(snap, snap.createdAt, next) == null && next.txns.isEmpty(), "无通知不凭截图记账");
        Txn later = bank(next);
        later.createdAt = snap.createdAt + 100;
        check(PageMatcher.matchWindow(snap, later.createdAt, next) == null, "识别期间新到账单不误配");
        later.createdAt = snap.createdAt - 1000;
        later.merchantEdited = true;
        check(PageMatcher.matchWindow(snap, snap.createdAt, next) == null, "截图不覆盖用户指定商户");
        later.merchantEdited = false;
        later.categoryEdited = true;
        later.category = "教育";
        check(PageMatcher.matchWindow(snap, snap.createdAt, next) != null && "教育".equals(later.category), "截图补商户保留人工分类");
        System.out.println("智能记账通过 " + total + " 项");
    }
}

import com.jizhang.assistant.core.engine.PageMatcher;
import com.jizhang.assistant.core.engine.RefundEngine;
import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.WechatPage;
import com.jizhang.assistant.core.parse.NotificationParser;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

/** 合成的微信支付可见节点，不使用真实订单或账户。 */
public class WechatTest {
    static int total;
    static final String METHOD = "使用示例银行储蓄卡(1234)支付";
    static final long NOW;
    static {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, Calendar.DECEMBER, 28, 10, 20, 35);
        NOW = c.getTimeInMillis();
    }

    static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
        total++;
        System.out.println("  [PASS] " + text);
    }

    static Txn debit(MemoryStore store, long cents, long time) {
        Txn t = new Txn();
        t.autoCreated = true;
        t.channels = Txn.BANK;
        t.createdAt = t.occurredAt = time;
        t.amountCents = cents;
        t.category = "其他";
        t.account = "尾号1234";
        store.insertTxn(t);
        return t;
    }

    static void cards() {
        List<Txn> cards = WechatPage.cards(Arrays.asList("微信支付","交易详情","12月28日 10:19",
                "京东",METHOD,"￥","26.90","交易详情","10:20","示例餐饮管理有限公司",
                METHOD,"¥ 4.00","账单详情","我的账单","支付服务","优惠"),NOW);
        check(cards.size() == 2 && cards.get(0).amountCents == 2690 && cards.get(1).amountCents == 400
                && "尾号1234".equals(cards.get(0).account), "微信支付卡片独立提取金额、时间和卡尾");
        MemoryStore db = new MemoryStore();
        Txn a = debit(db,2690,NOW-55000);
        Txn b = debit(db,400,NOW-5000);
        check(PageMatcher.matchCards(cards,NOW,db).size() == 2 && "购物".equals(a.category)
                && "京东".equals(a.merchant) && "餐饮".equals(b.category)
                && "示例餐饮管理有限公司".equals(b.merchant), "同屏卡片按各自扣款补全并分类");
        check(PageMatcher.matchCards(cards,NOW,db).isEmpty() && db.txns.size()==2, "重复卡片不重复补全");
        check(WechatPage.cards(Arrays.asList("微信支付","10:20","商店",METHOD,"¥4.00","交易详情"),NOW).isEmpty(),
                "普通聊天文字不能冒充服务页");
        check(WechatPage.cards(Arrays.asList("微信支付","我的账单","商店",METHOD,"¥4.00","交易详情"),NOW).isEmpty(),
                "缺少时间的卡片不能借当前时间");
        List<Txn> grouped = WechatPage.cards(Arrays.asList("微信支付","支付服务","10:20",
                "示例小吃，使用示例银行储蓄卡(1234)支付，¥4.00，账单详情"),NOW);
        check(grouped.size()==1 && "示例小吃".equals(grouped.get(0).merchant),"合并节点的支付卡片");
        List<Txn> yesterday = WechatPage.cards(Arrays.asList("微信支付","我的账单","昨天","10:20","商店",METHOD,"¥4.00","交易详情"),NOW);
        long time = NOW-86400000;
        check(yesterday.size()==1 && yesterday.get(0).occurredAt == time-35000, "分行的昨天不能误用今天");
        MemoryStore past = new MemoryStore();
        Txn pending = debit(past,400,time);
        pending.channels = Txn.WECHAT;
        past.updateTxn(pending);
        check(PageMatcher.matchCards(yesterday,NOW,past).isEmpty(), "自动不改旧账");
        check(PageMatcher.matchCards(yesterday,NOW,past,true).size()==1, "手动补全昨天的微信卡片");
        MemoryStore detailStore = new MemoryStore();
        Txn p = debit(detailStore,400,time);
        p.channels = Txn.WECHAT;
        detailStore.updateTxn(p);
        Txn detail = yesterday.get(0);
        detail.occurredAt = time;
        check(PageMatcher.manualDetail(detail,NOW,detailStore)!=null, "手动补全昨天的详情");
        Txn q = debit(detailStore,400,time+1000);
        q.channels = Txn.WECHAT;
        detailStore.updateTxn(q);
        check(PageMatcher.manualDetail(detail,NOW,detailStore)==null, "同额多笔不猜");
        List<Txn> old = WechatPage.cards(Arrays.asList("微信支付","我的账单","12月25日 10:20","商店",METHOD,
                "¥4.00","交易详情"),NOW);
        MemoryStore missing = new MemoryStore();
        Txn target = debit(missing,400,NOW-10000);
        List<Txn> change = WechatPage.cards(Arrays.asList("微信支付","我的账单","10:20","商店",
                "使用零钱支付","¥4.00","交易详情"),NOW);
        check(change.size()==1 && PageMatcher.matchCards(change,NOW,missing).isEmpty(), "零钱卡片不关联银行卡扣款");
        check(old.size()==1 && PageMatcher.matchCards(old,NOW,missing).isEmpty(), "不以历史卡片补全今天的同额扣款");
        target.account = "尾号9999";
        check(PageMatcher.matchCards(cards,NOW,missing).isEmpty(), "卡片不同卡尾不匹配");
        target.account = "尾号1234";
        check(PageMatcher.matchCards(Arrays.asList(cards.get(1),cards.get(1)),NOW,missing).isEmpty(),
                "同笔扣款对应多张卡片时保留原记录");
        debit(missing,400,NOW-15000);
        check(PageMatcher.matchCards(cards,NOW,missing).isEmpty() && target.merchant==null, "卡片对应多笔扣款拒绝");
        MemoryStore edited = new MemoryStore();
        Txn user = debit(edited,400,NOW-12000);
        user.merchantEdited = true;
        check(PageMatcher.matchCards(cards,NOW,edited).isEmpty(), "卡片不覆盖人工商户");
    }

    static WechatPage.Return refund(String status, String amount, String time) {
        return WechatPage.refund(Arrays.asList("全部账单","示例医院","−31.00","退款记录","已退款￥"+amount,
                time,"当前状态",status,"支付时间","2026年11月27日 09:01:30","商品","自助开单",
                "支付方式","示例银行储蓄卡(1234)","账单服务"),NOW);
    }

    static MemoryStore pair(WechatPage.Return page) {
        MemoryStore db = new MemoryStore();
        Txn t = debit(db,page.cents,page.paidAt-30000);
        t.merchant = page.payee;
        t.category = page.transfer ? "转账" : "医疗";
        Txn r = debit(db,page.cents,page.returnedAt);
        r.direction = Txn.DIR_IN;
        r.category = "退款";
        return db;
    }

    static void returns() {
        String when = "2026年12月26日 16:26:15";
        WechatPage.Return hospital = refund("已全额退款","31.00",when);
        check(hospital != null && !hospital.transfer && hospital.cents==3100
                && hospital.paidAt < hospital.returnedAt, "微信退款保留两次交易时间");
        check(refund("已全额退款","3.10",when)==null && refund("退款处理中","31.00",when)==null
                && refund("已全额退款","31.00","2026年11月01日 16:26:15")==null,
                "拒绝金额不符、处理中及时间倒置的退款");
        WechatPage.Return transfer = WechatPage.refund(Arrays.asList("全部账单","转账-转给示例好友","-¥520.00",
                "退款记录 已退款¥520.00","2026年12月23日 00:00:30","当前状态：过期已退还","转账说明",
                "微信转账","转账时间","2026年12月22日 00:00:28","支付方式","示例银行储蓄卡(1234)"), NOW);
        check(transfer!=null && transfer.transfer && transfer.cents==52000 && "示例好友".equals(transfer.payee),
                "识别转账过期退还及对方");
        RefundEngine.Policy p = RefundEngine.Policy.defaults();
        MemoryStore db = pair(hospital);
        check(RefundEngine.reconcile(hospital, db, p).removed && db.txns.size()==2
                && db.txns.get(0).remainingCents()==0 && db.txns.get(1).originalTxnId==db.txns.get(0).id,
                "微信退款跨月关联原支出，不创建新收入");
        check(!RefundEngine.reconcile(hospital,db,p).matched && db.links.size()==1, "重复核对不重复冲销");
        db = pair(transfer);
        db.txns.get(0).isTransfer = true;
        check(!RefundEngine.reconcile(transfer,db,p).matched,"内部转账不参与转账退还");
        db = pair(transfer);
        db.txns.get(0).category="购物";
        check(!RefundEngine.reconcile(transfer,db,p).matched,"转账退还不能冲销同额购物");
        db = pair(hospital);
        db.txns.get(1).category="收入";
        check(!RefundEngine.reconcile(hospital,db,p).matched,"不把普通收入当退款");
        db = pair(hospital);
        db.txns.get(0).account="尾号9999";
        check(!RefundEngine.reconcile(hospital,db,p).matched,"退款卡尾冲突拒绝");
        db = pair(hospital);
        debit(db,hospital.cents,hospital.paidAt);
        check(!RefundEngine.reconcile(hospital,db,p).matched, "多笔同额候选不冲销");
        db = new MemoryStore();
        check(!RefundEngine.reconcile(hospital,db,p).matched && db.txns.isEmpty(), "退款页面不单独入账");
        p.autoRemove = false;
        db = pair(transfer);
        check(RefundEngine.reconcile(transfer,db,p).matched && db.txns.get(0).status == Txn.STATUS_PENDING
                && db.txns.get(0).refundedCents==0, "转账退还尊重手动确认设置");
    }

    public static void main(String[] args) {
        cards();
        returns();
        check(!NotificationParser.parse("com.tencent.mm", "微信支付", "退款处理中 ¥31.00", NOW).success,
                "微信退款处理中不提前冲销");
        MemoryStore db = new MemoryStore();
        Txn shopping = debit(db,52000,NOW-3000);
        shopping.category = "购物";
        Txn returned = debit(db,52000,NOW);
        returned.direction = Txn.DIR_IN;
        returned.note = "微信转账过期已退还";
        RefundEngine.Policy policy = RefundEngine.Policy.defaults();
        check(!RefundEngine.match(returned,db.txns,policy).matched,"转账退还通知不能冲销同额购物");
        Txn personal = debit(db,52000,NOW-50000);
        personal.category = "转账";
        RefundEngine.Outcome result = RefundEngine.match(returned,db.txns,policy);
        check(result.matched && result.originalTxnId==personal.id,"转账退还通知匹配唯一原转账");
        debit(db,52000,NOW-80000).category = "转账";
        check(!RefundEngine.match(returned,db.txns,policy).matched,"多笔同额转账退回不猜测");
        System.out.println("微信页面通过 "+total+" 项");
    }
}

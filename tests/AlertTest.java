import com.jizhang.assistant.core.engine.*;
import com.jizhang.assistant.core.model.*;
import com.jizhang.assistant.core.parse.*;

public class AlertTest {
    static final String WX="com.tencent.mm", BANK="cmb.pb";
    static int checks;
    static RawEvent event(String pkg,String title,String body) {
        RawEvent e=new RawEvent();
        e.kind=RawEvent.KIND_NOTIFICATION;
        e.pkg=pkg; e.title=title; e.body=body; e.receivedAt=System.currentTimeMillis();
        return e;
    }
    static void reject(String pkg,String title,String text) {
        RawEvent e=event(pkg,title,text);
        if (EventParser.shouldCapture(pkg,title,text) || EventParser.parse(e).success
                || IngestEngine.ingest(e,new MemoryStore(),RefundEngine.Policy.defaults()).stored)
            throw new AssertionError("误记 "+pkg+" "+text);
        checks++;
    }
    static Txn accept(String pkg,String body,long cents,int dir) {
        String title=WX.equals(pkg)?"微信支付":"动账通知";
        RawEvent e=event(pkg,title,body);
        IngestEngine.Result r=IngestEngine.ingest(e,new MemoryStore(),RefundEngine.Policy.defaults());
        if (!EventParser.shouldCapture(pkg,title,body) || !r.stored
                || r.txn.amountCents!=cents || r.txn.direction!=dir)
            throw new AssertionError("漏记或金额方向错误 "+body+" "+r.message);
        checks++;
        return r.txn;
    }
    public static void main(String[] args) {
        String[] alerts={
            "您的奖品“3元携程支付返现券（满10.00元可用，储蓄卡专享）”即将到期，请及时使用",
            "【信用透支提醒】截至12月28日21时31分，您账户总欠费9.50元，已启用7天50元话费透支信用额度。请登录APP缴费。当月消费及账单可查询",
            "余额35.00元，请登录客户端缴费", "已收到3元优惠券", "已到账10元红包，点击领取",
            "支付3元即可参与抽奖", "尾号1234在超市消费19元送礼品", "尾号1234本期账单应还350元",
            "尾号1234明日将自动扣款10元", "预约转入800元","预计扣款10元", "请向商家付款35元",
            "扣款失败10元，余额不足", "支付成功35元，交易已撤销", "退款申请已提交，预计到账10元",
            "退款处理中，金额35.00元", "预授权扣款30元", "消费验证码123456，支付100元",
            "今日累计支出88元", "本月消费99元", "上月共收入6000元", "您有1笔待支付19元",
            "已支付¥19.30，已支付¥8.00", "已支付¥19.30，另有8元的支出", "已支付¥0.00",
            "提现成功，预计2小时内到账，免手续费额度3000元", "本月信用额度已提升至3000元",
            "扣款提醒：明天将从银行卡扣款20元", "已支付¥19.30，当前余额30元，交易失败",
            "扣费提醒：明天从尾号1234自动扣费15元", "请保证卡内余额充足，明日扣款10元",
            "如需购买请在餐厅支付10元", "账户尾号1234预计收入100元", "支出500元挑战赛",
            "已使用30元的支出预算", "您有可能收到5元", "每月自动扣费30元", "下周向小王付款20元",
            "会员服务扣款15元提醒", "尾号1234今日共计支出150元", "您有一笔待确认的10元支出"
        };
        for(String s:alerts) {
            reject(BANK,"招商银行",s);
            reject(WX,"微信支付",s);
            reject("com.example.telecom","服务提醒",s);
        }
        reject(WX,"小明","我已支付¥25.00");
        reject("com.example.bankgame","奖励","已到账100元");
        accept(BANK,"您尾号1234的账户于12月28日21:31向中国电信支付人民币50.00元，余额200.00元",5000,Txn.DIR_OUT);
        accept(BANK,"您尾号1234的账户收入人民币1,200.50元，可用余额2000元",120050,Txn.DIR_IN);
        accept(WX,"已支付¥19.30",1930,Txn.DIR_OUT);
        accept(WX,"话费缴费成功50元",5000,Txn.DIR_OUT);
        accept(BANK,"尾号1234消费19.30元，余额120元",1930,Txn.DIR_OUT);
        accept(BANK,"尾号1234支出50元，可用额度3000元",5000,Txn.DIR_OUT);
        accept(BANK,"返现到账3元",300,Txn.DIR_IN);
        accept(BANK,"退款到账￥31.00",3100,Txn.DIR_IN);
        accept(WX,"你有一笔 35.50 元的支出",3550,Txn.DIR_OUT);
        Txn t=accept(WX,"已支付¥19.30，获赠携程支付返现券3元，商户：某酒店",1930,Txn.DIR_OUT);
        if (t.merchant!=null || "旅行".equals(t.category)) throw new AssertionError("促销污染商户或分类");
        System.out.println("通知误报与真实交易对照通过 "+checks+" 项");
    }
}

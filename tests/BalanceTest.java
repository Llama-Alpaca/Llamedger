import com.jizhang.assistant.core.engine.BalanceBook;
import com.jizhang.assistant.core.engine.TransferEngine;
import com.jizhang.assistant.core.model.Txn;

public class BalanceTest {
    private static int checks;
    static void check(boolean pass, String name) {
        if (!pass) throw new AssertionError(name);
        checks++;
    }
    static Txn out(String name,long amount,long at) {
        Txn t = new Txn();
        t.account=name; t.amountCents=amount; t.occurredAt=at;
        return t;
    }
    public static void main(String[] args) {
        BalanceBook b = new BalanceBook();
        b.add("微信",20000,10);
        b.add("饭卡",0,10);
        check(!b.canMove("微信","微信支付") && !b.canMove("微信","现金"), "不能转给自己或未知账户");
        check(b.canMove("微信支付","饭卡"), "微信渠道归一");
        b.apply(out("微信",10000,9),50);
        check(b.total()==20000,"期初前不重复扣");
        Txn move = out("微信",10000,11);
        move.isTransfer=true; move.transferTo="饭卡";
        b.apply(move,50);
        check(b.total()==20000 && b.accounts.get("微信").cents==10000
                && b.accounts.get("饭卡").cents==10000, "转账不改变总额");
        b.apply(out("饭卡",1300,12),50);
        check(b.total()==18700 && b.accounts.get("饭卡").cents==8700, "刷饭卡后才扣钱");
        b.apply(out("饭卡",1300,51),50);
        check(b.total()==18700, "未来流水不计入今天");
        b.apply(out("银行卡",500,16),50);
        check(b.total()==18700 && b.unmatched==1, "未知账户单独提示");
        Txn one=out("微信",1200,16); one.isTransfer=true;
        b.apply(one,50);
        check(b.total()==18700 && b.unmatched==2, "单边转账不减少总资产");
        Txn two=out("饭卡",1200,17); two.direction=Txn.DIR_IN;
        two.isTransfer=true; two.pairTxnId=2; one.pairTxnId=1;
        b.apply(one,50); b.apply(two,50);
        check(b.total()==18700 && b.accounts.get("饭卡").cents==9900, "双边转账");
        Txn paid=out("微信",3100,21);
        paid.status=Txn.STATUS_VOIDED; paid.refundedCents=3100;
        Txn back=out("微信",3100,33); back.direction=Txn.DIR_IN; back.originalTxnId=6;
        b.apply(paid,50); b.apply(back,50);
        check(b.total()==18700, "全额退款不重复加钱");
        BalanceBook reset = new BalanceBook();
        reset.add("微信",6000,25);
        reset.apply(paid,50); reset.apply(back,50);
        check(reset.total()==9100, "校准后收到以前的退款");
        Txn part=out("微信",1000,40); part.refundedCents=200;
        back.amountCents=200; back.occurredAt=42;
        reset.apply(part,50); reset.apply(back,50);
        check(reset.total()==8300, "部分退款");
        MemoryStore store = new MemoryStore();
        store.insertTxn(move);
        Txn income=out("微信",10000,12); income.direction=Txn.DIR_IN;
        store.insertTxn(income);
        check(TransferEngine.tryPair(income,store)==0, "手动转账不吸收同额收入");
        System.out.println("账户余额通过 "+checks+" 项");
    }
}

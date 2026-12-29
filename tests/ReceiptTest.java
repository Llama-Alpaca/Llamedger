import com.jizhang.assistant.core.model.Txn;
import com.jizhang.assistant.core.parse.ReceiptOcr;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/** 绘制模拟支付页，直接测试像素到结构化字段，不使用真实账单。 */
public class ReceiptTest {
    static Font base;
    static ReceiptOcr reader;
    static int passed;
    static void line(Graphics2D g, String text, int size, int y, int width) {
        g.setFont(base.deriveFont((float)size));
        g.drawString(text, (width - g.getFontMetrics().stringWidth(text))/2, y);
    }
    static Txn test(int width, boolean dark, String title, String store, String amount, boolean reverse, String extra) {
        int height = Math.round(width*1.45f);
        BufferedImage image = new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(dark ? Color.BLACK : Color.WHITE);
        g.fillRect(0,0,width,height);
        g.setColor(new Color(7,175,88));
        if (title.startsWith("+")) {
            line(g,title.substring(1),width/25,width/4,width);
            g.fillOval(width/2 - width/7,width/4-width/32,width/36,width/36);
        } else line(g,title,width/25,width/4,width);
        g.setColor(dark ? Color.WHITE : Color.BLACK);
        line(g,store,width/22,reverse ? width*6/10 : width*4/10,width);
        line(g,amount,width/10,reverse ? width*4/10 : width*6/10,width);
        line(g,extra,width/12,width*8/10,width);
        g.dispose();
        return reader.read("com.tencent.mm",image.getRGB(0,0,width,height,null,0,width),width,height,500L);
    }
    static Txn detail(int width, boolean dark, String status, String date, String money) {
        int height = width * 3/2;
        BufferedImage image = new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(dark ? Color.BLACK : Color.WHITE);
        g.fillRect(0,0,width,height);
        Color ink = dark ? Color.WHITE : Color.BLACK;
        g.setColor(ink);
        line(g, "示例市山海美食", width/24, width*48/100, width);
        line(g, money, width/14, width*62/100, width);
        g.setFont(base.deriveFont(width/29f));
        String[] labels = {"当前状态","支付时间","商品","商户全称"};
        String[] values = {status,date,"山海美食(南区店)","商户_示例"};
        for (int i = 0; i < labels.length; i++) {
            int y = width*(86+7*i)/100;
            g.setColor(Color.GRAY);
            g.drawString(labels[i],width*8/100,y);
            g.setColor(ink);
            g.drawString(values[i],width*30/100,y);
        }
        g.dispose();
        return reader.read("com.tencent.mm",image.getRGB(0,0,width,height,null,0,width),width,height,500L);
    }

    static java.util.List<Txn> cards(String title,String method,String when) throws Exception {
        return cards(title,method,when,null);
    }

    static java.util.List<Txn> cards(String title,String method,String when,String extra) throws Exception {
        int w=1264,h=2800;
        BufferedImage bg = new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics2D g = bg.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.DARK_GRAY); g.fillRect(0,0,w,h);
        g.setColor(Color.WHITE); g.fillRect(0,0,w,280);
        g.setColor(Color.BLACK);
        if (extra == null) line(g,title,54,230,w);
        else {
            g.setFont(base.deriveFont(Font.BOLD,54f));
            g.drawString(title,518,235);
        }
        for (int i=0;i<2;i++) {
            int y=extra == null ? 620+i*990 : 290+i*1328;
            g.setColor(Color.WHITE);
            g.fillRoundRect(50,y,w-100,extra==null?810:1010,36,36);
            if (extra==null || i>0) g.fillRect(440,y-102,w-880,62);
            g.setColor(Color.BLACK);
            if (extra==null || i>0) line(g,when,38,y-60,w);
            g.setFont(base.deriveFont(48f));
            g.drawString(i==0?"京东":"示例餐饮",205,y+110);
            line(g,method,46,y+370,w);
            line(g,i==0?"¥26.90":"¥4.00",116,y+536,w);
            g.setColor(Color.GRAY);
            if (extra==null) line(g,i==0?"交易详情":"账单详情",44,y+670,w);
            else {
                g.setFont(base.deriveFont(44f));
                g.drawString(extra,189,y+742);
                g.drawString(i==0?"交易详情":"账单详情",190,y+932);
            }
        }
        g.dispose();
        long now = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse("2026-12-28 10:20:35").getTime();
        return reader.readCards(bg.getRGB(0,0,w,h,null,0,w),w,h,now);
    }

    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        System.out.println("  [PASS] " + label);
        passed++;
    }
    static int statusRow(String key, String value) {
        BufferedImage row = new BufferedImage(1264,154,BufferedImage.TYPE_INT_RGB);
        Graphics2D g = row.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE); g.fillRect(0,0,1264,154);
        g.setFont(base.deriveFont(45f)); g.setColor(Color.GRAY); g.drawString(key,99,100);
        g.setColor(Color.BLACK); g.drawString(value,381,100); g.dispose();
        return reader.successRow(row.getRGB(0,0,1264,154,null,0,1264),1264,154);
    }

    public static void main(String[] args) throws Exception {
        File font = new File("C:/Windows/Fonts/NotoSansSC-VF.ttf");
        base = font.isFile() ? Font.createFont(Font.TRUETYPE_FONT,font) : new Font("Dialog",Font.PLAIN,44);
        if (!base.canDisplay('支')) {
            System.out.println("无中文测试字体，跳过支付页字形测试");
            return;
        }
        BufferedImage card = new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB);
        Graphics2D paint = card.createGraphics();
        paint.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        reader = new ReceiptOcr((ch,size,pixels)->{
            paint.setColor(Color.WHITE);
            paint.fillRect(0,0,64,64);
            paint.setColor(Color.BLACK);
            line(paint,String.valueOf(ch),size,32+Math.round(size*.39f),64);
            card.getRGB(0,0,64,64,pixels,0,64);
        });
        Txn first = test(1264,false,"支付成功","瑞幸咖啡","¥35.00",false,"");
        check(statusRow("当前状态","支付成功")>0, "固定文字复核支付成功");
        check(statusRow("当前状态","支付失败")<0 && statusRow("当前状态","退款成功")<0
                && statusRow("支付说明","支付成功")<0, "失败、退款、非状态行不得补成支付成功");
        check(first != null && first.amountCents == 3500 && "瑞幸咖啡".equals(first.merchant),"1264 宽浅色支付页");
        Txn second = test(1080,true,"付款成功","麦当劳","¥19.90",true,"");
        check(second != null && second.amountCents == 1990 && "麦当劳".equals(second.merchant),"深色金额在前");
        check(test(1264,false,"付款失败","瑞幸咖啡","¥35.00",false,"")==null,"拒绝失败页面");
        check(test(1264,false,"支付成功","瑞幸咖啡","¥35.00",false,"¥15.00")==null,"拒绝多个金额");
        check(test(1264,false,"支付成功","领取优惠","¥35.00",false,"")==null,"拒绝优惠按钮");
        check(test(1264,false,"支付成功","瑞幸咖啡","35.00",false,"")==null,"缺货币符号不识别");
        check(reader.read("com.tencent.mm",new int[1264*1500],1264,1500,500)==null,"空白窗口");
        Txn icon = test(1264,false,"+支付成功","瑞幸咖啡","¥35.00",false,"");
        check(icon != null && "瑞幸咖啡".equals(icon.merchant), "标题前有成功图标");
        check(test(1264,false,"支付成功","瑞幸咖啡","¥35.00",false,"").amountCents == 3500, "重复使用字模");
        String date = "2026年12月28日 11:42:12";
        Txn bill = detail(1264,false,"支付成功",date,"−19.30");
        check(bill != null && "示例市山海美食".equals(bill.merchant) && bill.amountCents == 1930
                && new java.text.SimpleDateFormat("yyyy年MM月dd日 HH:mm:ss",java.util.Locale.CHINA)
                .format(new java.util.Date(bill.occurredAt)).equals(date), "微信双栏详情图读出负金额、商户和实际时间");
        check(detail(1080,true,"支付成功",date,"-19.30") != null, "双栏深色页面");
        Txn currency = detail(1264,false,"支付成功",date,"-¥19.30");
        check(currency != null && currency.amountCents == 1930, "负号与人民币符号同时出现");
        Txn wide = detail(1264,false,"支付成功",date,"−￥19.30");
        check(wide != null && wide.amountCents == 1930, "数学减号与全角人民币符号");
        check(detail(1264,false,"支付成功",date,"¥¥19.30") == null, "重复货币符号无效");
        check(detail(1264,false,"退款成功",date,"−19.30") == null, "详情图拒绝退款状态");
        check(detail(1264,false,"支付成功","", "−19.30") == null, "详情图缺少时间");
        check(detail(1264,false,"支付成功",date, "19.30") == null, "详情图缺少负号");
        String method = "使用示例银行储蓄卡(1234)支付";
        java.util.List<Txn> feed = cards("微信支付",method,"10:20");
        check(feed.size()==2 && "京东".equals(feed.get(0).merchant) && feed.get(0).amountCents==2690
                && "示例餐饮".equals(feed.get(1).merchant) && feed.get(1).amountCents==400,"同屏两张卡片独立取值");
        check(cards("微信支付",method,"").isEmpty(),"截图卡片缺时间不允许补账");
        check(cards("普通页面",method,"10:20").isEmpty(),"仅微信支付服务页");
        check(cards("微信支付","使用示例银行储蓄卡(1234)退款","10:20").isEmpty(),"退款卡不能补全消费");
        java.util.List<Txn> yesterday = cards("微信支付", method, "昨天 21:33");
        check(yesterday.size()==2 && new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm")
                .format(new java.util.Date(yesterday.get(0).occurredAt)).equals("2026-12-27 21:33"),
                "截图保留昨天的真实日期");
        check(cards("微信支付",method,"昨天 21:33","领取支付优惠").size()==1,"首张卡片时间被标题遮住，只读第二张加长卡片");
        check(cards("微信支付",method,"昨天 21:33","退款处理中").isEmpty(),"不可跳过退款状态");
        check(cards("微信支付",method,"昨天 21:33","¥12.00").isEmpty(),"不可跨额外金额取详情");
        check(cards("微信收款",method,"昨天 21:33","领取支付优惠").isEmpty(),"其他加粗标题仍拒绝");
        check(cards("微信支付",method,"昨天 21:33","领取退款").isEmpty(),"领取退款不是优惠提示");
        check(cards("微信支付",method,"昨天 21:33","优惠¥12.00").isEmpty(),"优惠行带金额时不跨行");
        check(cards("微信支付",method,"前天 20:30").size()==2 && reader.cardStage()==ReceiptOcr.CardStage.READY,"前天卡片与诊断状态");
        check(cards("微信支付",method,"").isEmpty() && reader.cardStage()==ReceiptOcr.CardStage.DATE,"缺少日期时保留失败原因");
        paint.dispose();
        System.out.println("支付页图像通过 " + passed + " 项");
    }
}

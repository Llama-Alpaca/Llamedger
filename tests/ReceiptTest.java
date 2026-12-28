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
    static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        System.out.println("  [PASS] " + label);
        passed++;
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
        reader = new ReceiptOcr((ch,pixels)->{
            paint.setColor(Color.WHITE);
            paint.fillRect(0,0,64,64);
            paint.setColor(Color.BLACK);
            line(paint,String.valueOf(ch),44,49,64);
            card.getRGB(0,0,64,64,pixels,0,64);
        });
        Txn first = test(1264,false,"支付成功","瑞幸咖啡","¥35.00",false,"");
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
        paint.dispose();
        System.out.println("支付页图像通过 " + passed + " 项");
    }
}

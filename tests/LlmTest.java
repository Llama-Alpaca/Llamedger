import com.jizhang.assistant.core.engine.PageMatcher;
import com.jizhang.assistant.core.llm.CardSegmenter;
import com.jizhang.assistant.core.llm.DateNormalizer;
import com.jizhang.assistant.core.llm.LlmOutcome;
import com.jizhang.assistant.core.llm.LlmProtocol;
import com.jizhang.assistant.core.llm.OcrLine;
import com.jizhang.assistant.core.model.Txn;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 大模型语义补全核心测试。全部使用虚构商户与合成坐标，不含真实账单。 */
public class LlmTest {
    static int total;
    static final long NOW;
    static {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, Calendar.DECEMBER, 29, 11, 6, 0);
        NOW = c.getTimeInMillis();
    }

    static void check(boolean ok, String text) {
        if (!ok) throw new AssertionError(text);
        total++;
        System.out.println("  [PASS] " + text);
    }

    static OcrLine line(String text, int left, int top, int right, int bottom) {
        return new OcrLine(text, left, top, right, bottom, 0.9f);
    }

    static long at(int year, int month, int day, int hour, int minute, int sec) {
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(year, month - 1, day, hour, minute, sec);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        dates();
        segmenter();
        protocol();
        safeguards();
        safeMatch();
        System.out.println("LlmTest 全部通过，共 " + total + " 项");
    }

    static void dates() {
        check(DateNormalizer.resolve("支付时间 2026年12月28日20:57:16", NOW) == at(2026, 12, 28, 20, 57, 16),
                "详情页完整日期时间精确到秒");
        check(DateNormalizer.resolve("2026年12月28日20:34:11 支付时间", NOW) == at(2026, 12, 28, 20, 34, 11),
                "标签在值后方也能解析时间");
        check(DateNormalizer.resolve("昨天 20:57", NOW) == at(2026, 12, 28, 20, 57, 0), "昨天前缀");
        check(DateNormalizer.resolve("E 20:57", NOW) == at(2026, 12, 28, 20, 57, 0), "裸时间晚于当前时刻判为前一天且容忍图标杂字");
        check(DateNormalizer.resolve("09:31", NOW) == at(2026, 12, 29, 9, 31, 0), "早于当前时刻的裸时间取今天");
        Calendar jan = Calendar.getInstance();
        jan.clear(); jan.set(2027, Calendar.JANUARY, 2, 12, 0, 0);
        check(DateNormalizer.resolve("12月31日 23:59", jan.getTimeInMillis()) == at(2026, 12, 31, 23, 59, 0),
                "跨年 MM月dd日 回退上一年");
        check(DateNormalizer.resolve("25:00", NOW) == -1, "非法小时拒绝");
    }

    static void segmenter() {
        List<OcrLine> raw = new ArrayList<>();
        raw.add(line("11:06", 200, 50, 320, 95)); // 状态栏应排除
        raw.add(line("微信支付", 500, 180, 740, 240));
        raw.add(line("你有优惠即将过期", 100, 320, 500, 370));
        raw.add(line("优惠明细免费兑换券(原价2元)", 100, 440, 700, 490));
        raw.add(line("昨天 20:57", 560, 1200, 730, 1240));
        raw.add(line("8示例餐饮A", 90, 1380, 400, 1440));
        raw.add(line("使用示例银行储蓄卡(1234)支付", 300, 1660, 960, 1710));
        raw.add(line("*19.30", 450, 1780, 800, 1880));
        raw.add(line("账单详信>", 520, 1980, 740, 2030));
        raw.add(line("今天 10:00", 560, 2140, 730, 2180));
        raw.add(line("示例记账助手", 100, 2280, 400, 2330));
        raw.add(line("记账日报", 100, 2360, 300, 2400));
        raw.add(line("昨日支出¥99.99", 100, 2460, 500, 2510));
        // 日报底部超过 0.92*h 的部分也测一下普通行
        raw.add(line("12:05", 560, 2500, 730, 2540)); // 因 >0.92*2800=2576 未到，仍在可视区但不带卡片
        raw.add(line("我的账单", 230, 2610, 435, 2660));

        List<CardSegmenter.Block> blocks = CardSegmenter.segment(raw, 1264, 2800, NOW);
        check(blocks.size() == 1, "广告优惠与记账日报块（无付款方式行）被排除，只保留真支付卡");
        CardSegmenter.Block b = blocks.get(0);
        check(!b.detail && b.occurredAt == at(2026, 12, 28, 20, 57, 0), "卡片绑定自己上方的时间气泡");
        check(String.join(" ", b.lines).contains("示例餐饮A") && !String.join(" ", b.lines).contains("记账日报")
                && !String.join(" ", b.lines).contains("我的账单"), "卡片块不混入相邻块与底栏文字");

        // 裸时间气泡块发生在 11:06 之前：10:20 应解析为今天 10:20
        List<OcrLine> feed2 = new ArrayList<>();
        feed2.add(line("10:20", 580, 400, 680, 440));
        feed2.add(line("示例便利店", 90, 550, 400, 610));
        feed2.add(line("使用示例银行储蓄卡(1234)支付", 300, 800, 960, 850));
        feed2.add(line("¥6.50", 540, 920, 740, 1020));
        List<CardSegmenter.Block> bs2 = CardSegmenter.segment(feed2, 1264, 2800, NOW);
        check(bs2.size() == 1 && bs2.get(0).occurredAt == at(2026, 12, 29, 10, 20, 0), "第二张卡独立换算时间");

        List<OcrLine> detail = new ArrayList<>();
        detail.add(line("示例面馆", 60, 411, 400, 480));
        detail.add(line("-22.00", 500, 977, 750, 1049));
        detail.add(line("当前状态", 116, 1365, 300, 1410));
        detail.add(line("支付成功", 391, 1358, 620, 1410));
        detail.add(line("支付方式", 113, 1560, 300, 1604));
        detail.add(line("示例银行储蓄卡(1234)", 396, 1555, 916, 1607));
        detail.add(line("支付时间", 113, 1650, 300, 1707));
        detail.add(line("2026年12月28日14:13:09", 420, 1659, 999, 1703));
        detail.add(line("交易单号", 115, 1753, 302, 1803));
        detail.add(line("1234567890123456789012345678", 422, 1762, 1147, 1797));
        List<CardSegmenter.Block> db = CardSegmenter.segment(detail, 1264, 2800, NOW);
        check(db.size() == 1 && db.get(0).detail && db.get(0).occurredAt == at(2026, 12, 28, 14, 13, 9),
                "单笔详情页识别为 detail 且时间精确到秒");
        check(String.join(" | ", db.get(0).lines).contains("支付方式 示例银行储蓄卡(1234)")
                && String.join(" | ", db.get(0).lines).contains("当前状态 支付成功"), "同行标签在左值在右合并");

        detail.set(2, line("当前状志",116,1365,300,1410));
        check(CardSegmenter.segment(detail,1264,2800,NOW).size()==1, "左侧状态标签误读，右侧成功值仍可校验");
        detail.set(3, line("支付失败",391,1358,620,1410));
        check(CardSegmenter.segment(detail,1264,2800,NOW).isEmpty(), "左侧标签误读时仍拒绝失败");
        List<OcrLine> promo = new ArrayList<>();
        promo.add(line("你有优惠即将过期", 100, 329, 520, 379));
        promo.add(line("过期时间 2026年12月31日19:00:00", 80, 797, 934, 846));
        promo.add(line("昨天 20:34", 568, 1252, 723, 1294));
        promo.add(line("示例餐饮", 84, 1382, 444, 1463));
        promo.add(line("使用示例银行储蓄卡(1234)支付", 307, 1661, 956, 1705));
        promo.add(line("* 20.00", 437, 1780, 818, 1884));
        List<CardSegmenter.Block> pb = CardSegmenter.segment(promo, 1264, 2800, NOW);
        check(pb.size() == 1 && !pb.get(0).detail, "含过期时间戳的优惠提醒不会误判为单笔详情页");

        check(CardSegmenter.segment(new ArrayList<OcrLine>(), 1080, 2400, NOW).isEmpty(), "空输入返回空列表");

        // 手机真机出现过的案例：OCR 漏掉「付」字，且上方同一个时间气泡对应的是记账日报。
        List<OcrLine> truncated = new ArrayList<>();
        truncated.add(line("11:45", 588, 573, 677, 600));
        truncated.add(line("微信记账本", 112, 710, 407, 759));
        truncated.add(line("记账日报", 71, 870, 302, 925));
        truncated.add(line("昨日支出 ¥305.20,共6笔", 81, 1084, 652, 1130));
        truncated.add(line("日报設置", 100, 1650, 266, 1692));
        truncated.add(line("m示例美食", 106, 1811, 494, 1864));
        truncated.add(line("使用示例銀行储蓄卡(5678)支", 329, 2055, 935, 2096));
        truncated.add(line("22.70", 526, 2165, 804, 2262));
        truncated.add(line("账单详情>", 529, 2342, 730, 2380));
        List<CardSegmenter.Block> tb = CardSegmenter.segment(truncated, 1264, 2800, NOW);
        check(tb.size() == 1 && String.join(" ", tb.get(0).lines).contains("22.70")
                && !String.join(" ", tb.get(0).lines).contains("305.20"), "容忍「使用…支」尾字漏读且剥离上方日报金额");
        check(tb.get(0).occurredAt == -1, "上方紧邻的是日报内容时不把日报气泡时间错套给交易卡");
        check(LlmProtocol.skippedHint(tb, NOW).equals("卡片上方的时间未能对到这张卡，请打开单笔详情核对"),
                "时间气泡被其他内容占用时给出准确提示，不误导去露时间");

        // 真机卡片在店名与付款方式之间出现过小字角标（分类副标题）。
        List<OcrLine> sub = new ArrayList<>();
        sub.add(line("昨天 20:57", 560, 1200, 730, 1240));
        sub.add(line("示例美食", 90, 1380, 400, 1440));
        sub.add(line("、餐饮系统", 92, 1432, 160, 1446));
        sub.add(line("使用示例银行储蓄卡(1234)支付", 300, 1660, 960, 1710));
        sub.add(line("*22.70", 450, 1780, 800, 1880));
        sub.add(line("账单详情>", 520, 1980, 740, 2030));
        List<CardSegmenter.Block> sb = CardSegmenter.segment(sub, 1264, 2800, NOW);
        List<CardSegmenter.Block> sp = new ArrayList<>();
        LlmOutcome sres = LlmProtocol.local("com.tencent.mm", sb, NOW, sp);
        check(sb.size() == 1 && sb.get(0).occurredAt == at(2026, 12, 28, 20, 57, 0)
                && "示例美食".equals(sb.get(0).lines.get(0))
                && !String.join(" ", sb.get(0).lines).contains("餐饮系统"),
                "店名下小字角标被跳过，仍绑定上方时间气泡");
        check(sres.entries.size() == 1 && sres.entries.get(0).amountCents == 2270
                && "示例美食".equals(sres.entries.get(0).merchant), "含角标的卡片可直接补全出正确店名与金额");

        List<OcrLine> sub2 = new ArrayList<>();
        sub2.add(line("10:20", 580, 400, 680, 440));
        sub2.add(line("示例咖啡", 90, 550, 400, 610));
        sub2.add(line("餐饮系统", 92, 600, 180, 620));
        sub2.add(line("使用示例银行储蓄卡(1234)支付", 300, 800, 960, 850));
        sub2.add(line("¥6.50", 540, 920, 740, 1020));
        List<CardSegmenter.Block> sb2 = CardSegmenter.segment(sub2, 1264, 2800, NOW);
        check(sb2.size() == 1 && "示例咖啡".equals(sb2.get(0).lines.get(0))
                && sb2.get(0).occurredAt == at(2026, 12, 29, 10, 20, 0), "无标点但字号更小的角标也能被跳过");

        List<CardSegmenter.Block> twoSub = screen(1264, 2800, "昨天 20:57", "示例面馆", "使用示例银行储蓄卡(1234)支付", "¥19.30",
                "账单详情>", "8示例咖啡", "、餐饮系统", "使用示例银行储蓄卡(1234)支付", "¥26.90", "账单详情>");
        List<CardSegmenter.Block> tp = new ArrayList<>();
        LlmOutcome ttwo = LlmProtocol.local("com.tencent.mm", twoSub, NOW, tp);
        check(twoSub.size() == 2 && twoSub.get(1).occurredAt == -1
                && "8示例咖啡".equals(twoSub.get(1).lines.get(0))
                && !String.join(" ", twoSub.get(1).lines).contains("餐饮系统")
                && ttwo.entries.size() == 1 && ttwo.entries.get(0).amountCents == 1930 && tp.isEmpty(),
                "多卡区间里第二张带角标的卡不串时间、不吞上一张卡");
    }

    static void protocol() {
        String orderLine = "交易单号 1234567890123456789012345678";
        String masked = LlmProtocol.maskSensitive(orderLine);
        check(!masked.contains("1234567890") && LlmProtocol.maskSensitive("尾号 1234") .contains("1234"),
                "20位以上单号脱敏但4位卡尾保留");

        List<CardSegmenter.Block> blocks = new ArrayList<>();
        blocks.add(new CardSegmenter.Block(7, false, "昨天 20:57", at(2026, 12, 28, 20, 57, 0), java.util.Arrays.asList("示例咖啡", "使用示例银行储蓄卡(1234)支付", "¥19.30", "交易详情")));
        String req = LlmProtocol.buildRequestBody("test-model", blocks);
        check(req.contains("\"model\":\"test-model\"") && req.contains("\"thinking\":{\"type\":\"disabled\"}")
                && req.contains("\"response_format\""), "请求体含模型、JSON模式与非思考参数");
        check(!LlmProtocol.buildRequestBody("test-model", blocks, false).contains("\"thinking\""), "兼容模式可省略 thinking");

        String content = "```json\n{\"results\":["
                + "{\"id\":7,\"kind\":\"expense\",\"merchant\":\"示例咖啡\",\"amount\":\"¥19.30\",\"cardTail\":\"1234\",\"payMethod\":\"示例银行储蓄卡\",\"confidence\":0.95,\"reason\":\"明确\"},"
                + "{\"id\":99,\"kind\":\"expense\",\"merchant\":\"幽灵店\",\"amount\":\"5.00\",\"confidence\":0.99}"
                + "]}\n```";
        String wrapped = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"" + escape(content) + "\"}}]}";
        String inner = LlmProtocol.extractContent(wrapped);
        List<LlmProtocol.Parsed> ps = LlmProtocol.parseResults(inner);
        check(ps.size() == 2 && ps.get(0).amountCents == 1930 && ps.get(1).id == 99, "剥离 markdown 围栏并解析外层 choices.content");

        LlmOutcome merged = LlmProtocol.merge("com.tencent.mm", blocks, ps);
        check(merged.cardCount == 1 && merged.entries.size() == 1
                && merged.entries.get(0).occurredAt == blocks.get(0).occurredAt
                && "尾号1234".equals(merged.entries.get(0).account)
                && merged.entries.get(0).merchant.equals("示例咖啡"), "merge 按 id 绑定本地卡块时间并忽略未知 id");

        List<LlmProtocol.Parsed> edge = LlmProtocol.parseResults("{\"results\":["
                + "{\"id\":1,\"kind\":\"退款\",\"merchant\":\"交易详情\",\"amount\":\"-19.30\",\"confidence\":\"0.6\"},"
                + "{\"id\":2,\"kind\":\"expense\",\"merchant\":\"正常店\",\"amount\":\"abc\",\"confidence\":0.9},"
                + "{\"id\":3,\"kind\":\"expense\",\"merchant\":\"*22.00\",\"amount\":22,\"confidence\":0.8}"
                + "]}");
        check("refund".equals(edge.get(0).kind) && edge.get(0).merchant.isEmpty() && edge.get(0).amountCents == 1930
                && edge.get(1).amountCents == 0 && edge.get(2).merchant.isEmpty() && edge.get(2).amountCents == 2200,
                "退款别名、标签词商户、非法金额、符号当商户均在本地被拦下或纠正");

        boolean failed = false;
        try { LlmProtocol.parseResults("这不是JSON"); } catch (IllegalArgumentException e) { failed = true; }
        check(failed, "非 JSON 文本抛出异常而非静默返回脏数据");
    }

    static List<CardSegmenter.Block> screen(int width, int height, String... rows) {
        List<OcrLine> lines = new ArrayList<>();
        int step = height * 76 / 100 / rows.length;
        int y = height / 10;
        for (String s : rows) {
            lines.add(line(s, width / 4, y, width * 3 / 4, y + step / 2));
            y += step;
        }
        return CardSegmenter.segment(lines, width, height, NOW);
    }

    static LlmOutcome resolve(List<CardSegmenter.Block> blocks) {
        return LlmProtocol.local("com.tencent.mm", blocks, NOW, new ArrayList<CardSegmenter.Block>());
    }

    static void safeguards() {
        String method = "使用示例银行储蓄卡(1234)支付";
        String time = "昨天 20:57";
        String status = "当前状态 支付成功";
        String paid = "支付时间 2026年12月28日20:57:16";
        String bank = "支付方式 示例银行储蓄卡(1234)";
        List<CardSegmenter.Block> shop = screen(1264,2800,"京东","小程序","服务 交易详情","-19.98","京东",
                status,paid,"商品 京东-订单编号000000","商户全称 示例商务有限公司",bank);
        check(shop.size()==1 && resolve(shop).entries.get(0).merchant.equals("京东")
                && resolve(shop).entries.get(0).amountCents == 1998, "商家详情页取金额下方的店名");
        check(resolve(screen(1264,2800,"服务 交易详信","一19.98","京东",status,paid,bank))
                .entries.get(0).merchant.equals("京东"), "商家页粗体负号和详情尾字误读");
        Txn node = com.jizhang.assistant.core.parse.PaymentPage.parse("com.tencent.mm",
                java.util.Arrays.asList("京东","服务","交易详情","-19.98","京东",status,paid,bank),NOW);
        check(node != null && "京东".equals(node.merchant), "无障碍节点也识别金额下方的商户");
        check(screen(1264,2800,"交易详情","-19.98","优惠提醒",status,paid,bank).isEmpty()
                && screen(1264,2800,"交易详情","-19.98","商品 示例店",status,paid,bank).isEmpty(),
                "金额下的营销或商品不能作为商户");
        List<CardSegmenter.Block> old = screen(1264,2800,"转账过期退款到账通知","退款金额","￥50.00",
                "12月19日 20:19","京东",method,"￥19.98","交易详情","12月20日 11:45","微信记账本","记账日报");
        check(old.size()==1 && resolve(old).entries.isEmpty()
                && LlmProtocol.skippedHint(old,NOW).equals(PageMatcher.EXPIRED), "旧卡可识别，明确提示超期且不提交");
        check(!LlmProtocol.skippedHint(shop,NOW).equals(PageMatcher.EXPIRED)
                && !LlmProtocol.skippedHint(screen(1264,2800,"京东",method,"￥19.98"),NOW).equals(PageMatcher.EXPIRED),
                "时间缺失与范围内记录不提示超期");
        for (int[] size : new int[][]{{720,1280}, {1080,2400}, {1264,2800}, {1600,2560}}) {
            List<CardSegmenter.Block> two = screen(size[0], size[1], time, "示例面馆", method, "¥19.30",
                    "当前状态 支付成功 对方已收款", "交易详情", "京东", method, "¥26.90", "账单详情");
            check(two.size() == 2 && !two.get(0).lines.contains("京东") && two.get(1).occurredAt == -1
                    && resolve(two).entries.size() == 1 && resolve(two).entries.get(0).amountCents == 1930,
                    size[0] + "px 只为第一张卡绑定时间，第二张不串账");
        }
        check(resolve(screen(1080,2400,"¥30.00", "交易详情", time, "示例面馆", method, "¥19.30",
                "账单详情", "今天 10:00", "京东", method, "￥26.90")).entries.size() == 2, "残卡后两张独立卡");
        check(resolve(screen(1080,2400,time, "示例面馆", method, "¥19.30", "交易详情",
                time, "京东", method, "¥19.30")).entries.isEmpty(), "同分钟同额两卡不能争用一笔扣款");
        check(screen(1080,2400, "支付时间", "13800000000", "订单号 AB123456789").isEmpty(), "单独时间标签不触发");
        check(screen(1080,2400, time, "3元返现券", "使用优惠券支付", "¥3.00").isEmpty(), "优惠券无支付证据");
        check(screen(1080,2400, time, "示例面馆", method, "¥19.30", "¥26.90").isEmpty(), "同卡多个主金额跳过");
        check(screen(1080,2400, time, "示例面馆", method, "¥19.30", "已全额退款").isEmpty(), "退款不补成支出");
        check(screen(1080,2400, time, "示例面馆", method, "¥19.30", "支付失败").isEmpty(), "失败不入账");
        check(resolve(screen(1080,2400,"示例餐厅","-¥19.30",status,paid,bank,"商户单号 可在支持的商户扫码退款"))
                .entries.get(0).amountCents == 1930, "负号加货币符号，区分扫码退款提示和真实退款");
        check(resolve(screen(1080,2400,"−￥19.30","扫二维码付款-给示例小店",status,paid,bank))
                .entries.get(0).merchant.equals("示例小店"), "二维码支付标题可在金额下方");
        check(screen(1080,2400,"示例医院","-50.00",status,paid,bank,"医保统筹 35.00").isEmpty(), "医保拆分缺少实际扣款");
        check(resolve(screen(1080,2400,"示例医院","-50.00",status,paid,bank,"医保统筹 35.00",
                "个人账户 5.00", "现金支付 ￥10.00")).entries.get(0).amountCents == 1000, "医保仅取明确现金扣款");
        check(screen(1080,2400,"示例医院","-50.00",status,paid,bank,"医保统筹 35.00",
                "银行卡支付 15.00","现金支付 12.00").isEmpty(), "多笔可能实付时跳过");
        List<CardSegmenter.Block> hard = screen(1080,2400, time, "8示例咖啡", method, "¥19.30",
                "13800000000", "110000199801010001", "商户单号 A12345678B", "交易详情");
        List<CardSegmenter.Block> pending = new ArrayList<>();
        check(LlmProtocol.local("com.tencent.mm", hard, NOW, pending).entries.isEmpty()
                && pending.size() == 1, "歧义前缀只提供备选");
        String req = LlmProtocol.buildRequestBody("model", pending);
        check(req.contains("8示例咖啡") && req.contains("示例咖啡") && !req.contains("1234")
                && !req.contains("昨天") && !req.contains("20:57") && !req.contains("19.30")
                && !req.contains("13800000000") && !req.contains("19980101") && !req.contains("A12345678B")
                && !req.contains("银行"), "请求只含候选，排除账户、时间、金额、证件和订单");
        check(!LlmProtocol.buildRequestBody("model", screen(1080,2400,"8示例医院药店","-50.00",status,paid,bank))
                .contains("示例医院药店"), "医疗信息不参与云端消歧");
        String good = "{\"id\":1,\"kind\":\"expense\",\"merchant\":\"示例咖啡\",\"confidence\":0.99}";
        for (String bad : new String[]{good.replace("示例咖啡", "京东"), good.replace("0.99", "1.5"),
                good.replace("0.99", "0.84"), good.replace("expense","refund"), good + "," + good,
                good.replace("}", ",\"amount\":\"26.90\"}"), good.replace("}", ",\"cardTail\":\"7890\"}"),
                good.replace("}", ",\"amount\":\"abc\"}"), good.replace(":1,",":1.5,")}) {
            check(LlmProtocol.merge("com.tencent.mm", hard, LlmProtocol.parseResults("[" + bad + "]")).entries.isEmpty(),
                    "拒绝越界、重复或与证据冲突的模型返回 " + bad);
        }
        List<LlmProtocol.Parsed> correct = LlmProtocol.parseResults("[" + good + "]");
        LlmOutcome.Entry chosen = LlmProtocol.merge("com.tencent.mm", hard, correct).entries.get(0);
        check(chosen.amountCents == 1930 && chosen.account.equals("尾号1234") && chosen.merchant.equals("示例咖啡"),
                "模型只选店名，金额卡尾来自本机");
        check(LlmProtocol.merge("com.tencent.mm", java.util.Arrays.asList(
                new CardSegmenter.Block(1, false, time, NOW, new ArrayList<String>())), correct).entries.isEmpty(),
                "没有本地证据时禁止写入");
        check(com.jizhang.assistant.core.parse.WechatPage.cards(java.util.Arrays.asList("微信支付", time,
                "示例面馆",method,"¥19.30","当前状态","支付成功","对方已收款","交易详情","我的账单"), NOW).size()==1,
                "微信节点付款卡兼容多行状态");
        check(com.jizhang.assistant.core.parse.PaymentPage.parse("com.tencent.mm", java.util.Arrays.asList(
                "示例医院", "-50.00", status, paid, bank, "医保统筹 35.00"),NOW) == null, "节点也拒绝医保总价");
        MemoryStore history = new MemoryStore();
        Txn late = new Txn();
        late.autoCreated = true; late.channels = Txn.WECHAT; late.amountCents = 1930;
        late.createdAt = NOW + 100; late.occurredAt = chosen.occurredAt;
        late.merchant = "微信支付"; history.insertTxn(late);
        Txn ev = new Txn();
        ev.merchant = chosen.merchant; ev.amountCents = 1930; ev.occurredAt = chosen.occurredAt;
        ev.createdAt = NOW; ev.channels = Txn.PAGE | Txn.PAGE_WECHAT;
        check(PageMatcher.manualDetail(ev, NOW + 200, history) == null, "晚于截图创建的流水不可被历史详情改写");
    }

    static void safeMatch() {
        MemoryStore store = new MemoryStore();
        Txn row = new Txn();
        row.autoCreated = true; row.channels = Txn.WECHAT;
        row.createdAt = row.occurredAt = at(2026, 12, 28, 20, 57, 30);
        row.amountCents = 1930; row.merchant = "微信支付"; row.category = "餐饮";
        store.insertTxn(row);

        Txn manualEdited = new Txn();
        manualEdited.autoCreated = true; manualEdited.channels = Txn.WECHAT;
        manualEdited.createdAt = manualEdited.occurredAt = at(2026, 12, 28, 21, 10, 0);
        manualEdited.amountCents = 880; manualEdited.merchant = "手改店名"; manualEdited.merchantEdited = true; manualEdited.category = "其他";
        store.insertTxn(manualEdited);

        List<CardSegmenter.Block> blocks = new ArrayList<>();
        blocks.add(new CardSegmenter.Block(1, false, "昨天 20:57", at(2026, 12, 28, 20, 57, 0), java.util.Arrays.asList("示例面馆", "使用示例银行储蓄卡(1234)支付", "¥19.30", "交易详情")));
        List<LlmProtocol.Parsed> ps = LlmProtocol.parseResults("{\"results\":["
                + "{\"id\":1,\"kind\":\"expense\",\"merchant\":\"示例面馆\",\"amount\":\"19.30\",\"confidence\":0.95}]}");
        LlmOutcome out = LlmProtocol.merge("com.tencent.mm", blocks, ps);
        Txn ev = new Txn();
        ev.merchant = out.entries.get(0).merchant; ev.amountCents = out.entries.get(0).amountCents;
        ev.occurredAt = out.entries.get(0).occurredAt; ev.createdAt = NOW; ev.channels = Txn.PAGE | Txn.PAGE_WECHAT;
        check(PageMatcher.canComplete(ev, false, NOW, store) && PageMatcher.canComplete(ev, true, NOW, store)
                && "微信支付".equals(row.merchant), "联网前预检不修改流水");
        ev.amountCents = 2690;
        check(!PageMatcher.canComplete(ev, false, NOW, store) && !PageMatcher.canComplete(ev, true, NOW, store),
                "找不到同额扣款时无需联网");
        ev.amountCents = 1930;
        List<Txn> matched = PageMatcher.matchCards(java.util.Arrays.asList(ev), NOW, store, true);
        check(matched.size() == 1 && "示例面馆".equals(row.merchant) && store.txns.size() == 2,
                "高置信候选经 matchCards 只补全已有扣款且不新建流水");
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

}

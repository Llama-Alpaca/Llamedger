package com.jizhang.assistant.capture;

import com.jizhang.assistant.App;
import com.jizhang.assistant.core.llm.CardSegmenter;
import com.jizhang.assistant.core.llm.LlmOutcome;
import com.jizhang.assistant.core.llm.LlmProtocol;
import com.jizhang.assistant.db.SqliteStore;

import java.util.List;

/** 云端大模型桥接：本地切块 + 本地时间换算 + 一次 HTTPS 请求 + 本地 JSON 校验。仅在后台线程同步调用。 */
public final class LlmBridge {
    public static final String DEFAULT_URL = LlmKeyStore.DEFAULT;
    public static final String DEFAULT_MODEL = "deepseek-flash";

    private LlmBridge() {}

    public static boolean available() { return true; }

    // 仅截图串行工作线程使用。缓存一次请求的候选选择，不缓存截图、密钥、金额或交易时间。
    private static String lastBody;
    private static long lastToken, lastAt;
    private static List<LlmProtocol.Parsed> lastResult;

    public static LlmOutcome recognize(String pkg, List<CardSegmenter.Block> blocks, long token) {
        SqliteStore db = App.db();
        if (blocks.isEmpty() || !LlmCapture.permitted(token, true)) return new LlmOutcome(pkg, 0);
        String baseUrl = LlmKeyStore.endpoint(db.getSetting("llm_base_url", DEFAULT_URL));
        String model = db.getSetting("llm_model", DEFAULT_MODEL);
        String body = LlmProtocol.buildRequestBody(model, blocks);
        if (lastToken == token && body.equals(lastBody) && android.os.SystemClock.elapsedRealtime() - lastAt < 60000L)
            return LlmProtocol.merge(pkg, blocks, lastResult);

        String key = LlmKeyStore.load(db, baseUrl);
        String response;
        try {
            response = LlmHttpClient.post(baseUrl, key, body, 8000, token);
        } catch (LlmHttpClient.HttpStatusException e) {
            if (!e.unsupportedThinking) throw e;
            response = LlmHttpClient.post(baseUrl, key, LlmProtocol.buildRequestBody(model, blocks, false), 8000, token);
        }
        if (!LlmCapture.permitted(token, true)) return new LlmOutcome(pkg, 0);
        List<LlmProtocol.Parsed> parsed = LlmProtocol.parseResults(LlmProtocol.extractContent(response));
        LlmOutcome result = LlmProtocol.merge(pkg, blocks, parsed);
        if (!result.entries.isEmpty()) {
            lastAt = android.os.SystemClock.elapsedRealtime();
            lastToken = token;
            lastResult = parsed;
            lastBody = body;
        }
        return result;
    }

    /** 设置页「测试连接」：发一个最小请求验证地址、模型与 Key 可用。 */
    public static String testConnection(String baseUrl, String model, String apiKey) {
        String url = baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_URL : baseUrl.trim();
        String m = model == null || model.trim().isEmpty() ? DEFAULT_MODEL : model.trim();
        String k = apiKey == null ? "" : apiKey.trim();
        if (k.isEmpty()) throw new RuntimeException("请先填写 API Key");
        String req = "{\"model\":" + quote(m) + ",\"messages\":[{\"role\":\"user\",\"content\":\"只回复 ok\"}]"
                + ",\"max_tokens\":16,\"temperature\":0,\"thinking\":{\"type\":\"disabled\"}}";
        try {
            LlmProtocol.extractContent(LlmHttpClient.post(url, k, req, 8000, -1));
        } catch (LlmHttpClient.HttpStatusException e) {
            if (e.unsupportedThinking) LlmProtocol.extractContent(LlmHttpClient.post(url, k, req.replace(",\"thinking\":{\"type\":\"disabled\"}", ""), 8000, -1));
            else throw e;
        }
        return "连接成功（" + m + " 可用）";
    }

    private static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\');
            b.append(c);
        }
        return b.append('"').toString();
    }
}

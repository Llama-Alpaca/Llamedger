package com.jizhang.assistant.capture;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;

/** OpenAI 兼容的 HTTPS POST。只在后台线程调用。 */
final class LlmHttpClient {
    private LlmHttpClient() {}

    static String chatCompletionsUrl(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/chat/completions")) return base;
        return base + "/chat/completions";
    }

    static String post(String baseUrl, String apiKey, String jsonBody, int timeoutMs, long token) {
        HttpURLConnection conn = null;
        try {
            URLConnection raw = new URL(chatCompletionsUrl(LlmKeyStore.endpoint(baseUrl))).openConnection();
            conn = (HttpURLConnection) raw;
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            if (token >= 0 && !LlmCapture.permitted(token, true)) throw new IllegalStateException();
            OutputStream out = conn.getOutputStream();
            try { out.write(bytes); out.flush(); } finally { out.close(); }

            int code = conn.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String text = in == null ? "" : readUtf8(in, 65536);
            if (code < 200 || code >= 300) {
                throw new HttpStatusException(code, text);
            }
            return text;
        } catch (java.net.SocketTimeoutException e) {
            throw new RuntimeException("大模型请求超时，请稍后重试");
        } catch (java.io.IOException e) {
            throw new RuntimeException("网络连接失败，请检查接口地址和网络");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static final class HttpStatusException extends RuntimeException {
        final boolean unsupportedThinking;
        HttpStatusException(int code, String body) {
            super(friendlyError(code, body));
            unsupportedThinking = code == 400 && body.toLowerCase(java.util.Locale.ROOT).contains("thinking");
        }
    }

    private static String friendlyError(int code, String snippet) {
        if (code == 401) return "API Key 无效或未授权（HTTP 401）";
        if (code == 402 || code == 429 && snippet.contains("insufficient")) return "大模型账户余额不足或配额受限";
        if (code == 429) return "请求过于频繁，请稍后再试（HTTP 429）";
        return "大模型接口返回 HTTP " + code;
    }

    private static String readUtf8(InputStream in, int maxBytes) throws java.io.IOException {
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n, total = 0;
            while ((n = in.read(chunk)) >= 0) {
                total += n;
                if (total > maxBytes) throw new java.io.IOException();
                buf.write(chunk, 0, n);
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (java.io.IOException ignored) {}
        }
    }
}

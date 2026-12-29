package com.jizhang.assistant.core.llm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 极简 JSON 读写（core 不依赖 org.json，保证电脑端单测可直接编译运行）。 */
final class Json {
    private final String s;
    private int p, depth;

    private Json(String s) { this.s = s; }

    static Object parse(String s) {
        Json j = new Json(s);
        j.ws();
        Object v = j.value();
        j.ws();
        if (j.p != s.length()) throw new IllegalArgumentException("JSON 尾部有多余内容");
        return v;
    }

    static String quote(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private void ws() { while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++; }

    private Object value() {
        ws();
        if (p >= s.length()) throw new IllegalArgumentException("JSON 意外结束");
        char c = s.charAt(p);
        if (c == '{' || c == '[') {
            if (++depth > 32) throw new IllegalArgumentException("JSON 嵌套过深");
            try { return c == '{' ? object() : array(); }
            finally { depth--; }
        }
        if (c == '"') return string();
        if (c == 't' && s.startsWith("true", p)) { p += 4; return Boolean.TRUE; }
        if (c == 'f' && s.startsWith("false", p)) { p += 5; return Boolean.FALSE; }
        if (c == 'n' && s.startsWith("null", p)) { p += 4; return null; }
        return number();
    }

    private Map<String, Object> object() {
        Map<String, Object> map = new LinkedHashMap<>();
        p++; ws();
        if (p < s.length() && s.charAt(p) == '}') { p++; return map; }
        while (true) {
            ws();
            String key = string();
            ws();
            if (p >= s.length() || s.charAt(p) != ':') throw new IllegalArgumentException("缺少冒号");
            p++;
            if (map.containsKey(key)) throw new IllegalArgumentException("JSON 字段重复");
            map.put(key, value());
            ws();
            if (p >= s.length()) throw new IllegalArgumentException("对象未闭合");
            char c = s.charAt(p++);
            if (c == '}') return map;
            if (c != ',') throw new IllegalArgumentException("对象缺少逗号");
        }
    }

    private List<Object> array() {
        List<Object> list = new ArrayList<>();
        p++; ws();
        if (p < s.length() && s.charAt(p) == ']') { p++; return list; }
        while (true) {
            list.add(value());
            ws();
            if (p >= s.length()) throw new IllegalArgumentException("数组未闭合");
            char c = s.charAt(p++);
            if (c == ']') return list;
            if (c != ',') throw new IllegalArgumentException("数组缺少逗号");
        }
    }

    private String string() {
        if (s.charAt(p) != '"') throw new IllegalArgumentException("字符串缺少引号");
        p++;
        StringBuilder b = new StringBuilder();
        while (p < s.length()) {
            char c = s.charAt(p++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            if (p >= s.length()) break;
            char e = s.charAt(p++);
            switch (e) {
                case '"': b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/': b.append('/'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'u':
                    if (p + 4 > s.length()) throw new IllegalArgumentException("非法 unicode 转义");
                    b.append((char) Integer.parseInt(s.substring(p, p + 4), 16));
                    p += 4;
                    break;
                default: throw new IllegalArgumentException("未知转义: " + e);
            }
        }
        throw new IllegalArgumentException("字符串未闭合");
    }

    private Object number() {
        int start = p;
        while (p < s.length() && "-+0123456789.eE".indexOf(s.charAt(p)) >= 0) p++;
        if (start == p) throw new IllegalArgumentException("无法解析的值 @" + p);
        String n = s.substring(start, p);
        try {
            if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) return Long.parseLong(n);
            return Double.parseDouble(n);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("非法数字: " + n);
        }
    }
}

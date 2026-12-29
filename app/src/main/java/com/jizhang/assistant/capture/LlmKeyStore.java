package com.jizhang.assistant.capture;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.jizhang.assistant.db.SqliteStore;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 密文绑定接口地址，修改接口必须重新输入密钥。 */
public final class LlmKeyStore {
    public static final String DEFAULT = "https://api.deepseek.com";
    private static final String PREFIX = "ks1:";
    private static final String ALIAS = "llamedger.llm.v1";
    private LlmKeyStore() {}

    public static String endpoint(String value) {
        String url = value == null || value.trim().isEmpty() ? DEFAULT : value.trim();
        try {
            URL u = new URL(url);
            if ("https".equals(u.getProtocol()) && !u.getHost().isEmpty()
                    && u.getUserInfo() == null && u.getQuery() == null && u.getRef() == null
                    && !url.contains("\\") && !url.matches(".*\\s.*")) return url;
        } catch (java.net.MalformedURLException ignored) {}
        throw new IllegalArgumentException("请填写有效的 HTTPS 接口地址");
    }

    private static synchronized SecretKey deviceKey(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey key = (SecretKey) ks.getKey(ALIAS, null);
        if (key != null || !create) return key;
        KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    private static String open(String url, String value) throws Exception {
        if (!value.startsWith(PREFIX)) throw new IllegalStateException();
        String[] parts = value.substring(PREFIX.length()).split(":", 2);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, deviceKey(false), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        cipher.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    private static String seal(String url, String key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, deviceKey(true));
        cipher.updateAAD(url.getBytes(StandardCharsets.UTF_8));
        String value = PREFIX + Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        if (!key.equals(open(url, value))) throw new IllegalStateException();
        return value;
    }

    public static void migrate(SqliteStore db) {
        try {
            String old = db.getSetting("llm_api_key", "");
            if (old.isEmpty() || old.startsWith(PREFIX)) return;
            String url = endpoint(db.getSetting("llm_base_url", DEFAULT));
            String sealed = seal(url, old);
            synchronized (db) {
                if (old.equals(db.getSetting("llm_api_key", "")) && url.equals(endpoint(db.getSetting("llm_base_url", DEFAULT))))
                    db.setSetting("llm_api_key", sealed);
            }
        } catch (Exception ignored) {
            // 不覆盖旧值。读取时只接受已加密内容，可手动重新填写或清除。
        }
    }

    public static String load(SqliteStore db, String url) {
        try {
            return open(endpoint(url), db.getSetting("llm_api_key", ""));
        } catch (Exception failure) {
            throw new IllegalStateException("密钥不可用或地址已改变，请重新填写 API Key");
        }
    }

    public static void save(SqliteStore db, String base, String model, String key, boolean clear, boolean enabled) {
        String url = endpoint(base);
        try {
            String value = clear ? "" : key.isEmpty() ? db.getSetting("llm_api_key", "") : seal(url, key);
            if (!value.isEmpty() && key.isEmpty() && (enabled || !url.equals(db.getSetting("llm_base_url", DEFAULT))))
                open(url, value);
            if (enabled && value.isEmpty()) throw new IllegalStateException();
            db.saveLlmSettings(url, model.isEmpty() ? "deepseek-flash" : model, value, enabled);
        } catch (Exception failure) {
            throw new IllegalStateException("保存失败，请核对地址并重新填写密钥，或关闭并清除密钥");
        }
    }
}

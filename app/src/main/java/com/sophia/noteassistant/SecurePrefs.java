package com.sophia.noteassistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** API key encrypted with AndroidKeyStore AES-GCM; only ciphertext in SharedPreferences. */
public class SecurePrefs {
    private static final String ALIAS = "note_assistant_key";
    private final SharedPreferences sp;

    public SecurePrefs(Context ctx) { sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }

    public void putApiKey(String plain) { putSecret("api_key_enc", plain); }
    public void putSecret(String name, String plain) {
        try {
            if (plain == null || plain.isEmpty()) { sp.edit().remove(name).apply(); return; }
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            String stored = Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
            sp.edit().putString(name, stored).apply();
        } catch (Exception e) { /* never log key material */ }
    }

    public String apiKey() { return secret("api_key_enc"); }
    public String secret(String name) {
        try {
            String stored = sp.getString(name, null);
            if (stored == null) return "";
            String[] p = stored.split(":", 2);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    /** Auto-write timed tasks to the phone calendar (default on). */
    public boolean calendarSync() { return sp.getBoolean("calendar_sync", true); }
    public void putCalendarSync(boolean on) { sp.edit().putBoolean("calendar_sync", on).apply(); }

    /** auto / dialog / inline */
    public String voiceMode() { return sp.getString("voice_mode", "offline"); }
    public void putVoiceMode(String m) { sp.edit().putString("voice_mode", m).apply(); }

    public String hotwords() { return sp.getString("hotwords", ""); }
    public void putHotwords(String h) { sp.edit().putString("hotwords", h == null ? "" : h).apply(); }

    public String jevKey() { return secret("jev_key_enc"); }
    public void putJevKey(String k) { putSecret("jev_key_enc", k); }
    /** jevmodel (default) / typesafe; unknown values normalize to default. */
    public String jevEndpoint() { return JevPolicy.endpointId(sp.getString("jev_endpoint", JevPolicy.DEFAULT_ENDPOINT_ID)); }
    public void putJevEndpoint(String id) { sp.edit().putString("jev_endpoint", JevPolicy.endpointId(id)).apply(); }
    public String jevModel() {
        return JevPolicy.normalizeModel(sp.getString("jev_model", JevPolicy.DEFAULT_MODEL), jevEndpoint());
    }
    public void putJevModel(String m) {
        sp.edit().putString("jev_model", JevPolicy.normalizeModel(m, jevEndpoint())).apply();
    }
    public String coarenaKey() { return secret("coarena_key_enc"); }
    public void putCoarenaKey(String k) { putSecret("coarena_key_enc", k); }
    public String coarenaModel() { return sp.getString("coarena_model", Coarena.DEFAULT_MODEL); }
    public void putCoarenaModel(String m) {
        sp.edit().putString("coarena_model",
                m == null || m.trim().isEmpty() ? Coarena.DEFAULT_MODEL : m.trim()).apply();
    }
    /** auto (Jev first, local fallback) / jev / local / deepseek / coarena */
    public String routerMode() { return sp.getString("router_mode", "auto"); }
    public void putRouterMode(String m) { sp.edit().putString("router_mode", m).apply(); }
    /** zh / en */
    public String lang() { return sp.getString("lang", "zh"); }
    public void putLang(String l) { sp.edit().putString("lang", "en".equals(l) ? "en" : "zh").apply(); }

    public String baseUrl() { return sp.getString("base_url", "https://api.deepseek.com"); }
    public String model() { return sp.getString("model", "deepseek-chat"); }
    public void putBaseModel(String base, String model) {
        sp.edit().putString("base_url", base).putString("model", model).apply();
    }
}

package fr.roaddeck.launcher;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

final class Config {
    private final SharedPreferences prefs;
    private static final String ALIAS = "roaddeck-tuyasecret-v1";
    Config(Context context) { prefs = context.getSharedPreferences("roaddeck", Context.MODE_PRIVATE); }
    synchronized JSONObject read() {
        try { return new JSONObject(prefs.getString("settings", "{}")); }
        catch (JSONException e) { return new JSONObject(); }
    }
    synchronized String string(String key, String fallback) { return read().optString(key, fallback); }
    synchronized int integer(String key, int fallback) { return read().optInt(key, fallback); }
    synchronized boolean bool(String key, boolean fallback) { return read().optBoolean(key, fallback); }
    synchronized JSONObject publicSettings() throws JSONException {
        JSONObject j = read();
        defaults(j, "musicPackage", "com.spotify.music");
        defaults(j, "musicName", "Spotify"); defaults(j, "musicAutoResume", true);
        j.put("wazeMode", "split"); defaults(j, "splitAutoStart", true); defaults(j, "splitCoverBars", true); defaults(j, "splitFrame", true);
        for (String k : Core.list("frameLeft", "frameTop", "frameRight", "frameBottom")) defaults(j, k, 12);
        defaults(j, "overlayWidth", 34);
        defaults(j, "keepScreen", true); defaults(j, "gateConfirm", true);
        defaults(j, "radioPreload", true); defaults(j, "radioBuffer", 15); defaults(j, "tuyaEndpoint", "https://openapi.tuyaeu.com");
        // Gate identifiers must be supplied by the user in Settings.
        defaults(j, "tuyaHome", ""); defaults(j, "tuyaScene", "");
        defaults(j, "wazeOffsetX", 0); defaults(j, "wazeOffsetY", 0);
        defaults(j, "wazeWidthDelta", 0); defaults(j, "wazeHeightDelta", 0);
        j.put("hiddenApps",hiddenApps());
        j.put("hasSecret", prefs.contains("tuyaSecret"));
        return j;
    }
    private static void defaults(JSONObject j, String key, Object value) throws JSONException {
        if (!j.has(key)) j.put(key, value);
    }
    synchronized void save(JSONObject input) throws Exception {
        JSONObject old = read();
        Set<String> strings = Core.set("musicPackage", "musicName", "wazeMode", "tuyaEndpoint", "tuyaClient",
            "tuyaHome", "tuyaScene", "weatherCity", "weatherLat", "weatherLon");
        Set<String> bools = Core.set("radioPreload", "musicAutoResume", "splitAutoStart", "splitCoverBars", "keepScreen", "gateConfirm", "splitFrame");
        for (String k : strings) if (input.has(k)) {
            String value = input.optString(k, "").trim();
            if (value.length() > 256) throw new IllegalArgumentException("Champ trop long : " + k);
            if (k.equals("tuyaEndpoint")) Core.endpoint(value);
            if (k.equals("wazeMode") && !Core.set("split").contains(value))
                throw new IllegalArgumentException("Mode Waze invalide");
            if (k.equals("musicPackage") && !value.matches("[A-Za-z0-9_.]{1,200}"))
                throw new IllegalArgumentException("Application invalide");
            if ((k.equals("tuyaHome") || k.equals("tuyaScene")) && !value.isEmpty()) Core.safeId(value);
            if ((k.equals("weatherLat") || k.equals("weatherLon")) && !value.isEmpty()) {
                double v = Double.parseDouble(value); double bound = k.equals("weatherLat") ? 90 : 180;
                if (!Double.isFinite(v) || Math.abs(v) > bound) throw new IllegalArgumentException("Coordonnée invalide");
            }
            old.put(k, value);
        }
        for (String k : bools) if (input.has(k)) old.put(k, input.optBoolean(k));
        for (String k : Core.list("frameLeft", "frameTop", "frameRight", "frameBottom"))
            if (input.has(k)) old.put(k, Core.clamp(input.optInt(k, 12), 0, 40));
        if (input.has("overlayWidth")) old.put("overlayWidth", OverlayGeometry.percent(input.optInt("overlayWidth",34)));
        if (input.has("radioBuffer")) old.put("radioBuffer", Core.bufferSeconds(input.optInt("radioBuffer",15)));
        for (String k : Core.list("wazeOffsetX","wazeOffsetY","wazeWidthDelta","wazeHeightDelta"))
            if (input.has(k)) old.put(k, Core.clamp(input.optInt(k,0), -200, 200));
        SharedPreferences.Editor editor = prefs.edit();
        if (input.optBoolean("clearSecret", false)) editor.remove("tuyaSecret");
        else if (input.has("tuyaSecret") && !input.optString("tuyaSecret").isEmpty()) {
            String secret = input.getString("tuyaSecret").trim();
            if (secret.length() > 1024) throw new IllegalArgumentException("Secret trop long");
            editor.putString("tuyaSecret", encrypt(secret));
        }
        editor.putString("settings", old.toString()).apply();
    }
    private JSONObject checkedPalette(JSONObject raw) throws JSONException {
        JSONObject p=new JSONObject();
        for(String key:Core.list("accent","accent2","base","surface","ink","muted","onAccent")){
            String color=raw.getString(key);
            if(!color.matches("#[A-Fa-f0-9]{6}"))throw new JSONException("Couleur invalide");
            p.put(key,color);
        }
        return p;
    }
    synchronized void appearance(JSONObject data) throws JSONException {
        JSONObject current=read();
        String id=data.optString("theme","amethyste");
        if(!id.matches("[a-z0-9_-]{1,34}"))throw new JSONException("Thème invalide");
        JSONArray custom=data.optJSONArray("themes"),clean=new JSONArray();
        if(custom!=null){
            if(custom.length()>16)throw new JSONException("16 thèmes personnels maximum");
            for(int i=0;i<custom.length();i++){
                JSONObject entry=custom.getJSONObject(i);
                String name=entry.getString("name").trim(),key=entry.getString("id");
                if(!key.matches("user[0-9]{1,25}")||name.isEmpty()||name.length()>32)throw new JSONException("Nom de thème invalide");
                clean.put(new JSONObject().put("id",key).put("name",name).put("palette",checkedPalette(entry.getJSONObject("palette"))));
            }
        }
        current.put("theme",id).put("palette",checkedPalette(data.getJSONObject("palette")))
                .put("themes",clean).put("motion",Core.clamp(data.optInt("motion",1),0,2));
        prefs.edit().putString("settings",current.toString()).apply();
    }
    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }
    private String encrypt(String value) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key());
        return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" +
            Base64.encodeToString(c.doFinal(value.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
    }
    synchronized String secret() throws Exception {
        String text = prefs.getString("tuyaSecret", ""); if (text.isEmpty()) return "";
        String[] parts = text.split(":", 2);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
    // Per launcher component. Never disable a package or alter its system icon.
    JSONArray hiddenApps() {
        try { return new JSONArray(prefs.getString("hiddenApps", "[]")); }
        catch (JSONException ignored) { return new JSONArray(); }
    }
    void saveHiddenApps(JSONArray items) throws JSONException {
        if (items == null || items.length() > 4096) throw new JSONException("Liste d’applications invalide");
        Set<String> unique = new LinkedHashSet<>();
        for (int i=0; i<items.length(); i++) {
            String name=items.getString(i);
            if(name.isEmpty() || name.length()>1024 || name.indexOf('\n')!=-1)
                throw new JSONException("Nom d’application invalide");
            unique.add(name);
        }
        prefs.edit().putString("hiddenApps",new JSONArray(unique).toString()).apply();
    }
    void cacheWeather(JSONObject j) { prefs.edit().putString("weather", j.toString()).apply(); }
    JSONObject weather() {
        try { return new JSONObject(prefs.getString("weather", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    synchronized JSONArray favorites() {
        try { return new JSONArray(prefs.getString("favorites", "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    synchronized void favorite(JSONObject station) throws Exception {
        String url = Core.streamUrl(station.optString("url"));
        JSONArray old = favorites(), next = new JSONArray(); boolean removed = false;
        for (int i=0;i<old.length();i++) {
            JSONObject item = old.getJSONObject(i);
            if (item.optString("url").equals(url)) removed = true; else next.put(item);
        }
        if (!removed) {
            if (next.length() >= 100) throw new IllegalArgumentException("100 favoris maximum");
            next.put(new JSONObject().put("name", station.optString("name", "Radio")).put("url", url)
                .put("uuid", station.optString("uuid")).put("hls", station.optBoolean("hls"))
                .put("favicon", RadioArtwork.icon(station.optString("favicon"))));
        }
        prefs.edit().putString("favorites", next.toString()).apply();
    }
    void lastStation(JSONObject station) { prefs.edit().putString("station", station.toString()).apply(); }
    JSONObject lastStation() {
        try { return new JSONObject(prefs.getString("station", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
}

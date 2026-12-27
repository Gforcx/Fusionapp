package fr.roaddeck.launcher;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class RadioDirectory {
    private List<String> hosts;
    private long resolvedAt;
    private synchronized List<String> servers() {
        if (hosts!=null && System.currentTimeMillis()-resolvedAt<86400000) return new ArrayList<>(hosts);
        List<String> found=new ArrayList<>();
        try {
            for (InetAddress ip : InetAddress.getAllByName("all.api.radio-browser.info")) {
                String host=ip.getCanonicalHostName();
                if (host.matches("[a-zA-Z0-9.-]+\\.api\\.radio-browser\\.info") && !found.contains(host)) found.add(host);
            }
        } catch(Exception ignored) { }
        if (found.isEmpty()) found.addAll(Core.list("de1.api.radio-browser.info", "nl1.api.radio-browser.info", "at1.api.radio-browser.info"));
        Collections.shuffle(found); hosts=found; resolvedAt=System.currentTimeMillis(); return new ArrayList<>(hosts);
    }
    JSONArray search(String query, boolean franceOnly) throws Exception {
        String q=query.trim(); if(q.length()>100) q=q.substring(0,100);
        String path="/json/stations/search?hidebroken=true&limit=50&order=votes&reverse=true&name="+Http.enc(q);
        if (franceOnly) path += "&countrycode=FR";
        Exception last=null;
        for(String host:servers()) try {
            JSONArray raw=new JSONArray(Http.text("https://"+host+path,"GET","",java.util.Collections.emptyMap()));
            JSONArray result=new JSONArray();
            for(int i=0;i<raw.length();i++) {
                JSONObject s=raw.getJSONObject(i); String url=s.optString("url_resolved",s.optString("url"));
                try { url=Core.streamUrl(url); } catch(Exception e) {continue;}
                result.put(new JSONObject().put("name",s.optString("name","Radio"))
                    .put("url",url).put("uuid",s.optString("stationuuid"))
                    .put("favicon",RadioArtwork.icon(s.optString("favicon")))
                    .put("codec",s.optString("codec")).put("bitrate",s.optInt("bitrate"))
                    .put("hls",s.optInt("hls")==1));
            }
            return result;
        } catch(Exception e) {last=e;}
        throw new Exception("Annuaire radio indisponible. Les favoris et les URL manuelles restent utilisables.",last);
    }
    /** Older favourites stored the directory UUID but no image. Never send the stream URL. */
    List<String> logos(String uuid) {
        if(!uuid.matches("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"))return Collections.emptyList();
        int remaining=2;
        for(String server:servers()) {
            if(remaining--==0 || Thread.currentThread().isInterrupted())break;
            try {
                byte[] json=RadioArtwork.read("https://"+server+"/json/stations/byuuid?uuids="+uuid,true);
                return logosFrom(new JSONArray(new String(json,StandardCharsets.UTF_8)),uuid);
            } catch(Exception ignored) {}
        }
        return Collections.emptyList();
    }
    static List<String> logosFrom(JSONArray choices,String uuid) {
        List<String> urls=new ArrayList<>();
        for(int i=0;i<choices.length();i++) {
            JSONObject item=choices.optJSONObject(i);
            if(item==null || !uuid.equalsIgnoreCase(item.optString("stationuuid")))continue;
            String candidate=RadioArtwork.icon(item.optString("favicon"));
            if(!candidate.isEmpty())urls.add(candidate);
            String website=RadioArtwork.icon(item.optString("homepage"));
            if(!website.isEmpty())urls.add("https://"+java.net.URI.create(website).getHost()+"/favicon.ico");
            break;
        }
        return urls;
    }
    void click(String uuid) {
        if(!uuid.matches("[A-Za-z0-9-]{1,64}"))return;
        for(String host:servers())try { Http.get("https://"+host+"/json/url/"+uuid);return; } catch(Exception ignored) { }
    }
}

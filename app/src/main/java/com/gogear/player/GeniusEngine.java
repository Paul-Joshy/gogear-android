package com.gogear.player;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.util.*;

public class GeniusEngine {
    private final SharedPreferences prefs;
    private final Map<String, Integer> plays = new HashMap<>();
    private final Map<String, Map<String, Integer>> transitions = new HashMap<>();
    private String lastPath = "";

    public GeniusEngine(Context ctx) {
        prefs = ctx.getSharedPreferences("gogear_genius", Context.MODE_PRIVATE);
        load();
    }

    private void load() {
        try {
            JSONObject root = new JSONObject(prefs.getString("data", "{}"));
            JSONObject p = root.optJSONObject("plays");
            if (p != null) {
                Iterator<String> it = p.keys();
                while (it.hasNext()) { String k = it.next(); plays.put(k, p.optInt(k, 0)); }
            }
            JSONObject t = root.optJSONObject("transitions");
            if (t != null) {
                Iterator<String> it = t.keys();
                while (it.hasNext()) {
                    String from = it.next();
                    JSONObject sub = t.optJSONObject(from);
                    if (sub == null) continue;
                    Map<String, Integer> m = new HashMap<>();
                    Iterator<String> it2 = sub.keys();
                    while (it2.hasNext()) { String to = it2.next(); m.put(to, sub.optInt(to, 0)); }
                    transitions.put(from, m);
                }
            }
        } catch (Exception ignored) {}
    }

    private void save() {
        try {
            JSONObject root = new JSONObject();
            JSONObject p = new JSONObject();
            for (Map.Entry<String, Integer> e : plays.entrySet()) p.put(e.getKey(), e.getValue());
            JSONObject t = new JSONObject();
            for (Map.Entry<String, Map<String, Integer>> e : transitions.entrySet()) {
                JSONObject sub = new JSONObject();
                for (Map.Entry<String, Integer> e2 : e.getValue().entrySet()) sub.put(e2.getKey(), e2.getValue());
                t.put(e.getKey(), sub);
            }
            root.put("plays", p);
            root.put("transitions", t);
            prefs.edit().putString("data", root.toString()).apply();
        } catch (Exception ignored) {}
    }

    public void record(String path) {
        if (path == null || path.isEmpty() || path.equals(lastPath)) return;
        plays.put(path, plays.getOrDefault(path, 0) + 1);
        if (!lastPath.isEmpty()) {
            Map<String, Integer> m = transitions.computeIfAbsent(lastPath, k -> new HashMap<>());
            m.put(path, m.getOrDefault(path, 0) + 1);
        }
        lastPath = path;
        save();
    }

    public List<LocalLibrary.Track> topPlayed(List<LocalLibrary.Track> all, int limit) {
        List<LocalLibrary.Track> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> {
            int diff = Integer.compare(plays.getOrDefault(b.path, 0), plays.getOrDefault(a.path, 0));
            return diff != 0 ? diff : a.title.compareToIgnoreCase(b.title);
        });
        return sorted.subList(0, Math.min(limit, sorted.size()));
    }

    public List<LocalLibrary.Track> smartFlow(String seedPath, List<LocalLibrary.Track> all, int limit) {
        Map<String, LocalLibrary.Track> byPath = new HashMap<>();
        for (LocalLibrary.Track t : all) byPath.put(t.path, t);
        Set<String> visited = new HashSet<>();
        List<LocalLibrary.Track> out = new ArrayList<>();

        String cur = (seedPath != null && byPath.containsKey(seedPath)) ? seedPath
            : (!all.isEmpty() ? topPlayed(all, 1).get(0).path : "");

        while (!cur.isEmpty() && out.size() < limit) {
            if (byPath.containsKey(cur) && visited.add(cur)) out.add(byPath.get(cur));
            String best = "";
            int bestScore = -1;
            Map<String, Integer> trans = transitions.get(cur);
            if (trans != null) {
                for (Map.Entry<String, Integer> e : trans.entrySet()) {
                    if (visited.contains(e.getKey()) || !byPath.containsKey(e.getKey())) continue;
                    int sc = e.getValue() * 10 + plays.getOrDefault(e.getKey(), 0);
                    if (sc > bestScore) { bestScore = sc; best = e.getKey(); }
                }
            }
            if (!best.isEmpty()) { cur = best; continue; }
            for (LocalLibrary.Track t : all) {
                if (visited.contains(t.path)) continue;
                int sc = plays.getOrDefault(t.path, 0);
                if (sc > bestScore) { bestScore = sc; best = t.path; }
            }
            cur = best;
        }
        return out;
    }
}

package com.gogear.player;

import android.content.Context;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * File-based config (~/<app-external>/config.json) so pro users can customize
 * themes, click wheel, playlists directory, and optional remote MPD servers via terminal.
 */
public class AppConfig {
    public int theme = 0;
    public boolean clickSound = true;
    public boolean clickHaptic = true;
    public String musicFolder = "Music";
    public String playlistDir = "";

    public static AppConfig load(Context ctx) {
        AppConfig cfg = new AppConfig();
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) return cfg;
        File f = new File(dir, "config.json");
        if (!f.exists()) {
            cfg.save(ctx);
            return cfg;
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = fis.read(b);
            if (n > 0) {
                JSONObject o = new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8));
                cfg.theme = o.optInt("theme", 0);
                cfg.clickSound = o.optBoolean("click_sound", true);
                cfg.clickHaptic = o.optBoolean("click_haptic", true);
                cfg.musicFolder = o.optString("music_folder", "Music");
                cfg.playlistDir = o.optString("playlist_dir", "");
            }
        } catch (Exception ignored) {}
        return cfg;
    }

    public void save(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) return;
        File f = new File(dir, "config.json");
        try (FileOutputStream fos = new FileOutputStream(f)) {
            JSONObject o = new JSONObject();
            o.put("theme", theme);
            o.put("click_sound", clickSound);
            o.put("click_haptic", clickHaptic);
            o.put("music_folder", musicFolder);
            o.put("playlist_dir", playlistDir);
            fos.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }
}

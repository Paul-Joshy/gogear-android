package com.gogear.player;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class LocalLibrary {
    public static class Track {
        public final long id;
        public final Uri uri;
        public final String title, artist, album, path;
        public final long durationMs;
        public final boolean isVideo;
        public Track(long id, Uri uri, String title, String artist, String album, String path, long durationMs, boolean isVideo) {
            this.id = id; this.uri = uri; this.title = title; this.artist = artist;
            this.album = album; this.path = path; this.durationMs = durationMs; this.isVideo = isVideo;
        }
    }

    public static List<Track> scanAudio(Context ctx, String folderFilter) {
        List<Track> out = new ArrayList<>();
        String[] proj = {
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DURATION
        };
        String sel = MediaStore.Audio.Media.IS_MUSIC + "!= 0";
        String[] args = null;
        if (folderFilter != null && !folderFilter.trim().isEmpty()) {
            sel += " AND " + MediaStore.Audio.Media.DATA + " LIKE ?";
            args = new String[]{"%/" + folderFilter.trim().replaceAll("^/+|/+$", "") + "/%"};
        }
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
                sel, args,
                MediaStore.Audio.Media.TITLE + " ASC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String title = safe(c.getString(1), "Unknown Track");
                    String artist = safe(c.getString(2), "Unknown Artist");
                    String album = safe(c.getString(3), "Unknown Album");
                    String path = safe(c.getString(4), "");
                    long dur = c.getLong(5);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                    out.add(new Track(id, uri, title, artist, album, path, dur, false));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static List<Track> scanVideo(Context ctx) {
        List<Track> out = new ArrayList<>();
        String[] proj = {
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DURATION
        };
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
                null, null, MediaStore.Video.Media.DATE_MODIFIED + " DESC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String title = safe(c.getString(1), "Video");
                    String folder = safe(c.getString(2), "Videos");
                    String path = safe(c.getString(3), "");
                    long dur = c.getLong(4);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    out.add(new Track(id, uri, title, folder, folder, path, dur, true));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static Bitmap loadAlbumArt(Context ctx, Uri uri) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            byte[] art = mmr.getEmbeddedPicture();
            if (art != null && art.length > 0) return BitmapFactory.decodeByteArray(art, 0, art.length);
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
        return null;
    }

    public static Map<String, List<Track>> loadM3uPlaylists(Context ctx, List<Track> allAudio) {
        Map<String, List<Track>> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        File dir = new File(ctx.getExternalFilesDir(null), "playlists");
        dir.mkdirs();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".m3u") || name.endsWith(".m3u8"));
        if (files == null) return map;
        for (File f : files) {
            String plName = f.getName().replaceFirst("\\.m3u8?$", "");
            List<Track> tracks = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String base = new File(line).getName();
                    for (Track t : allAudio) {
                        if (t.path.endsWith(base) || t.title.equalsIgnoreCase(base)) {
                            tracks.add(t);
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {}
            map.put(plName, tracks);
        }
        return map;
    }

    public static void saveM3uPlaylist(Context ctx, String name, List<Track> tracks) {
        File dir = new File(ctx.getExternalFilesDir(null), "playlists");
        dir.mkdirs();
        File f = new File(dir, name.replaceAll("[/:*?\"<>|]", "_") + ".m3u");
        try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8))) {
            bw.write("#EXTM3U\n");
            for (Track t : tracks) bw.write(t.path + "\n");
        } catch (Exception ignored) {}
    }

    private static String safe(String s, String def) {
        return (s == null || s.trim().isEmpty() || "<unknown>".equalsIgnoreCase(s.trim())) ? def : s.trim();
    }
}

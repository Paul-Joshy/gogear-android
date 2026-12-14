package com.gogear.player;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static class Theme {
        final String name, bodyBg, screenBg, bezel, headerBg, selBg, text, sub, accent, wheelOuter, wheelStroke, wheelCenter, wheelLabel;
        Theme(String name, String bodyBg, String screenBg, String bezel, String headerBg, String selBg,
              String text, String sub, String accent, String wheelOuter, String wheelStroke, String wheelCenter, String wheelLabel) {
            this.name = name; this.bodyBg = bodyBg; this.screenBg = screenBg; this.bezel = bezel;
            this.headerBg = headerBg; this.selBg = selBg; this.text = text; this.sub = sub; this.accent = accent;
            this.wheelOuter = wheelOuter; this.wheelStroke = wheelStroke; this.wheelCenter = wheelCenter; this.wheelLabel = wheelLabel;
        }
    }

    private static final Theme[] THEMES = {
        new Theme("GoGear Navy", "#0a1526", "#05101f", "#1f4e8c", "#1f4e8c", "#1e78e6", "#ffffff", "#7fb2ff", "#ff9a1f", "#182840", "#2a4a75", "#0d1a2d", "#d8e8ff"),
        new Theme("Classic Silver", "#d8dce0", "#f4f6f8", "#8a949e", "#3a6ea5", "#2b7de9", "#111111", "#445566", "#d9531e", "#ffffff", "#b8c0c8", "#d8dce0", "#66707a"),
        new Theme("Classic Black", "#141414", "#0c0c0c", "#333333", "#222222", "#1e78e6", "#f0f0f0", "#888888", "#ff9a1f", "#1f1f1f", "#3a3a3a", "#141414", "#cccccc"),
        new Theme("Gruvbox Term", "#1d2021", "#282828", "#504945", "#3c3836", "#d79921", "#ebdbb2", "#a89984", "#fe8019", "#32302f", "#504945", "#1d2021", "#ebdbb2"),
        new Theme("Matrix Term", "#020a02", "#000800", "#0f3d0f", "#0a2e0a", "#1a7a1a", "#00ff41", "#00aa2b", "#7dff9a", "#071a07", "#145214", "#020a02", "#00ff41"),
    };

    private static class MenuItem {
        final String icon, label, sub, action, value;
        final int idx;
        final boolean disabled;
        MenuItem(String icon, String label, String sub, String action, String value, int idx) {
            this(icon, label, sub, action, value, idx, false);
        }
        MenuItem(String icon, String label, String sub, String action, String value, int idx, boolean disabled) {
            this.icon = icon; this.label = label; this.sub = sub;
            this.action = action; this.value = value; this.idx = idx; this.disabled = disabled;
        }
    }

    private static class NavFrame {
        String title, kind, artist = "", album = "";
        int cursor = 0;
        List<MenuItem> items = new ArrayList<>();
        List<LocalLibrary.Track> tracks = new ArrayList<>();
    }

    private AppConfig cfg;
    private GeniusEngine genius;
    private SharedPreferences prefs;
    private MediaSession mediaSession;
    private final ExecutorService bg = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Deque<NavFrame> stack = new ArrayDeque<>();

    private List<LocalLibrary.Track> allAudio = new ArrayList<>();
    private List<LocalLibrary.Track> allVideo = new ArrayList<>();
    private final List<LocalLibrary.Track> queue = new ArrayList<>();
    private int queueIdx = -1;
    private final Set<String> likedPaths = new LinkedHashSet<>();

    private MediaPlayer audioPlayer = null;
    private VideoView videoView;
    private MediaPlayer videoMp = null;
    private boolean videoActive = false;
    private boolean earpieceMode = false;
    private PowerManager.WakeLock proximityLock = null;
    private Bitmap currentArt = null;

    private LinearLayout rootLayout, screenLayout, headerLayout, nowPlayingView;
    private FrameLayout contentArea;
    private ClickWheelView wheel;
    private TextView headerTitle, headerStatus, hudBanner;
    private ListView listView;
    private ImageView npArt;
    private TextView npState, npTitle, npArtist, npAlbum, npTime, npVol;
    private ProgressBar npProgress;
    private BaseAdapter adapter;
    private final Runnable hideHud = () -> { if (hudBanner != null) hudBanner.setVisibility(View.GONE); };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("gogear_standalone", MODE_PRIVATE);
        cfg = AppConfig.load(this);
        genius = new GeniusEngine(this);
        likedPaths.addAll(prefs.getStringSet("liked", Collections.emptySet()));

        setupMediaSession();
        buildUi();
        applyTheme();
        pushFrame(homeFrame());
        requestMediaPermissionsAndScan();
        startUiTicker();
    }

    private void requestMediaPermissionsAndScan() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.READ_MEDIA_AUDIO);
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.READ_MEDIA_VIDEO);
        } else {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                perms.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        if (!perms.isEmpty()) requestPermissions(perms.toArray(new String[0]), 101);
        else scanLibrary();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        scanLibrary();
    }

    private void scanLibrary() {
        bg.execute(() -> {
            allAudio = LocalLibrary.scanAudio(this, cfg.musicFolder);
            if (allAudio.isEmpty() && cfg.musicFolder != null && !cfg.musicFolder.isEmpty()) {
                allAudio = LocalLibrary.scanAudio(this, "");
            }
            allVideo = LocalLibrary.scanVideo(this);
            ui.post(() -> showHud("📁 " + (cfg.musicFolder.isEmpty() ? "All" : cfg.musicFolder) + ": " + allAudio.size() + " songs"));
        });
    }

    private Theme th() { return THEMES[Math.abs(cfg.theme) % THEMES.length]; }

    private void setupMediaSession() {
        mediaSession = new MediaSession(this, "GoGearClassic");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { ui.post(MainActivity.this::togglePlayPause); }
            @Override public void onPause() { ui.post(MainActivity.this::togglePlayPause); }
            @Override public void onSkipToNext() { ui.post(() -> skipTrack(1)); }
            @Override public void onSkipToPrevious() { ui.post(() -> skipTrack(-1)); }
        });
        mediaSession.setActive(true);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("gogear_classic", "GoGear Classic", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void buildUi() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setPadding(24, 96, 24, 48);
        rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(24, insets.getSystemWindowInsetTop() + 24, 24, insets.getSystemWindowInsetBottom() + 24);
            return insets;
        });

        FrameLayout screenWrap = new FrameLayout(this);
        LinearLayout.LayoutParams screenLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.08f);
        screenLp.bottomMargin = 24;
        rootLayout.addView(screenWrap, screenLp);

        screenLayout = new LinearLayout(this) {
            @Override public boolean onInterceptTouchEvent(MotionEvent ev) { return true; }
        };
        screenLayout.setOrientation(LinearLayout.VERTICAL);
        screenWrap.addView(screenLayout, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerLayout = new LinearLayout(this);
        headerLayout.setOrientation(LinearLayout.HORIZONTAL);
        headerLayout.setPadding(20, 14, 20, 14);
        headerTitle = new TextView(this);
        headerTitle.setTextSize(16);
        headerTitle.setTypeface(null, Typeface.BOLD);
        headerTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerStatus = new TextView(this);
        headerStatus.setTextSize(14);
        headerStatus.setTypeface(null, Typeface.BOLD);
        headerLayout.addView(headerTitle);
        headerLayout.addView(headerStatus);
        screenLayout.addView(headerLayout);

        contentArea = new FrameLayout(this);
        contentArea.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        screenLayout.addView(contentArea);

        videoView = new VideoView(this);
        videoView.setVisibility(View.GONE);
        contentArea.addView(videoView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        listView = new ListView(this);
        listView.setDividerHeight(0);
        listView.setClickable(false);
        listView.setFocusable(false);
        contentArea.addView(listView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        adapter = new BaseAdapter() {
            @Override public int getCount() { return cur() == null ? 0 : cur().items.size(); }
            @Override public Object getItem(int i) { return cur().items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int pos, View cv, ViewGroup parent) {
                LinearLayout row = (cv instanceof LinearLayout) ? (LinearLayout) cv : new LinearLayout(MainActivity.this);
                row.removeAllViews();
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(22, 14, 22, 14);
                MenuItem it = cur().items.get(pos);
                boolean sel = pos == cur().cursor;
                Theme t = th();
                row.setBackgroundColor(sel ? Color.parseColor(t.selBg) : Color.TRANSPARENT);

                TextView tv = new TextView(MainActivity.this);
                tv.setText(it.icon + "  " + it.label);
                tv.setTextColor(it.disabled ? Color.parseColor("#4a5a6a") : (sel ? Color.WHITE : Color.parseColor(t.text)));
                tv.setTextSize(15);
                tv.setTypeface(null, sel && !it.disabled ? Typeface.BOLD : Typeface.NORMAL);
                tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(tv);

                if (it.sub != null && !it.sub.isEmpty()) {
                    TextView sub = new TextView(MainActivity.this);
                    sub.setText(it.sub);
                    sub.setTextColor(it.disabled ? Color.parseColor("#4a5a6a") : (sel ? Color.WHITE : Color.parseColor(t.sub)));
                    sub.setTextSize(14);
                    row.addView(sub);
                }
                return row;
            }
        };
        listView.setAdapter(adapter);

        nowPlayingView = new LinearLayout(this);
        nowPlayingView.setOrientation(LinearLayout.VERTICAL);
        nowPlayingView.setGravity(Gravity.CENTER);
        nowPlayingView.setPadding(24, 14, 24, 14);
        nowPlayingView.setVisibility(View.GONE);
        contentArea.addView(nowPlayingView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        npArt = new ImageView(this);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(240, 240);
        artLp.bottomMargin = 12;
        npArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        nowPlayingView.addView(npArt, artLp);

        npState = makeText(13, true);
        npTitle = makeText(18, true);
        npArtist = makeText(14, false);
        npAlbum = makeText(12, false);
        npProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        npProgress.setMax(1000);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20);
        pbLp.topMargin = 14; pbLp.bottomMargin = 6;
        npTime = makeText(12, false);
        npVol = makeText(12, false);

        nowPlayingView.addView(npState);
        nowPlayingView.addView(npTitle);
        nowPlayingView.addView(npArtist);
        nowPlayingView.addView(npAlbum);
        nowPlayingView.addView(npProgress, pbLp);
        nowPlayingView.addView(npTime);
        nowPlayingView.addView(npVol);

        hudBanner = new TextView(this);
        hudBanner.setTextColor(Color.WHITE);
        hudBanner.setTextSize(13);
        hudBanner.setTypeface(null, Typeface.BOLD);
        hudBanner.setPadding(24, 10, 24, 10);
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setColor(Color.parseColor("#CC1e78e6"));
        hudBg.setCornerRadius(32f);
        hudBanner.setBackground(hudBg);
        hudBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hudLp.bottomMargin = 16;
        screenWrap.addView(hudBanner, hudLp);

        wheel = new ClickWheelView(this, null);
        wheel.soundEnabled = cfg.clickSound;
        wheel.hapticEnabled = cfg.clickHaptic;
        wheel.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        wheel.setListener(new ClickWheelView.Listener() {
            @Override public void onScroll(int delta) {
                if ("now".equals(cur().kind)) scrub(delta);
                else moveCursor(delta);
            }
            @Override public void onMenu() { popFrame(); }
            @Override public void onPrev() { handleLeft(); }
            @Override public void onNext() { handleRight(); }
            @Override public void onPlayPause() { togglePlayPause(); }
            @Override public void onSelect() { activateSelected(); }
        });
        rootLayout.addView(wheel);
        setContentView(rootLayout);
    }

    private TextView makeText(int sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setTextSize(sp);
        tv.setGravity(Gravity.CENTER);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, 4, 0, 4);
        return tv;
    }

    private void showHud(String msg) {
        ui.removeCallbacks(hideHud);
        hudBanner.setText(msg);
        hudBanner.setVisibility(View.VISIBLE);
        ui.postDelayed(hideHud, 1400);
    }

    private void applyTheme() {
        Theme t = th();
        rootLayout.setBackgroundColor(Color.parseColor(t.bodyBg));
        GradientDrawable bezel = new GradientDrawable();
        bezel.setColor(Color.parseColor(t.screenBg));
        bezel.setCornerRadius(24f);
        bezel.setStroke(4, Color.parseColor(t.bezel));
        screenLayout.setBackground(bezel);
        headerLayout.setBackgroundColor(Color.parseColor(t.headerBg));
        headerTitle.setTextColor(Color.WHITE);
        headerStatus.setTextColor(Color.parseColor(t.accent));
        listView.setBackgroundColor(Color.parseColor(t.screenBg));
        nowPlayingView.setBackgroundColor(Color.parseColor(t.screenBg));
        npState.setTextColor(Color.parseColor(t.accent));
        npTitle.setTextColor(Color.parseColor(t.text));
        npArtist.setTextColor(Color.parseColor(t.sub));
        npAlbum.setTextColor(Color.parseColor(t.sub));
        npTime.setTextColor(Color.parseColor(t.accent));
        npVol.setTextColor(Color.parseColor(t.sub));
        wheel.applyTheme(t.wheelOuter, t.wheelStroke, t.wheelCenter, t.wheelLabel);
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            int stream = earpieceMode ? AudioManager.STREAM_VOICE_CALL : AudioManager.STREAM_MUSIC;
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int c = am.getStreamVolume(stream);
                int max = am.getStreamMaxVolume(stream);
                int next = Math.max(0, Math.min(max, c + (keyCode == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1)));
                am.setStreamVolume(stream, next, 0);
                int pct = max > 0 ? (next * 100) / max : 50;
                int bars = pct / 10;
                StringBuilder sb = new StringBuilder("🔊 ");
                for (int i = 0; i < 10; i++) sb.append(i < bars ? "█" : "░");
                sb.append(" ").append(pct).append("%");
                showHud(sb.toString());
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private NavFrame cur() { return stack.peek(); }
    private void pushFrame(NavFrame f) { stack.push(f); renderFrame(); }
    private void popFrame() { if (stack.size() > 1) { stack.pop(); renderFrame(); } }

    private void moveCursor(int delta) {
        NavFrame f = cur();
        if (f == null || f.items.isEmpty()) return;
        f.cursor = (f.cursor + delta + f.items.size()) % f.items.size();
        adapter.notifyDataSetChanged();
        listView.setSelectionFromTop(f.cursor, Math.max(0, listView.getHeight() / 3));
    }

    private void renderFrame() {
        NavFrame f = cur();
        headerTitle.setText(f.title);
        boolean isNow = "now".equals(f.kind);
        boolean showAudioNp = isNow && !videoActive;
        nowPlayingView.setVisibility(showAudioNp ? View.VISIBLE : View.GONE);
        listView.setVisibility(isNow ? View.GONE : View.VISIBLE);
        videoView.setVisibility(videoActive ? View.VISIBLE : View.GONE);
        if (showAudioNp) renderNowPlaying();
        else if (!isNow) {
            adapter.notifyDataSetChanged();
            listView.setSelectionFromTop(f.cursor, Math.max(0, listView.getHeight() / 3));
        }
    }

    private NavFrame homeFrame() {
        NavFrame f = new NavFrame();
        f.kind = "menu"; f.title = "🎵 GoGear";
        f.items.add(new MenuItem("💿", "Now Playing", "›", "now", "", 0));
        f.items.add(new MenuItem("🎵", "Music", "›", "music", "", 0));
        f.items.add(new MenuItem("📑", "Playlists", "›", "playlists", "", 0));
        f.items.add(new MenuItem("🎬", "Videos", "›", "videos", "", 0));
        f.items.add(new MenuItem("📋", "Queue", "›", "queue", "", 0));
        f.items.add(new MenuItem("❤️", "Liked Songs", "›", "liked", "", 0));
        f.items.add(new MenuItem("🔊", "Audio Output", "›", "audio", "", 0));
        f.items.add(new MenuItem("⚙️", "Settings", "›", "settings", "", 0));
        return f;
    }

    private void playTrackList(List<LocalLibrary.Track> list, int idx) {
        if (list.isEmpty()) return;
        queue.clear();
        queue.addAll(list);
        queueIdx = Math.max(0, Math.min(idx, queue.size() - 1));
        startCurrentTrack(0);
    }

    private void startCurrentTrack(int seekMs) {
        if (queueIdx < 0 || queueIdx >= queue.size()) return;
        LocalLibrary.Track t = queue.get(queueIdx);
        genius.record(t.path);
        stopAudio();
        if (t.isVideo) {
            videoActive = true;
            NavFrame nf = new NavFrame(); nf.kind = "now"; nf.title = "🎬 " + t.title;
            pushFrame(nf);
            videoView.setVideoURI(t.uri);
            videoView.setOnPreparedListener(mp -> {
                videoMp = mp;
                int vw = mp.getVideoWidth(), vh = mp.getVideoHeight();
                int cw = Math.max(1, contentArea.getWidth() - 16), ch = Math.max(1, contentArea.getHeight() - 16);
                if (vw > 0 && vh > 0) {
                    float sc = Math.min((float) cw / vw, (float) ch / vh);
                    videoView.setLayoutParams(new FrameLayout.LayoutParams(Math.round(vw * sc), Math.round(vh * sc), Gravity.CENTER));
                }
                int resume = seekMs > 0 ? seekMs : prefs.getInt("vid_pos_" + t.path, 0);
                if (resume > 0) videoView.seekTo(resume);
                videoView.start();
            });
            return;
        }
        videoActive = false;
        videoView.stopPlayback();
        videoView.setVisibility(View.GONE);
        try {
            audioPlayer = new MediaPlayer();
            audioPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(earpieceMode ? AudioAttributes.USAGE_VOICE_COMMUNICATION : AudioAttributes.USAGE_MEDIA)
                .setContentType(earpieceMode ? AudioAttributes.CONTENT_TYPE_SPEECH : AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
            audioPlayer.setDataSource(this, t.uri);
            audioPlayer.setOnPreparedListener(mp -> {
                mp.start();
                if (seekMs > 0) mp.seekTo(seekMs);
                renderNowPlaying();
                updateLockScreen(t);
            });
            audioPlayer.setOnCompletionListener(mp -> skipTrack(1));
            audioPlayer.prepareAsync();
            bg.execute(() -> {
                currentArt = LocalLibrary.loadAlbumArt(this, t.uri);
                ui.post(() -> { if ("now".equals(cur().kind)) renderNowPlaying(); updateLockScreen(t); });
            });
        } catch (Exception e) {
            showHud("⚠️ Playback error");
        }
        if (!"now".equals(cur().kind)) {
            NavFrame nf = new NavFrame(); nf.kind = "now"; nf.title = "💿 Now Playing";
            pushFrame(nf);
        } else {
            renderFrame();
        }
    }

    private void stopAudio() {
        if (audioPlayer != null) {
            try { audioPlayer.stop(); } catch (Exception ignored) {}
            try { audioPlayer.release(); } catch (Exception ignored) {}
            audioPlayer = null;
        }
    }

    private void togglePlayPause() {
        if (videoActive) {
            if (videoView.isPlaying()) { videoView.pause(); showHud("❚❚ Paused"); }
            else { videoView.start(); showHud("▶ Playing"); }
        } else if (audioPlayer != null) {
            if (audioPlayer.isPlaying()) { audioPlayer.pause(); showHud("❚❚ Paused"); }
            else { audioPlayer.start(); showHud("▶ Playing"); }
            if ("now".equals(cur().kind)) renderNowPlaying();
        }
    }

    private void skipTrack(int dir) {
        if (queue.isEmpty()) return;
        queueIdx = (queueIdx + dir + queue.size()) % queue.size();
        startCurrentTrack(0);
    }

    private void scrub(int delta) {
        if (videoActive && videoMp != null) {
            int pos = Math.max(0, Math.min(videoMp.getDuration(), videoMp.getCurrentPosition() + delta * 500));
            if (Build.VERSION.SDK_INT >= 26) videoMp.seekTo(pos, MediaPlayer.SEEK_CLOSEST_SYNC);
            else videoMp.seekTo(pos);
            showHud("🎬 " + fmtTime(pos / 1000.0));
        } else if (audioPlayer != null) {
            int pos = Math.max(0, Math.min(audioPlayer.getDuration(), audioPlayer.getCurrentPosition() + delta * 1000));
            audioPlayer.seekTo(pos);
            renderNowPlaying();
        }
    }

    private void handleRight() {
        NavFrame f = cur();
        if ("now".equals(f.kind)) { skipTrack(1); return; }
        if (f.items.isEmpty() || f.cursor >= f.items.size()) return;
        MenuItem it = f.items.get(f.cursor);
        if ("queue".equals(f.kind) && "queue_play".equals(it.action)) {
            if (it.idx >= 0 && it.idx < queue.size()) {
                queue.remove(it.idx);
                f.items.remove(f.cursor);
                if (f.cursor >= f.items.size() && !f.items.isEmpty()) f.cursor = f.items.size() - 1;
                adapter.notifyDataSetChanged();
                showHud("➖ Removed from Queue");
            }
        } else if ("track".equals(it.action) && it.idx < f.tracks.size()) {
            queue.add(f.tracks.get(it.idx));
            showHud("➕ Enqueued " + it.label);
        }
    }

    private void handleLeft() {
        NavFrame f = cur();
        if ("now".equals(f.kind)) { skipTrack(-1); return; }
        if (f.items.isEmpty() || f.cursor >= f.items.size()) return;
        MenuItem it = f.items.get(f.cursor);
        if ("track".equals(it.action) && it.idx < f.tracks.size()) {
            String path = f.tracks.get(it.idx).path;
            boolean added;
            if (likedPaths.contains(path)) { likedPaths.remove(path); added = false; }
            else { likedPaths.add(path); added = true; }
            prefs.edit().putStringSet("liked", new HashSet<>(likedPaths)).apply();
            showHud(added ? "❤️ Liked" : "🤍 Unliked");
        }
    }

    private void activateSelected() {
        NavFrame f = cur();
        if ("now".equals(f.kind)) { togglePlayPause(); return; }
        if (f.items.isEmpty() || f.cursor >= f.items.size()) return;
        MenuItem it = f.items.get(f.cursor);
        if (it.disabled) { showHud("⚠️ " + it.label + " unavailable"); return; }

        switch (it.action) {
            case "now": { NavFrame nf = new NavFrame(); nf.kind = "now"; nf.title = "💿 Now Playing"; pushFrame(nf); break; }
            case "music": {
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "🎵 Music";
                nf.items.add(new MenuItem("🎤", "Artists", "›", "artists", "", 0));
                nf.items.add(new MenuItem("💿", "Albums", "›", "albums", "", 0));
                nf.items.add(new MenuItem("🎵", "Tracks", "›", "tracks", "", 0));
                pushFrame(nf); break;
            }
            case "artists": {
                TreeSet<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                for (LocalLibrary.Track t : allAudio) set.add(t.artist);
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "🎤 Artists";
                for (String a : set) nf.items.add(new MenuItem("🎤", a, "›", "artist", a, 0));
                pushFrame(nf); break;
            }
            case "artist": {
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "🎤 " + it.value; nf.artist = it.value;
                nf.items.add(new MenuItem("💿", "Albums", "›", "artist_albums", it.value, 0));
                for (LocalLibrary.Track t : allAudio) {
                    if (t.artist.equalsIgnoreCase(it.value)) {
                        nf.tracks.add(t);
                        nf.items.add(new MenuItem("🎵", t.title, "", "track", t.path, nf.tracks.size() - 1));
                    }
                }
                pushFrame(nf); break;
            }
            case "artist_albums": {
                TreeSet<String> albs = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                for (LocalLibrary.Track t : allAudio) if (t.artist.equalsIgnoreCase(it.value)) albs.add(t.album);
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "💿 " + it.value; nf.artist = it.value;
                for (String a : albs) nf.items.add(new MenuItem("💿", a, "›", "artist_album", a, 0));
                pushFrame(nf); break;
            }
            case "artist_album": {
                List<LocalLibrary.Track> list = new ArrayList<>();
                for (LocalLibrary.Track t : allAudio)
                    if (t.artist.equalsIgnoreCase(f.artist) && t.album.equalsIgnoreCase(it.value)) list.add(t);
                pushFrame(tracksFrame("💿 " + it.value, list)); break;
            }
            case "albums": {
                TreeSet<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                for (LocalLibrary.Track t : allAudio) set.add(t.album);
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "💿 Albums";
                for (String a : set) nf.items.add(new MenuItem("💿", a, "›", "album", a, 0));
                pushFrame(nf); break;
            }
            case "album": {
                List<LocalLibrary.Track> list = new ArrayList<>();
                for (LocalLibrary.Track t : allAudio) if (t.album.equalsIgnoreCase(it.value)) list.add(t);
                pushFrame(tracksFrame("💿 " + it.value, list)); break;
            }
            case "tracks": pushFrame(tracksFrame("🎵 Tracks", allAudio)); break;
            case "playlists": {
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "📑 Playlists";
                nf.items.add(new MenuItem("✨", "Genius: Smart Flow", "▶", "genius_flow", "", 0));
                nf.items.add(new MenuItem("🔥", "Genius: Top Played", "▶", "genius_top", "", 0));
                Map<String, List<LocalLibrary.Track>> pls = LocalLibrary.loadM3uPlaylists(this, allAudio);
                for (String name : pls.keySet()) nf.items.add(new MenuItem("📑", name, "›", "pl_open", name, 0));
                pushFrame(nf); break;
            }
            case "pl_open": {
                Map<String, List<LocalLibrary.Track>> pls = LocalLibrary.loadM3uPlaylists(this, allAudio);
                pushFrame(tracksFrame("📑 " + it.value, pls.getOrDefault(it.value, Collections.emptyList()))); break;
            }
            case "genius_flow": {
                String seed = (queueIdx >= 0 && queueIdx < queue.size()) ? queue.get(queueIdx).path : "";
                List<LocalLibrary.Track> mix = genius.smartFlow(seed, allAudio, 25);
                LocalLibrary.saveM3uPlaylist(this, "Genius Mix", mix);
                playTrackList(mix, 0); break;
            }
            case "genius_top": {
                List<LocalLibrary.Track> mix = genius.topPlayed(allAudio, 25);
                LocalLibrary.saveM3uPlaylist(this, "Top Played", mix);
                playTrackList(mix, 0); break;
            }
            case "videos": pushFrame(tracksFrame("🎬 Videos", allVideo)); break;
            case "liked": {
                List<LocalLibrary.Track> list = new ArrayList<>();
                for (LocalLibrary.Track t : allAudio) if (likedPaths.contains(t.path)) list.add(t);
                pushFrame(tracksFrame("❤️ Liked Songs", list)); break;
            }
            case "queue": {
                NavFrame nf = new NavFrame(); nf.kind = "queue"; nf.title = "📋 Queue (⏭ del)";
                nf.items.add(new MenuItem("🧹", "Clear Queue", "", "clear_q", "", 0));
                for (int i = 0; i < queue.size(); i++)
                    nf.items.add(new MenuItem(queue.get(i).isVideo ? "🎬" : "🎵", queue.get(i).title, "", "queue_play", "", i));
                pushFrame(nf); break;
            }
            case "clear_q": queue.clear(); queueIdx = -1; stopAudio(); showHud("🧹 Queue cleared"); popFrame(); break;
            case "queue_play": queueIdx = it.idx; startCurrentTrack(0); break;
            case "track": playTrackList(f.tracks, it.idx); break;
            case "audio": {
                boolean btOk = hasDevice(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
                boolean wiredOk = hasDevice(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET);
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "🔊 Audio Output";
                nf.items.add(new MenuItem("📢", "Phone Speakers", "", "set_audio", "speaker", 0, false));
                nf.items.add(new MenuItem("🎵", "Wired Earphones", wiredOk ? "" : "unplugged", "set_audio", "wired", 0, !wiredOk));
                nf.items.add(new MenuItem("🎧", "Bluetooth", btOk ? "" : "disconnected", "set_audio", "bt", 0, !btOk));
                nf.items.add(new MenuItem("👂", "Earpiece (Call Speaker)", "", "set_audio", "earpiece", 0, false));
                pushFrame(nf); break;
            }
            case "set_audio": setAudioOutput(it.value); break;
            case "settings": {
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "⚙️ Settings";
                nf.items.add(new MenuItem("📁", "Music Folder", cfg.musicFolder.isEmpty() ? "All" : cfg.musicFolder, "pick_folder", "", 0));
                nf.items.add(new MenuItem("🔊", "Click Sound", cfg.clickSound ? "ON" : "OFF", "t_sound", "", 0));
                nf.items.add(new MenuItem("📳", "Vibration", cfg.clickHaptic ? "ON" : "OFF", "t_haptic", "", 0));
                nf.items.add(new MenuItem("🎨", "Theme", th().name + " ›", "themes", "", 0));
                nf.items.add(new MenuItem("🔄", "Rescan Library", "", "rescan", "", 0));
                pushFrame(nf); break;
            }
            case "pick_folder": {
                String[] opts = {"Music", "Music/yt", "Download", ""};
                String[] labels = {"Music", "Music/yt", "Download", "All Folders"};
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "📁 Music Folder";
                for (int i = 0; i < opts.length; i++)
                    nf.items.add(new MenuItem("📁", labels[i], opts[i].equals(cfg.musicFolder) ? "●" : "", "set_folder", opts[i], i));
                pushFrame(nf); break;
            }
            case "set_folder": cfg.musicFolder = it.value; cfg.save(this); popFrame(); scanLibrary(); break;
            case "t_sound": cfg.clickSound = !cfg.clickSound; wheel.soundEnabled = cfg.clickSound; cfg.save(this); popFrame(); showHud("🔊 Click: " + (cfg.clickSound ? "ON" : "OFF")); break;
            case "t_haptic": cfg.clickHaptic = !cfg.clickHaptic; wheel.hapticEnabled = cfg.clickHaptic; cfg.save(this); popFrame(); showHud("📳 Vibration: " + (cfg.clickHaptic ? "ON" : "OFF")); break;
            case "rescan": scanLibrary(); break;
            case "themes": {
                NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = "🎨 Themes";
                for (int i = 0; i < THEMES.length; i++) nf.items.add(new MenuItem("🎨", THEMES[i].name, i == cfg.theme ? "●" : "", "set_theme", "", i));
                pushFrame(nf); break;
            }
            case "set_theme": cfg.theme = it.idx; cfg.save(this); applyTheme(); popFrame(); showHud("🎨 " + th().name); break;
        }
    }

    private void setAudioOutput(String mode) {
        int curPos = (audioPlayer != null) ? audioPlayer.getCurrentPosition() : 0;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if ("earpiece".equals(mode)) {
            earpieceMode = true;
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                proximityLock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "GoGear:Prox");
                proximityLock.acquire(4 * 60 * 60 * 1000L);
            }
            if (am != null) {
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                am.setSpeakerphoneOn(false);
            }
            if (queueIdx >= 0 && !videoActive) startCurrentTrack(curPos);
            showHud("👂 Earpiece");
        } else {
            earpieceMode = false;
            if (proximityLock != null && proximityLock.isHeld()) proximityLock.release();
            if (am != null) {
                am.setMode(AudioManager.MODE_NORMAL);
                if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice();
            }
            if (queueIdx >= 0 && !videoActive) startCurrentTrack(curPos);
            showHud("speaker".equals(mode) ? "📢 Phone Speakers" : ("bt".equals(mode) ? "🎧 Bluetooth" : "🎵 Wired"));
        }
    }

    private boolean hasDevice(int... types) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
            for (int t : types) if (d.getType() == t) return true;
        return false;
    }

    private NavFrame tracksFrame(String title, List<LocalLibrary.Track> list) {
        NavFrame nf = new NavFrame(); nf.kind = "menu"; nf.title = title; nf.tracks = list;
        for (int i = 0; i < list.size(); i++)
            nf.items.add(new MenuItem(list.get(i).isVideo ? "🎬" : "🎵", list.get(i).title, "", "track", list.get(i).path, i));
        return nf;
    }

    private void renderNowPlaying() {
        if (queueIdx < 0 || queueIdx >= queue.size()) {
            npState.setText("💿 STOPPED"); npTitle.setText("Nothing Playing"); npArtist.setText(""); npAlbum.setText("");
            npProgress.setProgress(0); npTime.setText("00:00 / 00:00"); npArt.setVisibility(View.GONE);
            return;
        }
        LocalLibrary.Track t = queue.get(queueIdx);
        boolean playing = audioPlayer != null && audioPlayer.isPlaying();
        npState.setText((playing ? "▶ PLAYING" : "❚❚ PAUSED") + (likedPaths.contains(t.path) ? "  ❤️" : ""));
        npTitle.setText(t.title);
        npArtist.setText("🎤 " + t.artist);
        npAlbum.setText("💿 " + t.album);
        int cur = audioPlayer != null ? audioPlayer.getCurrentPosition() : 0;
        int dur = audioPlayer != null ? Math.max(1, audioPlayer.getDuration()) : 1;
        npProgress.setProgress((cur * 1000) / dur);
        npTime.setText(fmtTime(cur / 1000.0) + " / " + fmtTime(dur / 1000.0));
        if (currentArt != null) { npArt.setImageBitmap(currentArt); npArt.setVisibility(View.VISIBLE); }
        else npArt.setVisibility(View.GONE);
    }

    private void updateLockScreen(LocalLibrary.Track t) {
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, t.durationMs);
        if (currentArt != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, currentArt);
        mediaSession.setMetadata(mb.build());
        int st = (audioPlayer != null && audioPlayer.isPlaying()) ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(st, audioPlayer != null ? audioPlayer.getCurrentPosition() : 0, 1f).build());
        try {
            Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "gogear_classic") : new Notification.Builder(this);
            nb.setContentTitle(t.title).setContentText(t.artist).setSmallIcon(android.R.drawable.ic_media_play)
              .setStyle(new Notification.MediaStyle().setMediaSession(mediaSession.getSessionToken()));
            if (currentArt != null) nb.setLargeIcon(currentArt);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(1002, nb.build());
        } catch (Exception ignored) {}
    }

    private static String fmtTime(double sec) {
        int s = Math.max(0, (int) sec);
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    private void startUiTicker() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                boolean playing = (audioPlayer != null && audioPlayer.isPlaying()) || (videoActive && videoView.isPlaying());
                headerStatus.setText((earpieceMode ? "👂" : "") + (playing ? "▶" : "❚❚"));
                if (cur() != null && "now".equals(cur().kind) && !videoActive) renderNowPlaying();
                ui.postDelayed(this, 600);
            }
        }, 400);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopAudio();
        if (proximityLock != null && proximityLock.isHeld()) proximityLock.release();
        if (mediaSession != null) mediaSession.release();
        bg.shutdownNow();
    }
}

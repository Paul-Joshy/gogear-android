package com.gogear.player;

import android.content.Context;
import android.graphics.*;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

public class ClickWheelView extends View {
    public interface Listener {
        void onScroll(int delta);
        void onMenu();
        void onPrev();
        void onNext();
        void onPlayPause();
        void onSelect();
    }

    private Listener listener;
    private final Paint outerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint centerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private double lastAngle = Double.NaN;
    private double accumAngle = 0;
    private boolean scrolled = false;
    private float downX, downY;

    public boolean soundEnabled = true;
    public boolean hapticEnabled = true;
    private AudioTrack clickTrack;

    public ClickWheelView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        applyTheme("#182840", "#2a4a75", "#0d1a2d", "#d8e8ff");
        ringStroke.setStyle(Paint.Style.STROKE);
        ringStroke.setStrokeWidth(4f);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        int samples = 180;
        short[] clickPcm = new short[samples];
        for (int i = 0; i < samples; i++) {
            double env = Math.exp(-i / 28.0);
            double wave = Math.sin(2.0 * Math.PI * 1900.0 * i / 44100.0)
                        + 0.5 * Math.sin(2.0 * Math.PI * 3800.0 * i / 44100.0);
            clickPcm[i] = (short) (wave * env * 14000);
        }
        try {
            clickTrack = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                .setAudioFormat(new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(44100)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setBufferSizeInBytes(clickPcm.length * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build();
            clickTrack.write(clickPcm, 0, clickPcm.length);
        } catch (Exception ignored) {
            clickTrack = null;
        }
    }

    public void applyTheme(String outer, String stroke, String center, String label) {
        outerPaint.setColor(Color.parseColor(outer));
        ringStroke.setColor(Color.parseColor(stroke));
        centerPaint.setColor(Color.parseColor(center));
        labelPaint.setColor(Color.parseColor(label));
        invalidate();
    }

    public void setListener(Listener l) { this.listener = l; }

    private void playClick() {
        if (!soundEnabled || clickTrack == null) return;
        try {
            if (clickTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) clickTrack.stop();
            clickTrack.reloadStaticData();
            clickTrack.play();
        } catch (Exception ignored) {}
    }

    private void tickFeedback(boolean strong) {
        if (hapticEnabled) {
            performHapticFeedback(strong ? HapticFeedbackConstants.VIRTUAL_KEY : HapticFeedbackConstants.CLOCK_TICK);
        }
        playClick();
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float outerR = Math.min(cx, cy) * 0.92f;
        float innerR = outerR * 0.36f;

        c.drawCircle(cx, cy, outerR, outerPaint);
        c.drawCircle(cx, cy, outerR, ringStroke);
        c.drawCircle(cx, cy, innerR, centerPaint);
        c.drawCircle(cx, cy, innerR, ringStroke);

        float labelR = (outerR + innerR) / 2f;
        labelPaint.setTextSize(outerR * 0.12f);
        float offset = (labelPaint.descent() + labelPaint.ascent()) / 2f;

        c.drawText("MENU", cx, cy - labelR - offset, labelPaint);
        c.drawText("▶❚❚", cx, cy + labelR - offset, labelPaint);
        c.drawText("⏮", cx - labelR, cy - offset, labelPaint);
        c.drawText("⏭", cx + labelR, cy - offset, labelPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float outerR = Math.min(cx, cy) * 0.92f;
        float innerR = outerR * 0.36f;
        float dx = e.getX() - cx;
        float dy = e.getY() - cy;
        float dist = (float) Math.hypot(dx, dy);

        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = dx; downY = dy; scrolled = false; accumAngle = 0;
                lastAngle = (dist >= innerR && dist <= outerR) ? Math.atan2(dy, dx) : Double.NaN;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dist >= innerR * 0.8f && dist <= outerR * 1.2f) {
                    double angle = Math.atan2(dy, dx);
                    if (!Double.isNaN(lastAngle)) {
                        double diff = angle - lastAngle;
                        if (diff > Math.PI) diff -= 2 * Math.PI;
                        if (diff < -Math.PI) diff += 2 * Math.PI;
                        accumAngle += diff;
                        double step = Math.toRadians(18);
                        while (Math.abs(accumAngle) >= step) {
                            int dir = accumAngle > 0 ? 1 : -1;
                            accumAngle -= dir * step;
                            scrolled = true;
                            tickFeedback(false);
                            if (listener != null) listener.onScroll(dir);
                        }
                    }
                    lastAngle = angle;
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!scrolled && listener != null) {
                    tickFeedback(true);
                    if (dist < innerR) listener.onSelect();
                    else if (dist <= outerR) {
                        if (Math.abs(downY) > Math.abs(downX)) {
                            if (downY < 0) listener.onMenu();
                            else listener.onPlayPause();
                        } else {
                            if (downX < 0) listener.onPrev();
                            else listener.onNext();
                        }
                    }
                }
                lastAngle = Double.NaN;
                return true;
        }
        return super.onTouchEvent(e);
    }
}

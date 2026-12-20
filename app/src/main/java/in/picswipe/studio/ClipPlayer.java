package in.picswipe.studio;

import android.graphics.*;
import android.media.MediaPlayer;
import android.view.*;
import android.widget.*;

import java.util.Locale;

/** One player per visible card. The thumbnail receives gestures over the video. */
final class ClipPlayer implements TextureView.SurfaceTextureListener {
    final MainActivity a;
    final PhotoView poster;
    final Catalog.Photo clip;
    final TextureView texture;
    final ImageView play, sound;
    final TextView timer;
    final SeekBar seek;
    final Runnable firstFrame;
    MediaPlayer media;
    boolean ready, closed, playing = true, seeking;
    int vw, vh, length, position;

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600
                ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    final Runnable tick =
            new Runnable() {
                public void run() {
                    if (!ready || closed || !a.active) return;
                    try {
                        if (!seeking) {
                            position = media.getCurrentPosition();
                            seek.setProgress(position);
                            time(position);
                        }
                    } catch (RuntimeException ex) {
                        fail();
                        return;
                    }
                    if (playing && !seeking) a.handler.postDelayed(this, 260);
                }
            };

    ClipPlayer(
            MainActivity a,
            Catalog.Photo p,
            FrameLayout card,
            PhotoView poster,
            LinearLayout controls,
            Runnable firstFrame) {
        this.a = a;
        this.poster = poster;
        clip = p;
        this.firstFrame = firstFrame;
        texture = new TextureView(a);
        texture.setOpaque(false);
        poster.video = true;
        texture.setSurfaceTextureListener(this);
        card.addView(texture, 0, new FrameLayout.LayoutParams(Ui.F, Ui.F, Gravity.CENTER));
        LinearLayout bar = a.row();
        play =
                a.iconButton(
                        R.drawable.ic_pause,
                        a.t("Pause", "रोकें"),
                        Ui.WHITE,
                        0,
                        () -> {
                            playing = !playing;
                            sync();
                        });
        sound =
                a.iconButton(
                        R.drawable.ic_mute,
                        a.t("Unmute", "आवाज़ चालू करें"),
                        Ui.WHITE,
                        0,
                        () -> {
                            a.muted = !a.muted;
                            volume();
                        });
        a.put(bar, play, a.d(46), a.d(46));
        seek = new SeekBar(a);
        seek.setContentDescription(a.t("Video position", "वीडियो टाइमलाइन"));
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffb29bff));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(0xffe0d8ff));
        seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff474452));
        seek.setEnabled(false);
        seek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    public void onStartTrackingTouch(SeekBar b) {
                        seeking = true;
                        sync();
                    }

                    public void onProgressChanged(SeekBar b, int value, boolean user) {
                        if (user) {
                            time(value);
                            if (!seeking) jump(value);
                        }
                    }

                    public void onStopTrackingTouch(SeekBar b) {
                        seeking = false;
                        jump(b.getProgress());
                        sync();
                    }
                });
        a.flex(bar, seek);
        length = (int) Math.min(Integer.MAX_VALUE, p.duration);
        timer = a.line("", 12, Ui.LIGHT, true);
        time(0);
        a.put(bar, timer, Ui.W, Ui.F);
        a.put(bar, sound, a.d(46), a.d(46));
        a.margin(controls, bar, Ui.F, a.d(46), 8, 0, 0);
        volume();
    }

    void time(int value) {
        timer.setText(clock(value) + " / " + clock(length));
    }

    void jump(int ms) {
        if (ready)
            try {
                position = ms;
                media.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
            } catch (RuntimeException ex) {
                fail();
            }
    }

    void volume() {
        sound.setImageDrawable(
                a.drawable(a.muted ? R.drawable.ic_mute : R.drawable.ic_sound, Ui.WHITE, 23));
        sound.setContentDescription(
                a.muted ? a.t("Unmute", "आवाज़ चालू करें") : a.t("Mute", "आवाज़ बंद करें"));
        float v = a.muted ? 0f : 1f;
        if (ready)
            try {
                media.setVolume(v, v);
            } catch (RuntimeException ex) {
                fail();
            }
    }

    void sync() {
        a.handler.removeCallbacks(tick);
        if (!ready || closed) return;
        try {
            boolean run = a.active && playing && !seeking;
            if (run && !media.isPlaying()) media.start();
            else if (!run && media.isPlaying()) media.pause();
            play.setImageDrawable(
                    a.drawable(playing ? R.drawable.ic_pause : R.drawable.ic_play, Ui.WHITE, 23));
            play.setContentDescription(playing ? a.t("Pause", "रोकें") : a.t("Play", "चलाएँ"));
            if (a.active && !seeking) a.handler.post(tick);
        } catch (RuntimeException ex) {
            fail();
        }
    }

    void fit() {
        int w = texture.getWidth(), h = texture.getHeight();
        if (w < 1 || h < 1 || vw < 1 || vh < 1) return;
        float s = Math.min(w / (float) vw, h / (float) vh);
        Matrix matrix = new Matrix();
        matrix.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f);
        texture.setTransform(matrix);
    }

    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        if (closed) return;
        release();
        try {
            MediaPlayer m = new MediaPlayer();
            media = m;
            Surface surface = new Surface(st);
            try {
                m.setSurface(surface);
            } finally {
                surface.release();
            }
            m.setOnErrorListener(
                    (mp, what, extra) -> {
                        if (media == mp) fail();
                        return true;
                    });
            m.setOnVideoSizeChangedListener(
                    (mp, x, y) -> {
                        if (media == mp) {
                            vw = x;
                            vh = y;
                            fit();
                        }
                    });
            m.setOnPreparedListener(
                    mp -> {
                        if (media != mp || closed) return;
                        try {
                            ready = true;
                            length = Math.max(1, mp.getDuration());
                            mp.setLooping(true);
                            seek.setMax(length);
                            seek.setEnabled(true);
                            vw = mp.getVideoWidth();
                            vh = mp.getVideoHeight();
                            fit();
                            volume();
                            if (position > 0 || !playing) jump(position);
                            sync();
                        } catch (RuntimeException ex) {
                            fail();
                        }
                    });
            m.setDataSource(a, clip.uri);
            m.prepareAsync();
        } catch (Exception ex) {
            fail();
        }
    }

    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        fit();
    }

    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (!closed && ready && !poster.rendered) {
            poster.rendered = true;
            poster.setAlpha(0);
            // TextureView can signal a frame while its parent is drawing. Defer layout changes.
            a.handler.post(
                    () -> {
                        if (!closed && poster.rendered) firstFrame.run();
                    });
        }
    }

    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        release();
        return true;
    }

    void fail() {
        close();
        timer.setText(a.t("Can\'t play", "चल नहीं सका"));
        if (poster.getDrawable() == null)
            a.toast(
                    a.t(
                            "Video unavailable. Tap Keep to skip.",
                            "वीडियो नहीं खुला। आगे बढ़ने के लिए रखें दबाएँ।"));
        play.setEnabled(false);
        sound.setEnabled(false);
        seek.setEnabled(false);
        a.handler.post(firstFrame);
    }

    void release() {
        a.handler.removeCallbacks(tick);
        ready = false;
        if (media != null) {
            MediaPlayer old = media;
            media = null;
            old.release();
        }
        poster.setAlpha(1);
        poster.rendered = false;
    }

    void close() {
        closed = true;
        release();
    }
}

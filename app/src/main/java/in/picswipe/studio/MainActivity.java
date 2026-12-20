package in.picswipe.studio;

import static android.view.Gravity.*;

import static in.picswipe.studio.Catalog.*;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;

import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Ui {
    static final int ALBUMS = 0, PHOTOS = 1, VIDEOS = 2, BIN = 3, FOLDER = 4;
    static final int SINGLE = 11, GROUP = 12, UNDO = 13, RESTORE = 14, ACCESS = 15;
    static final int LIMIT = 300;
    final ExecutorService io = Executors.newSingleThreadExecutor();
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable changed =
            () -> {
                if (this.active
                        && this.action == 0
                        && this.deck == null
                        && this.restoring == null
                        && canRead()) reload(false);
            };
    final ContentObserver observer =
            new ContentObserver(handler) {
                public void onChange(boolean self) {
                    handler.removeCallbacks(changed);
                    handler.postDelayed(changed, 700);
                }
            };
    int page = ALBUMS, generation, action;
    String folder = "";
    boolean videoMode, managed, muted = true;
    ClipPlayer player;
    boolean batch, oldFirst, active, showTray, hidden, loaded, observing;
    int albumScroll, gridPos, gridTop;
    Catalog catalog = new Catalog();
    Images images;
    Deck<Photo> deck;
    Photo restoring;
    ArrayList<Photo> sent = new ArrayList<>();
    GridView grid;
    ScrollView albumList;
    PhotoView hero;
    AlertDialog dialog;
    String recoverUri = "";
    int recoverTime;
    boolean recoverPlay = true;
    int sizeOrder;
    int sdk = Build.VERSION.SDK_INT;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        images = new Images(this);
        videoMode = prefs.getBoolean("videos", false);
        sizeOrder = prefs.getInt("sizeOrder", 0);
        oldFirst = prefs.getBoolean("old", false);
        if (state != null) {
            videoMode = state.getBoolean("video", videoMode);
            recoverUri = state.getString("recover", "");
            recoverTime = state.getInt("ms", 0);
            recoverPlay = state.getBoolean("play", true);
            gridTop = state.getInt("gt");
            gridPos = state.getInt("gp");
            albumScroll = state.getInt("as");
            page = state.getInt("page", ALBUMS);
            folder = state.getString("folder", "");
        }
        if (sdk >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::goBack);
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        rememberPosition();
        b.putInt("gt", gridTop);
        b.putInt("gp", gridPos);
        b.putInt("as", albumScroll);
        if (deck != null && deck.current() != null && action == 0 && !showTray) {
            b.putString("recover", deck.current().toString());
            if (player != null) {
                b.putInt("ms", player.position);
                b.putBoolean("play", player.playing);
            }
        }
        b.putInt("page", page);
        b.putBoolean("video", videoMode);
        b.putString("folder", folder);
    }

    @Override
    protected void onResume() {
        super.onResume();
        active = true;
        boolean wasBatch = batch;
        refreshMode();
        if (player != null) player.sync();
        if (!canRead()) {
            accessScreen();
            return;
        }
        if (!observing) {
            try {
                getContentResolver()
                        .registerContentObserver(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer);
                getContentResolver()
                        .registerContentObserver(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
                observing = true;
            } catch (Exception ignored) {
            }
        }
        if (action != 0) return;
        if (deck == null && restoring == null) reload(!loaded);
        else if (deck != null && wasBatch != batch && !showTray) review();
        else if (partial()) verifyCurrent();
    }

    @Override
    protected void onPause() {
        active = false;
        if (player != null) player.sync();
        rememberPosition();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopVideo();
        generation++;
        handler.removeCallbacksAndMessages(null);
        if (observing) getContentResolver().unregisterContentObserver(observer);
        if (dialog != null) dialog.dismiss();
        io.shutdownNow();
        images.close();
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= 10) images.clear();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        rememberPosition();
        redraw();
    }

    @Override
    public void onBackPressed() {
        goBack();
    }

    void goBack() {
        if (action != 0 || hero != null && hero.busy && hero.isAttachedToWindow()) return;
        if (hidden) {
            redraw();
            return;
        }
        if (restoring != null) {
            restoring = null;
            reload(true);
            return;
        }
        if (showTray) {
            showTray = false;
            review();
            return;
        }
        if (deck != null) {
            exitReview();
            return;
        }
        if (!canRead()) {
            finish();
            return;
        }
        if (page != ALBUMS) {
            navigate(ALBUMS);
            return;
        }
        finish();
    }

    boolean grant(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    boolean readable(boolean clips) {
        return grant(
                sdk < 33
                        ? Manifest.permission.READ_EXTERNAL_STORAGE
                        : clips
                                ? Manifest.permission.READ_MEDIA_VIDEO
                                : Manifest.permission.READ_MEDIA_IMAGES);
    }

    boolean selectedOnly() {
        return sdk >= 34 && grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }

    boolean canRead() {
        return readable(false) || readable(true) || selectedOnly();
    }

    boolean partial() {
        return !readable(false) || !readable(true);
    }

    void refreshMode() {
        managed = false;
        if (sdk >= 31)
            try {
                managed = MediaStore.canManageMedia(this);
            } catch (RuntimeException ignored) {
            }
        int mode = prefs.getInt("mode", 0);
        batch = mode == 1 || mode == 0 && (!managed || !readable(videoMode));
        if (deck != null && !deck.pending.isEmpty()) batch = true;
    }

    void stopVideo() {
        if (player != null) {
            player.close();
            player = null;
        }
    }

    @Override
    LinearLayout screen(boolean night) {
        stopVideo();
        return super.screen(night);
    }

    @Override
    String amount(int n) {
        return num(n)
                + (page == BIN
                        ? t(n == 1 ? " item" : " items", " फ़ाइलें")
                        : videoMode
                                ? t(n == 1 ? " video" : " videos", " वीडियो")
                                : t(n == 1 ? " photo" : " photos", " फ़ोटो"));
    }

    String allTitle() {
        return videoMode ? t("All videos", "सभी वीडियो") : t("All photos", "सभी फ़ोटो");
    }

    void openManage() {
        if (sdk < 31) return;
        dialog =
                new AlertDialog.Builder(this)
                        .setTitle("Quick Trash")
                        .setMessage(
                                t(
                                        "Allow media management for PicSwipe 3 to skip repeated"
                                            + " prompts. Android grants broad rights to change or"
                                            + " delete media. This app only moves files to or from"
                                            + " Android Trash. Swipe left to trash immediately. You"
                                            + " can undo a swipe or turn access off in Settings.",
                                        "बार-बार Allow से बचने के लिए PicSwipe 3 में मीडिया"
                                            + " मैनेजमेंट चालू करें। इससे ऐप को मीडिया बदलने और"
                                            + " हटाने की अनुमति मिलती है। यह ऐप सिर्फ़ Android"
                                            + " ट्रैश में भेजता है और वहाँ से वापस लाता है। बाएँ"
                                            + " स्वाइप करते ही फ़ाइल ट्रैश में जाएगी। आप Undo कर"
                                            + " सकते हैं। यह अनुमति सेटिंग्स से बंद कर सकते हैं।"))
                        .setPositiveButton(
                                t("Open settings", "सेटिंग्स खोलें"),
                                (d, i) -> {
                                    prefs.edit().putInt("mode", 0).apply();
                                    try {
                                        startActivity(
                                                new Intent(
                                                        Settings.ACTION_REQUEST_MANAGE_MEDIA,
                                                        Uri.parse("package:" + getPackageName())));
                                    } catch (Exception e) {
                                        try {
                                            startActivity(
                                                    new Intent(
                                                            Settings.ACTION_REQUEST_MANAGE_MEDIA));
                                        } catch (Exception ignored) {
                                            toast(
                                                    t(
                                                            "Use Batch mode or check Special app"
                                                                    + " access in Settings.",
                                                            "बैच मोड चुनें या सेटिंग्स में Special"
                                                                    + " app access देखें।"));
                                        }
                                    }
                                })
                        .setNegativeButton(
                                t("Use batch", "बैच मोड"),
                                (d, i) -> {
                                    prefs.edit().putInt("mode", 1).apply();
                                    refreshMode();
                                    redraw();
                                })
                        .show();
    }

    void request() {
        prefs.edit().putBoolean("asked", true).apply();
        String[] names =
                sdk >= 34
                        ? new String[] {
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VIDEO,
                            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                        }
                        : sdk == 33
                                ? new String[] {
                                    Manifest.permission.READ_MEDIA_IMAGES,
                                    Manifest.permission.READ_MEDIA_VIDEO
                                }
                                : new String[] {Manifest.permission.READ_EXTERNAL_STORAGE};
        requestPermissions(names, ACCESS);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code == ACCESS) {
            refreshMode();
            if (canRead()) reload(true);
            else accessScreen();
        }
    }

    void appSettings() {
        try {
            startActivity(
                    new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())));
        } catch (Exception ex) {
            toast(t("Open app permissions in Settings", "सेटिंग्स में ऐप की अनुमतियाँ खोलें"));
        }
    }

    void rememberPosition() {
        if (albumList != null && albumList.isAttachedToWindow())
            albumScroll = albumList.getScrollY();
        if (grid != null && grid.isAttachedToWindow() && grid.getChildCount() > 0) {
            gridPos = grid.getFirstVisiblePosition();
            gridTop = grid.getChildAt(0).getTop();
        }
    }

    void navigate(int to) {
        rememberPosition();
        gridPos = gridTop = 0;
        grid = null;
        albumList = null;
        boolean next = to == VIDEOS || to != PHOTOS && videoMode;
        boolean load = page == BIN || to == BIN || !loaded || next != videoMode;
        if (next != videoMode) {
            videoMode = next;
            albumScroll = 0;
            prefs.edit().putBoolean("videos", next).apply();
        }
        refreshMode();
        page = to;
        if (to != FOLDER) folder = "";
        if (load) reload(true);
        else {
            generation++;
            redraw();
        }
    }

    void reload(boolean spinner) {
        if (!canRead()) {
            accessScreen();
            return;
        }
        final int id = ++generation;
        final boolean bin = page == BIN,
                clips = videoMode,
                rp = readable(false) || selectedOnly(),
                rv = readable(true) || selectedOnly();
        rememberPosition();
        if (spinner) {
            loaded = false;
            loading(screen(false));
        }
        io.execute(
                () -> {
                    try {
                        Catalog c = Catalog.read(getContentResolver(), bin, clips, rp, rv);
                        handler.post(
                                () -> {
                                    if (isDestroyed()
                                            || generation != id
                                            || deck != null
                                            || restoring != null) return;
                                    if (!canRead()) {
                                        accessScreen();
                                        return;
                                    }
                                    rememberPosition();
                                    catalog = c;
                                    loaded = true;
                                    if (page == FOLDER && !c.byKey.containsKey(folder)) {
                                        page = ALBUMS;
                                        folder = "";
                                    }
                                    if (!recoverUri.isEmpty() && page != BIN) {
                                        String wanted = recoverUri;
                                        recoverUri = "";
                                        List<Photo> data =
                                                ordered(
                                                        page == FOLDER
                                                                ? c.byKey.get(folder).photos
                                                                : c.all);
                                        for (int i = 0; i < data.size(); i++)
                                            if (wanted.equals(data.get(i).toString())) {
                                                openDeck(data, i);
                                                if (player != null) {
                                                    player.position = recoverTime;
                                                    player.playing = recoverPlay;
                                                }
                                                return;
                                            }
                                    }
                                    redraw();
                                });
                    } catch (Exception ex) {
                        handler.post(
                                () -> {
                                    if (id != generation || isDestroyed()) return;
                                    if (!canRead()) {
                                        accessScreen();
                                        return;
                                    }
                                    loaded = false;
                                    LinearLayout l = screen(false);
                                    empty(
                                            l,
                                            R.drawable.ic_info,
                                            t("Couldn't open files", "फ़ाइलें नहीं खुल सकीं"),
                                            t(
                                                    "Check media access in Android settings, then"
                                                            + " try again.",
                                                    "Android सेटिंग्स में मीडिया की अनुमति जाँचें"
                                                            + " और दोबारा कोशिश करें।"));
                                    margin(
                                            l,
                                            pill(
                                                    t("Try again", "दोबारा कोशिश करें"),
                                                    0,
                                                    WHITE,
                                                    PURPLE,
                                                    () -> reload(true)),
                                            F,
                                            d(52),
                                            22,
                                            8,
                                            12);
                                    nav(l);
                                });
                    }
                });
    }

    void verifyCurrent() {
        if (showTray || (deck != null && deck.current() == null)) return;
        Photo p = restoring != null ? restoring : deck.current();
        final int id = generation;
        io.execute(
                () -> {
                    try (android.os.ParcelFileDescriptor fd =
                            getContentResolver().openFileDescriptor(p.uri, "r")) {
                        if (fd == null) throw new IllegalStateException();
                    } catch (Exception ignored) {
                        handler.post(
                                () -> {
                                    if (id != generation || action != 0 || isDestroyed()) return;
                                    if (p == restoring || (deck != null && p == deck.current())) {
                                        deck = null;
                                        restoring = null;
                                        showTray = false;
                                        hidden = false;
                                        images.clear();
                                        reload(true);
                                    }
                                });
                    }
                });
    }

    void redraw() {
        hidden = false;
        hero = null;
        if (!canRead()) {
            accessScreen();
            return;
        }
        if (restoring != null) {
            restoreScreen();
            return;
        }
        if (deck != null) {
            if (showTray) tray();
            else review();
            return;
        }
        if (!loaded) {
            loading(screen(false));
            return;
        }
        grid = null;
        albumList = null;
        if (page == ALBUMS) albums();
        else photoGrid();
    }

    TextView language() {
        TextView b =
                pill(
                        t("हिंदी", "EN"),
                        0,
                        PURPLE,
                        LILAC,
                        () -> {
                            rememberPosition();
                            hindi = !hindi;
                            prefs.edit().putBoolean("hi", hindi).apply();
                            redraw();
                        });
        b.setTextSize(14);
        b.setContentDescription(t("Switch to Hindi", "Switch to English"));
        return b;
    }

    void accessScreen() {
        generation++;
        catalog = new Catalog();
        loaded = false;
        deck = null;
        restoring = null;
        hidden = showTray = false;
        images.clear();
        LinearLayout l = screen(false), top = row();
        spring(top);
        put(top, language(), W, d(40));
        margin(l, top, F, d(56), 20, 6, 0);
        LinearLayout body = col();
        body.setGravity(CENTER);
        pad(body, 25, 16);
        scroll(l, body);
        put(body, logo(25), d(86), d(86));
        gap(body, 14);
        put(body, center("PicSwipe", 33, INK, true), F, W);
        gap(body, 12);
        put(
                body,
                center(
                        t("Swipe through photos & videos", "स्वाइप करके फ़ोटो और वीडियो छाँटें"),
                        20,
                        INK,
                        true),
                F,
                W);
        gap(body, 24);
        LinearLayout demo = row();
        TextView left = pill(t("←  Trash", "←  ट्रैश"), 0, RED, 0xffffe5eb, null);
        TextView right = pill(t("Keep  →", "रखें  →"), 0, GREEN, 0xffcef6e5, null);
        flex(demo, left);
        gap(demo, 12);
        flex(demo, right);
        put(body, demo, F, d(53));
        gap(body, 22);
        TextView why =
                center(
                        t(
                                "Allow access to see your albums. Your files stay on this phone.",
                                "एल्बम देखने के लिए फ़ोटो और वीडियो की अनुमति दें। आपकी फ़ाइलें इसी"
                                        + " फ़ोन पर रहेंगी।"),
                        16,
                        DIM,
                        false);
        why.setLineSpacing(d(4), 1);
        put(body, why, F, W);
        gap(body, 22);
        put(
                body,
                pill(
                        t("Allow photos & videos", "फ़ोटो और वीडियो की अनुमति दें"),
                        R.drawable.ic_photos,
                        WHITE,
                        PURPLE,
                        this::request),
                F,
                d(54));
        if (prefs.getBoolean("asked", false)) {
            gap(body, 8);
            put(
                    body,
                    pill(t("Open settings", "सेटिंग्स खोलें"), 0, PURPLE, LILAC, this::appSettings),
                    F,
                    d(48));
        }
        gap(body, 10);
        put(
                body,
                pill(
                        t("Documents", "दस्तावेज़ देखें"),
                        R.drawable.ic_docs,
                        PURPLE,
                        LILAC,
                        this::docs),
                F,
                d(48));
        gap(body, 16);
        TextView privacy =
                center(t("On device  •  No uploads", "ऑफ़लाइन  •  कोई अपलोड नहीं"), 13, DIM, false);
        put(body, privacy, F, W);
    }

    void limited(LinearLayout l) {
        if (!partial()) return;
        TextView v =
                pill(
                        t("Manage photo & video access", "फ़ोटो और वीडियो की अनुमति बदलें"),
                        R.drawable.ic_lock,
                        PURPLE,
                        LILAC,
                        this::request);
        v.setTextSize(14);
        margin(l, v, F, d(45), 16, 1, 9);
    }

    void docs() {
        startActivity(new Intent(this, Documents.class));
    }

    void shrink() {
        startActivity(new Intent(this, Compress.class));
    }

    void shrinkButton(LinearLayout l) {
        TextView b =
                pill(
                        t("Compress videos", "वीडियो का साइज़ घटाएँ"),
                        R.drawable.ic_shrink,
                        WHITE,
                        PURPLE,
                        this::shrink);
        margin(l, b, F, d(46), 16, 0, 10);
    }

    void nav(LinearLayout p) {
        View line = new View(this);
        line.setBackgroundColor(LINE);
        put(p, line, F, d(1));
        LinearLayout bar = row();
        bar.setBackgroundColor(WHITE);
        pad(bar, 8, 4);
        int[] icons = {
            R.drawable.ic_albums,
            R.drawable.ic_photos,
            R.drawable.ic_video,
            R.drawable.ic_trash,
            R.drawable.ic_docs
        };
        String[] names = {
            t("Albums", "एल्बम"),
            t("Photos", "फ़ोटो"),
            t("Videos", "वीडियो"),
            t("Trash", "ट्रैश"),
            t("Docs", "फ़ाइलें")
        };
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            boolean selected = page == i;
            int color = selected ? PURPLE : DIM;
            LinearLayout cell = col();
            cell.setGravity(CENTER);
            ImageView v = icon(icons[i], color, 23);
            if (selected) v.setBackground(round(LILAC, 17));
            pad(v, 0, 5);
            put(cell, v, d(60), d(33));
            gap(cell, 3);
            put(cell, center(names[i], 13, color, selected), F, W);
            cell.setSelected(selected);
            click(
                    cell,
                    () -> {
                        if (idx == 4) docs();
                        else if (page != idx) navigate(idx);
                    });
            flex(bar, cell);
        }
        put(p, bar, F, d(height() < 500 ? 62 : 74));
    }

    void settings() {
        if (action != 0 || hero != null && hero.busy) return;
        boolean quick = managed && readable(videoMode);
        String[] options =
                quick
                        ? new String[] {
                            t("Quick Trash · instant", "Quick Trash · तुरंत"),
                            t("Batch · review first", "बैच · पहले जाँचें")
                        }
                        : new String[] {
                            t("Batch · one approval", "बैच · एक बार अनुमति"),
                            t("Ask for every item", "हर बार अनुमति पूछें")
                        };
        AlertDialog.Builder b =
                new AlertDialog.Builder(this)
                        .setTitle(t("Swipe left", "बाएँ स्वाइप पर"))
                        .setSingleChoiceItems(
                                options,
                                quick ? (batch ? 1 : 0) : (batch ? 0 : 1),
                                (dlg, i) -> {
                                    dlg.dismiss();
                                    int mode = quick ? i : i + 1;
                                    if (deck != null && !deck.pending.isEmpty() && mode != 1) {
                                        tray();
                                        return;
                                    }
                                    prefs.edit().putInt("mode", mode).apply();
                                    refreshMode();
                                    rememberPosition();
                                    redraw();
                                })
                        .setPositiveButton(t("Done", "ठीक है"), null)
                        .setNeutralButton(t("Help", "मदद"), (a, i) -> help());
        if (!managed && sdk >= 31) b.setNegativeButton("Quick Trash", (a, i) -> openManage());
        else if (!readable(videoMode))
            b.setNegativeButton(t("Access", "अनुमति"), (a, i) -> appSettings());
        dialog = b.show();
    }

    void help() {
        dialog =
                new AlertDialog.Builder(this)
                        .setTitle("PicSwipe 3")
                        .setMessage(
                                t(
                                        "Swipe right to keep. With Quick Trash, left moves a file"
                                            + " to Android Trash immediately. Batch mode marks"
                                            + " items for one review. Tap the count to confirm. The"
                                            + " middle arrow undoes your last choice.\n\n"
                                            + "Tap to hide controls. Double tap or pinch photos to"
                                            + " zoom. Videos start muted. Drag the timeline to"
                                            + " seek.\n\n"
                                            + "Android Trash expires. Your gallery or cloud"
                                            + " provider may have its own bin.",
                                        "दाएँ स्वाइप से फ़ाइल रहेगी। Quick Trash में बाएँ स्वाइप से"
                                            + " फ़ाइल Android ट्रैश में जाएगी। बैच मोड में ऊपर चुनी"
                                            + " हुई संख्या पर टैप करके एक साथ पुष्टि करें। बीच का"
                                            + " तीर पिछला फ़ैसला बदलता है।\n\n"
                                            + "टैप करके बटन छिपाएँ। फ़ोटो पर दो बार टैप या पिंच"
                                            + " करके ज़ूम करें। वीडियो शुरू में म्यूट रहते हैं।"
                                            + " टाइमलाइन से आगे-पीछे जाएँ।\n\n"
                                            + "ट्रैश की अवधि के बाद फ़ाइल अपने आप हट सकती है। गैलरी"
                                            + " या क्लाउड का ट्रैश अलग हो सकता है।"))
                        .setPositiveButton(t("Got it", "ठीक है"), null)
                        .show();
    }

    void filters(LinearLayout l) {
        LinearLayout row = row();
        row.setBackground(round(0xffefedf7, 18));
        pad(row, 4, 4);
        for (int i = 0; i < 2; i++) {
            boolean clip = i == 1, on = clip == videoMode;
            TextView bt =
                    pill(
                            clip ? t("Videos", "वीडियो") : t("Photos", "फ़ोटो"),
                            clip ? R.drawable.ic_video : R.drawable.ic_photos,
                            on ? PURPLE : DIM,
                            on ? WHITE : 0,
                            () -> {
                                if (on) return;
                                videoMode = clip;
                                prefs.edit().putBoolean("videos", clip).apply();
                                albumScroll = 0;
                                albumList = null;
                                refreshMode();
                                reload(true);
                            });
            bt.setSelected(on);
            flex(row, bt);
        }
        margin(l, row, F, d(50), 18, 2, 10);
    }

    String cursorKey() {
        return "resume:"
                + (videoMode ? sizeOrder : 0)
                + ":"
                + videoMode
                + ":"
                + (page == FOLDER ? folder : "all")
                + ":"
                + oldFirst;
    }

    int resumeAt(List<Photo> source) {
        String uri = prefs.getString(cursorKey(), "");
        if (!uri.isEmpty())
            for (int i = 0; i < source.size(); i++)
                if (source.get(i).toString().equals(uri)) return i;
        return 0;
    }

    List<Photo> ordered(List<Photo> raw) {
        if (videoMode && sizeOrder != 0) {
            ArrayList<Photo> sorted = new ArrayList<>(raw);
            sorted.sort(
                    (a, b) ->
                            sizeOrder == 1
                                    ? Long.compare(b.bytes, a.bytes)
                                    : Long.compare(a.bytes, b.bytes));
            return sorted;
        }
        if (!oldFirst) return raw;
        ArrayList<Photo> l = new ArrayList<>(raw);
        Collections.reverse(l);
        return l;
    }

    void albums() {
        LinearLayout l = screen(false);
        LinearLayout top = row();
        put(top, logo(13), d(40), d(40));
        gap(top, 10);
        flex(top, line("PicSwipe 3", 23, INK, true));
        put(top, language(), W, d(39));
        gap(top, 6);
        put(
                top,
                iconButton(
                        R.drawable.ic_tune,
                        t("Swipe settings", "स्वाइप सेटिंग्स"),
                        INK,
                        0,
                        this::settings),
                d(46),
                d(46));
        margin(l, top, F, d(64), 18, 3, 1);
        filters(l);
        if (videoMode) shrinkButton(l);
        limited(l);
        if (catalog.all.isEmpty()) {
            empty(
                    l,
                    R.drawable.ic_photos,
                    videoMode
                            ? t("No videos yet", "अभी कोई वीडियो नहीं")
                            : t("No photos yet", "अभी कोई फ़ोटो नहीं"),
                    t(
                            "Check access or add files to this album.",
                            "मीडिया की अनुमति जाँचें या इस एल्बम में फ़ाइलें जोड़ें।"));
            nav(l);
            return;
        }
        LinearLayout body = col();
        pad(body, 18, 5);
        albumList = scroll(l, body);
        List<Photo> source = ordered(catalog.all);
        final int start = resumeAt(source);
        FrameLayout feature = new FrameLayout(this);
        GradientDrawable gradient =
                new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[] {0xff5131ce, 0xff7850ef, 0xff9678ff});
        gradient.setCornerRadius(d(24));
        feature.setBackground(gradient);
        feature.setClipToOutline(true);
        int cardW = Math.min(104, Math.max(75, width() / 4));
        int cardH = cardW + 10;
        for (int i = Math.min(2, source.size() - 1); i >= 0; i--) {
            FrameLayout card = new FrameLayout(this);
            card.setBackground(round(i == 0 ? WHITE : 0xffe9dfff, 15));
            pad(card, 4, 4);
            ImageView thumb = thumb(11);
            frame(card, thumb, F, F, CENTER);
            images.bind(thumb, source.get((start + i) % source.size()), 360, null);
            FrameLayout.LayoutParams cp =
                    new FrameLayout.LayoutParams(d(cardW), d(cardH), END | CENTER_VERTICAL);
            cp.rightMargin = d(24 - i * 7);
            cp.topMargin = d(i * 4);
            card.setRotation(i == 0 ? -8 : i == 1 ? 6 : 19);
            card.setElevation(d(5 - i));
            feature.addView(card, cp);
        }
        LinearLayout copy = col();
        copy.setGravity(CENTER_VERTICAL);
        put(copy, line(allTitle(), 23, WHITE, true), F, W);
        gap(copy, 4);
        put(copy, line(amount(source.size()), 14, 0xffe4defe, false), F, W);
        gap(copy, 17);
        TextView startButton =
                pill(
                        start > 0
                                ? t("Continue", "आगे बढ़ें")
                                : t("Start sorting", "छाँटना शुरू करें"),
                        0,
                        0xff4c28b9,
                        WHITE,
                        null);
        startButton.setCompoundDrawablesRelative(
                null, null, drawable(R.drawable.ic_arrow, 0xff4c28b9, 17), null);
        startButton.setCompoundDrawablePadding(d(6));
        startButton.setTextSize(14);
        pad(startButton, 12, 0);
        put(copy, startButton, W, d(43));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(F, F);
        lp.leftMargin = d(19);
        lp.rightMargin = d(cardW + 41);
        feature.addView(copy, lp);
        click(feature, () -> openDeck(source, start));
        put(body, feature, F, d(154));
        gap(body, 12);
        LinearLayout tools = row();
        TextView documents =
                pill(t("Documents", "दस्तावेज़"), R.drawable.ic_docs, PURPLE, LILAC, this::docs);
        pad(documents, 8, 0);
        flex(tools, documents);
        gap(tools, 9);
        TextView reduce =
                pill(
                        t("Compress", "वीडियो घटाएँ"),
                        R.drawable.ic_shrink,
                        GREEN,
                        0xffd2f5e9,
                        this::shrink);
        pad(reduce, 8, 0);
        flex(tools, reduce);
        put(body, tools, F, d(50));
        if (sdk >= 31 && !managed && prefs.getInt("mode", 0) == 0 && readable(videoMode)) {
            gap(body, 12);
            LinearLayout banner = row();
            banner.setBackground(round(LILAC, 18));
            pad(banner, 14, 10);
            LinearLayout words = col();
            words.setGravity(CENTER_VERTICAL);
            put(
                    words,
                    line(t("Enable Quick Trash", "Quick Trash चालू करें"), 16, PURPLE, true),
                    F,
                    W);
            put(
                    words,
                    text(
                            t("Skip the Allow prompt on every swipe", "हर स्वाइप पर Allow से बचें"),
                            13,
                            DIM,
                            false),
                    F,
                    W);
            flex(banner, words);
            put(banner, icon(R.drawable.ic_next, PURPLE, 22), d(25), d(36));
            click(banner, this::openManage);
            put(body, banner, F, d(76));
        }

        int columns = width() >= 780 ? 4 : width() > 540 ? 3 : 2;
        int imageH =
                Math.max(104, Math.min(193, (width() - 40 - 12 * (columns - 1)) / columns * 4 / 5));
        for (int group = 0; group < 2; group++) {
            ArrayList<Album> list = new ArrayList<>();
            for (Album a : catalog.albums) if ((a.rank() < 2) == (group == 0)) list.add(a);
            if (list.isEmpty()) continue;
            gap(body, 20);
            LinearLayout label = row();
            flex(
                    label,
                    line(
                            group == 0 ? t("Albums", "एल्बम") : t("Other albums", "अन्य एल्बम"),
                            21,
                            INK,
                            true));
            put(label, line(num(list.size()), 14, DIM, true), W, F);
            put(body, label, F, d(32));
            gap(body, 11);
            for (int j = 0; j < list.size(); j += columns) {
                LinearLayout cards = row();
                for (int k = 0; k < columns; k++) {
                    if (k > 0) gap(cards, 13);
                    if (j + k >= list.size()) {
                        spring(cards);
                        continue;
                    }
                    Album a = list.get(j + k);
                    LinearLayout tile = col();
                    ImageView cover = thumb(17);
                    put(tile, cover, F, d(imageH));
                    bindCover(cover, a.photos.get(0));
                    gap(tile, 7);
                    TextView name = line(a.label, 16, INK, true);
                    put(tile, name, F, d(24));
                    put(tile, line(amount(a.photos.size()), 13, DIM, false), F, d(20));
                    click(
                            tile,
                            () -> {
                                folder = a.key;
                                navigate(FOLDER);
                            });
                    flex(cards, tile);
                }
                put(body, cards, F, d(imageH + 56));
                if (j + columns < list.size()) gap(body, 15);
            }
        }
        gap(body, 20);
        nav(l);
        ScrollView sc = albumList;
        int saved = albumScroll;
        sc.post(() -> sc.scrollTo(0, saved));
    }

    void bindCover(ImageView v, Photo p) {
        v.getViewTreeObserver()
                .addOnPreDrawListener(
                        new ViewTreeObserver.OnPreDrawListener() {
                            public boolean onPreDraw() {
                                if (v.getGlobalVisibleRect(new Rect())) {
                                    v.getViewTreeObserver().removeOnPreDrawListener(this);
                                    images.bind(v, p, 540, () -> placeholder(v));
                                }
                                return true;
                            }
                        });
    }

    ImageView thumb(int radius) {
        ImageView i = new ImageView(this);
        i.setScaleType(ImageView.ScaleType.CENTER_CROP);
        i.setBackground(round(0xffe8e6f2, radius));
        i.setClipToOutline(true);
        return i;
    }

    void placeholder(ImageView v) {
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        v.setImageDrawable(drawable(R.drawable.ic_photos, DIM, 24));
    }

    void photoGrid() {
        LinearLayout l = screen(false);
        boolean bin = page == BIN;
        Album a = page == FOLDER ? catalog.byKey.get(folder) : null;
        List<Photo> data = bin ? catalog.all : ordered(a == null ? catalog.all : a.photos);
        LinearLayout top = row();
        if (a != null)
            put(
                    top,
                    iconButton(R.drawable.ic_back, t("Back", "पीछे"), INK, 0, this::goBack),
                    d(46),
                    d(46));
        else gap(top, 10);
        LinearLayout title = col();
        title.setGravity(CENTER_VERTICAL);
        put(
                title,
                line(
                        bin
                                ? t("Recently deleted", "हाल में हटाई गईं")
                                : a != null ? a.label : allTitle(),
                        22,
                        INK,
                        true),
                F,
                W);
        String order =
                bin
                        ? ""
                        : oldFirst
                                ? t("  ·  Oldest first", "  ·  पुरानी पहले")
                                : t("  ·  Newest first", "  ·  नई पहले");
        if (videoMode && !bin && sizeOrder != 0)
            order =
                    sizeOrder == 1
                            ? t(" · Largest first", " · बड़े पहले")
                            : t(" · Smallest first", " · छोटे पहले");
        put(title, line(amount(data.size()) + order, 13, DIM, false), F, W);
        flex(top, title);
        if (!bin)
            put(
                    top,
                    iconButton(
                            R.drawable.ic_sort,
                            t("Change date order", "क्रम बदलें"),
                            INK,
                            0,
                            () -> {
                                if (videoMode) {
                                    new AlertDialog.Builder(this)
                                            .setTitle(t("Sort videos", "वीडियो का क्रम"))
                                            .setItems(
                                                    new String[] {
                                                        t("Largest first", "बड़े पहले"),
                                                        t("Smallest first", "छोटे पहले"),
                                                        t("Newest first", "नए पहले"),
                                                        t("Oldest first", "पुराने पहले")
                                                    },
                                                    (dlg, k) -> {
                                                        sizeOrder = k < 2 ? k + 1 : 0;
                                                        oldFirst = k == 3;
                                                        prefs.edit()
                                                                .putInt("sizeOrder", sizeOrder)
                                                                .putBoolean("old", oldFirst)
                                                                .apply();
                                                        gridPos = gridTop = 0;
                                                        redraw();
                                                    })
                                            .show();
                                    return;
                                }
                                oldFirst = !oldFirst;
                                prefs.edit().putBoolean("old", oldFirst).apply();
                                gridPos = gridTop = 0;
                                redraw();
                            }),
                    d(46),
                    d(46));
        put(
                top,
                iconButton(
                        bin ? R.drawable.ic_info : R.drawable.ic_tune,
                        t("Options", "विकल्प"),
                        INK,
                        0,
                        bin ? this::help : this::settings),
                d(46),
                d(46));
        margin(l, top, F, d(70), 8, 3, 3);
        limited(l);
        if (videoMode && !bin) shrinkButton(l);
        if (data.isEmpty()) {
            if (bin)
                empty(
                        l,
                        R.drawable.ic_trash,
                        t("Trash is empty", "ट्रैश खाली है"),
                        t(
                                "Only Android Trash items you can access appear here. Your phone"
                                        + " gallery may have a separate bin.",
                                "यहाँ वही फ़ाइलें दिखती हैं जो Android ट्रैश से उपलब्ध हैं। फ़ोन की"
                                        + " गैलरी का ट्रैश अलग हो सकता है।"));
            else
                empty(
                        l,
                        R.drawable.ic_photos,
                        videoMode
                                ? t("No videos", "कोई वीडियो नहीं")
                                : t("No photos", "कोई फ़ोटो नहीं"),
                        t("Try another album.", "दूसरा एल्बम देखें।"));
        } else {
            if (bin) {
                TextView hint =
                        text(
                                t(
                                        "Tap a file to restore it before Android removes it"
                                                + " automatically.",
                                        "फ़ाइल वापस लाने के लिए उस पर टैप करें। समय पूरा होने पर"
                                                + " Android इसे हटा देगा।"),
                                14,
                                DIM,
                                false);
                margin(l, hint, F, W, 18, 0, 14);
            }
            grid = makeGrid(l, data, false);
            grid.setOnItemClickListener(
                    (parent, v, pos, id) -> {
                        rememberPosition();
                        if (bin) {
                            generation++;
                            restoring = data.get(pos);
                            restoreScreen();
                        } else openDeck(data, pos);
                    });
            grid.setSelectionFromTop(gridPos, gridTop);
            if (!bin) {
                int start = resumeAt(data);
                TextView sort =
                        pill(
                                start > 0
                                        ? t("Continue sorting", "आगे छाँटें")
                                        : t("Start sorting", "छाँटना शुरू करें"),
                                R.drawable.ic_arrow,
                                WHITE,
                                PURPLE,
                                () -> openDeck(data, start));
                margin(l, sort, F, d(49), 16, 9, 9);
            }
        }
        if (a == null) nav(l);
    }

    GridView makeGrid(LinearLayout l, List<Photo> photos, boolean tray) {
        int cols = Math.max(3, Math.min(8, width() / 116));
        GridView v = new GridView(this);
        v.setNumColumns(cols);
        v.setHorizontalSpacing(d(3));
        v.setVerticalSpacing(d(3));
        v.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        v.setPadding(d(4), 0, d(4), 0);
        v.setFastScrollEnabled(photos.size() > 120);
        v.setAdapter(
                new BaseAdapter() {
                    public int getCount() {
                        return photos.size();
                    }

                    public Photo getItem(int i) {
                        return photos.get(i);
                    }

                    public long getItemId(int i) {
                        return i;
                    }

                    public View getView(int pos, View old, ViewGroup parent) {
                        FrameLayout cell = (FrameLayout) old;
                        if (cell == null) {
                            // GridView can ask for the first cell before it has a width.
                            // Measure each tile from the column width supplied by GridView.
                            cell =
                                    new FrameLayout(MainActivity.this) {
                                        @Override
                                        protected void onMeasure(int widthSpec, int heightSpec) {
                                            int edge =
                                                    MeasureSpec.makeMeasureSpec(
                                                            MeasureSpec.getSize(widthSpec),
                                                            MeasureSpec.EXACTLY);
                                            super.onMeasure(edge, edge);
                                        }
                                    };
                            cell.setLayoutParams(new AbsListView.LayoutParams(F, W));
                            frame(cell, thumb(5), F, F, CENTER);
                            TextView duration = line("", 12, WHITE, true);
                            duration.setBackground(round(0xba12131b, 6));
                            pad(duration, 5, 2);
                            FrameLayout.LayoutParams badge =
                                    new FrameLayout.LayoutParams(W, W, END | BOTTOM);
                            badge.setMargins(0, 0, d(5), d(5));
                            cell.addView(duration, badge);
                            if (tray) {
                                ImageView tick = icon(R.drawable.ic_close, WHITE, 16);
                                pad(tick, 5, 5);
                                tick.setBackground(round(0xb9000000, 14));
                                frame(cell, tick, d(27), d(27), END | TOP);
                            }
                        }
                        Photo p = getItem(pos);
                        TextView duration = (TextView) cell.getChildAt(1);
                        duration.setVisibility(p.video ? View.VISIBLE : View.GONE);
                        if (p.video)
                            duration.setText(
                                    (sizeOrder != 0 ? bytes(p.bytes) + " · " : "▶  ")
                                            + ClipPlayer.clock(p.duration));
                        ImageView im = (ImageView) cell.getChildAt(0);
                        im.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        images.bind(im, p, 360, () -> placeholder(im));
                        cell.setContentDescription(
                                (tray ? t("Unmark ", "चयन हटाएँ ") : "") + p.name);
                        return cell;
                    }
                });
        flex(l, v);
        return v;
    }

    void openDeck(List<Photo> data, int pos) {
        if (data.isEmpty()) return;
        rememberPosition();
        generation++;
        refreshMode();
        deck = new Deck<>(data, pos);
        showTray = false;
        hidden = false;
        review();
    }

    void rememberNext() {
        if (deck == null) return;
        Photo current = deck.pending.isEmpty() ? deck.current() : deck.pending.iterator().next();
        prefs.edit().putString(cursorKey(), current == null ? "" : current.toString()).apply();
    }

    void exitReview() {
        if (deck != null && !deck.pending.isEmpty()) {
            dialog =
                    new AlertDialog.Builder(this)
                            .setTitle(t("Review your selection?", "चुनी फ़ाइलें देखें?"))
                            .setMessage(
                                    t(
                                            "Leaving now will clear your unconfirmed selection."
                                                    + " These files will stay on your phone.",
                                            "अभी बाहर जाने पर चयन हट जाएगा। जिन फ़ाइलों की पुष्टि"
                                                    + " नहीं हुई है, वे फ़ोन पर रहेंगी।"))
                            .setPositiveButton(
                                    t("Review", "चयन देखें"),
                                    (a, b) -> {
                                        showTray = true;
                                        tray();
                                    })
                            .setNegativeButton(
                                    t("Clear and exit", "चयन हटाकर निकलें"), (a, b) -> leave())
                            .setNeutralButton(t("Cancel", "रद्द करें"), null)
                            .show();
            return;
        }
        leave();
    }

    void leave() {
        if (deck != null) deck.pending.clear();
        rememberNext();
        deck = null;
        refreshMode();
        showTray = false;
        hidden = false;
        hero = null;
        reload(true);
    }

    void progress(LinearLayout l) {
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(Math.max(1, deck.items.size()));
        p.setProgress(deck.index);
        p.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffac97ff));
        p.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff353342));
        margin(l, p, F, d(6), 18, 1, 3);
    }

    void review() {
        if (deck == null) return;
        showTray = false;
        hidden = false;
        if (deck.current() == null) {
            summary();
            return;
        }
        Photo p = deck.current();
        LinearLayout l = screen(true);
        boolean low = height() < 515;
        LinearLayout header = row();
        put(
                header,
                iconButton(R.drawable.ic_back, t("Back", "पीछे"), WHITE, 0, this::goBack),
                d(46),
                d(46));
        LinearLayout title = col();
        title.setGravity(CENTER_VERTICAL);
        put(
                title,
                line(num(deck.index + 1) + " / " + num(deck.items.size()), 16, WHITE, true),
                F,
                W);
        if (!low) put(title, line(p.album, 13, LIGHT, false), F, W);
        flex(header, title);
        if (!deck.pending.isEmpty()) {
            TextView pending =
                    pill(
                            num(deck.pending.size()) + t(" marked", " चुनीं"),
                            R.drawable.ic_trash,
                            0xffffacbb,
                            0xff44202e,
                            () -> {
                                showTray = true;
                                tray();
                            });
            pending.setTextSize(13);
            put(header, pending, W, d(40));
            gap(header, 5);
        } else {
            TextView mode =
                    pill(
                            batch
                                    ? t("Batch", "बैच")
                                    : managed ? "Quick Trash" : t("Single", "एक-एक"),
                            R.drawable.ic_tune,
                            0xffddd4ff,
                            0xff2e283f,
                            this::settings);
            mode.setTextSize(13);
            put(header, mode, W, d(40));
            gap(header, 5);
        }
        margin(l, header, F, d(low ? 46 : 60), 8, 0, 0);
        progress(l);
        FrameLayout stage = new FrameLayout(this);
        flex(l, stage);
        if (deck.index + 1 < deck.items.size()) {
            ImageView under = new ImageView(this);
            under.setScaleType(ImageView.ScaleType.FIT_CENTER);
            under.setAlpha(.57f);
            frame(stage, under, F, F, CENTER);
            images.bind(under, deck.items.get(deck.index + 1), 540, null);
        }
        View glow = new View(this);
        frame(stage, glow, F, F, CENTER);
        TextView stamp = pill("", 0, WHITE, GREEN, null);
        FrameLayout card = new FrameLayout(this);
        card.setBackgroundColor(NIGHT);
        frame(stage, card, F, F, CENTER);
        PhotoView photo =
                new PhotoView(
                        this,
                        true,
                        new PhotoView.Listener() {
                            public void drag(float x) {
                                float strength = Math.min(1f, Math.abs(x));
                                boolean keep = x > 0;
                                stamp.setText(
                                        keep
                                                ? t("Keep  →", "रखें  →")
                                                : batch
                                                        ? t("←  Mark", "←  चुनें")
                                                        : t("←  Trash", "←  ट्रैश"));
                                int tint = keep ? 0xff007852 : 0xffbf2249;
                                if (!Integer.valueOf(tint).equals(stamp.getTag())) {
                                    stamp.setTag(tint);
                                    stamp.setBackground(round(tint, 22));
                                    glow.setBackground(
                                            new GradientDrawable(
                                                    keep
                                                            ? GradientDrawable.Orientation
                                                                    .LEFT_RIGHT
                                                            : GradientDrawable.Orientation
                                                                    .RIGHT_LEFT,
                                                    new int[] {tint, 0}));
                                }
                                glow.setAlpha(.8f * strength);
                                stamp.setAlpha(strength);
                                stamp.setTranslationX(
                                        x == 0
                                                ? 0
                                                : (keep ? -1 : 1)
                                                        * strength
                                                        * stage.getWidth()
                                                        * .18f);
                                stamp.setScaleX(.84f + .16f * strength);
                                stamp.setScaleY(.84f + .16f * strength);
                            }

                            public void choose(boolean keep) {
                                if (deck == null || p != deck.current() || action != 0) return;
                                if (keep) {
                                    deck.advance(Deck.Choice.KEEP);
                                    rememberNext();
                                    review();
                                } else if (batch) {
                                    if (deck.pending.size() >= LIMIT) {
                                        showTray = true;
                                        tray();
                                        return;
                                    }
                                    deck.advance(Deck.Choice.MARK);
                                    rememberNext();
                                    if (deck.pending.size() >= LIMIT) {
                                        showTray = true;
                                        tray();
                                    } else review();
                                } else send(SINGLE, Collections.singletonList(p));
                            }

                            public void toggle() {
                                toggleChrome(l, stage);
                            }
                        });
        hero = photo;
        photo.setContentDescription(p.name);
        photo.card = card;
        frame(card, photo, F, F, CENTER);
        TextView wait = center(t("Loading…", "खुल रही है…"), 15, LIGHT, false);
        wait.setVisibility(View.INVISIBLE);
        frame(stage, wait, F, W, CENTER);
        wait.postDelayed(
                () -> {
                    if (hero == photo
                            && photo.isAttachedToWindow()
                            && !photo.canDecide()
                            && wait.getParent() != null) wait.setVisibility(View.VISIBLE);
                },
                350);
        stamp.setAlpha(0);
        stamp.setTextSize(21);
        frame(stage, stamp, W, d(56), CENTER);
        LinearLayout controls = col();
        if (p.video)
            player = new ClipPlayer(this, p, card, photo, controls, () -> stage.removeView(wait));
        if (!low) {
            LinearLayout details = row();
            flex(details, line(date(p.date) + "   ·   " + bytes(p.bytes), 14, LIGHT, false));
            put(
                    details,
                    iconButton(
                            R.drawable.ic_expand,
                            t("Full screen", "पूरी स्क्रीन"),
                            WHITE,
                            0,
                            () -> toggleChrome(l, stage)),
                    d(44),
                    d(44));
            margin(controls, details, F, d(44), 18, 2, 1);
        } else gap(controls, 4);
        LinearLayout buttons = row();
        TextView left =
                pill(
                        batch ? t("Mark", "चुनें") : t("Trash", "ट्रैश"),
                        R.drawable.ic_trash,
                        0xff64152a,
                        0xffffb4c3,
                        () -> {
                            if (photo.canDecide() && action == 0) photo.finishMove(false);
                        });
        TextView right =
                pill(
                        t("Keep", "रखें"),
                        R.drawable.ic_check,
                        0xff073d30,
                        0xff89f1c6,
                        () -> {
                            if (action == 0) photo.finishMove(true);
                        });
        left.setTextSize(17);
        right.setTextSize(17);
        pad(left, 12, 0);
        pad(right, 12, 0);
        flex(buttons, left);
        gap(buttons, 10);
        ImageView undo =
                iconButton(
                        R.drawable.ic_undo,
                        t("Undo", "पिछला फ़ैसला बदलें"),
                        WHITE,
                        0xff282733,
                        this::undo);
        if (deck.last() == null) {
            undo.setEnabled(false);
            undo.setAlpha(.35f);
        }
        put(buttons, undo, d(48), d(48));
        gap(buttons, 10);
        flex(buttons, right);
        margin(controls, buttons, F, d(low ? 48 : 60), 16, 0, low ? 5 : 0);
        if (!low) {
            TextView instruction =
                    center(
                            batch
                                    ? t(
                                            "←  Mark for review       Keep  →",
                                            "←  चुनें               रखें  →")
                                    : t(
                                            "←  Swipe to trash       Swipe to keep  →",
                                            "←  ट्रैश में भेजें             रखें  →"),
                            13,
                            LIGHT,
                            false);
            margin(controls, instruction, F, d(34), 6, 4, 6);
        }
        put(l, controls, F, W);
        images.bind(
                photo,
                p,
                0,
                () -> {
                    if (hero != photo) return;
                    wait.setVisibility(View.VISIBLE);
                    stage.removeView(wait);
                    if (p.video) {
                        if (photo.rendered) return;
                        wait.setText(t("Waiting for video…", "वीडियो खुल रहा है…"));
                        if (player != null && !player.closed) frame(stage, wait, F, W, CENTER);
                        return;
                    }
                    left.setEnabled(false);
                    left.setAlpha(.4f);
                    TextView error =
                            center(
                                    t(
                                            "Can't open this photo. Tap Keep to skip.",
                                            "फ़ोटो खुल नहीं पाई। आगे जाने के लिए ‘रखें’ दबाएँ।"),
                                    16,
                                    LIGHT,
                                    false);
                    pad(error, 16, 8);
                    frame(stage, error, F, W, CENTER);
                },
                () -> {
                    stage.removeView(wait);
                    if (hero == photo && deck != null && deck.current() == p)
                        images.prime(
                                deck.index + 1 < deck.items.size()
                                        ? deck.items.get(deck.index + 1)
                                        : null);
                });
    }

    void toggleChrome(LinearLayout l, View stage) {
        if (!l.isAttachedToWindow() || action != 0) return;
        hidden = !hidden;
        for (int i = 0; i < l.getChildCount(); i++)
            if (l.getChildAt(i) != stage)
                l.getChildAt(i).setVisibility(hidden ? View.GONE : View.VISIBLE);
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) {
            bars.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (hidden) bars.hide(WindowInsets.Type.systemBars());
            else bars.show(WindowInsets.Type.systemBars());
        }
    }

    void summary() {
        hero = null;
        LinearLayout l = screen(false), body = col();
        body.setGravity(CENTER);
        pad(body, 24, 20);
        scroll(l, body);
        ImageView done = icon(R.drawable.ic_check, PURPLE, 50);
        done.setBackground(round(LILAC, 42));
        pad(done, 19, 19);
        put(body, done, d(84), d(84));
        gap(body, 20);
        put(body, center(t("Review complete", "छँटाई पूरी हुई"), 25, INK, true), F, W);
        gap(body, 16);
        put(
                body,
                center(
                        t("Kept  ", "रखीं  ")
                                + num(deck.kept)
                                + t("     •     Trashed  ", "     •     ट्रैश में  ")
                                + num(deck.moved),
                        16,
                        DIM,
                        false),
                F,
                W);
        gap(body, 23);
        if (!deck.pending.isEmpty()) {
            put(
                    body,
                    pill(
                            t("Review ", "चयन देखें · ") + amount(deck.pending.size()),
                            R.drawable.ic_trash,
                            WHITE,
                            PURPLE,
                            () -> {
                                showTray = true;
                                tray();
                            }),
                    F,
                    d(52));
            gap(body, 10);
        }
        put(
                body,
                pill(
                        t("Back to gallery", "गैलरी में वापस जाएँ"),
                        R.drawable.ic_albums,
                        PURPLE,
                        LILAC,
                        this::exitReview),
                F,
                d(52));
        if (deck.last() != null) {
            gap(body, 10);
            put(
                    body,
                    pill(
                            t("Undo last swipe", "पिछला स्वाइप बदलें"),
                            R.drawable.ic_undo,
                            INK,
                            0,
                            this::undo),
                    F,
                    d(50));
        }
    }

    void tray() {
        if (deck == null) return;
        if (deck.pending.isEmpty()) {
            showTray = false;
            review();
            return;
        }
        showTray = true;
        hidden = false;
        hero = null;
        LinearLayout l = screen(false), top = row();
        put(
                top,
                iconButton(R.drawable.ic_back, t("Back", "पीछे"), INK, 0, this::goBack),
                d(46),
                d(46));
        flex(
                top,
                line(
                        t("Marked items", "चुनी फ़ाइलें") + "  ·  " + num(deck.pending.size()),
                        21,
                        INK,
                        true));
        margin(l, top, F, d(64), 8, 0, 0);
        TextView info =
                text(
                        t(
                                "Tap a file to take it out of this batch. Nothing moves until you"
                                        + " confirm.",
                                "किसी फ़ाइल को चयन से हटाने के लिए उस पर टैप करें। पुष्टि के बाद ही"
                                        + " फ़ाइलें ट्रैश में जाएँगी।"),
                        14,
                        DIM,
                        false);
        margin(l, info, F, W, 18, 0, 14);
        ArrayList<Photo> list = new ArrayList<>(deck.pending);
        GridView g = makeGrid(l, list, true);
        g.setOnItemClickListener(
                (a, v, pos, id) -> {
                    Photo p = list.remove(pos);
                    deck.unmark(p);
                    rememberNext();
                    if (list.isEmpty()) review();
                    else {
                        ((BaseAdapter) g.getAdapter()).notifyDataSetChanged();
                        ((TextView) top.getChildAt(1))
                                .setText(
                                        t("Marked items", "चुनी फ़ाइलें")
                                                + "  ·  "
                                                + num(list.size()));
                    }
                });
        margin(
                l,
                pill(
                        t("Move to Trash", "ट्रैश में भेजें"),
                        R.drawable.ic_trash,
                        WHITE,
                        RED,
                        () -> {
                            if (deck != null && !deck.pending.isEmpty())
                                send(GROUP, new ArrayList<>(deck.pending));
                        }),
                F,
                d(53),
                16,
                12,
                10);
    }

    void restoreScreen() {
        Photo p = restoring;
        LinearLayout l = screen(true), head = row();
        put(
                head,
                iconButton(R.drawable.ic_back, t("Back", "पीछे"), WHITE, 0, this::goBack),
                d(46),
                d(46));
        flex(head, line(t("Recently deleted", "हाल में हटाई गईं"), 19, WHITE, true));
        margin(l, head, F, d(57), 9, 0, 0);
        FrameLayout stage = new FrameLayout(this);
        flex(l, stage);
        PhotoView photo =
                new PhotoView(
                        this,
                        false,
                        new PhotoView.Listener() {
                            public void choose(boolean keep) {}

                            public void drag(float x) {}

                            public void toggle() {
                                toggleChrome(l, stage);
                            }
                        });
        frame(stage, photo, F, F, CENTER);
        TextView unavailable =
                center(
                        t("No preview", "प्रीव्यू उपलब्ध नहीं है") + "\n" + p.name,
                        15,
                        LIGHT,
                        false);
        if (p.video)
            player =
                    new ClipPlayer(
                            this,
                            p,
                            stage,
                            photo,
                            l,
                            () -> {
                                if (photo.rendered) stage.removeView(unavailable);
                            });
        images.bind(
                photo,
                p,
                0,
                () -> {
                    if (photo.rendered) return;
                    pad(unavailable, 15, 6);
                    frame(stage, unavailable, F, W, CENTER);
                });
        String timing =
                p.expires > 0 ? t("Expires ", "अंतिम तारीख  ") + date(p.expires) : date(p.date);
        margin(l, center(timing + "  ·  " + bytes(p.bytes), 14, LIGHT, false), F, W, 16, 12, 5);
        margin(
                l,
                pill(
                        t("Restore", "वापस लाएँ"),
                        R.drawable.ic_undo,
                        WHITE,
                        PURPLE,
                        () -> send(RESTORE, Collections.singletonList(p))),
                F,
                d(54),
                16,
                12,
                14);
    }

    void undo() {
        if (deck == null || action != 0 || (hero != null && hero.busy)) return;
        Deck.Move<Photo> m = deck.last();
        if (m == null) return;
        if (m.choice == Deck.Choice.TRASHED) send(UNDO, Collections.singletonList(m.item));
        else {
            deck.undo(false);
            rememberNext();
            review();
        }
    }

    void send(int operation, Collection<Photo> list) {
        if (action != 0 || list.isEmpty()) return;
        action = operation;
        stopVideo();
        // A MediaStore operation may outlast the swipe animation on slower devices.
        FrameLayout shield = new FrameLayout(this);
        shield.setClickable(true);
        root.addView(shield, new FrameLayout.LayoutParams(F, F));
        shield.postDelayed(
                () -> {
                    if (!shield.isAttachedToWindow() || action != operation) return;
                    TextView status =
                            pill(
                                    operation == SINGLE || operation == GROUP
                                            ? t("Moving to Trash…", "ट्रैश में भेज रहे हैं…")
                                            : t("Restoring…", "वापस ला रहे हैं…"),
                                    0,
                                    WHITE,
                                    0xe4272539,
                                    null);
                    frame(shield, status, W, d(48), CENTER);
                },
                360);
        sent = new ArrayList<>(list);
        ArrayList<Uri> uris = new ArrayList<>();
        for (Photo p : sent) uris.add(p.uri);
        try {
            PendingIntent prompt =
                    MediaStore.createTrashRequest(
                            getContentResolver(), uris, operation == SINGLE || operation == GROUP);
            startIntentSenderForResult(prompt.getIntentSender(), operation, null, 0, 0, 0);
        } catch (Exception e) {
            action = 0;
            sent.clear();
            redraw();
            toast(
                    t(
                            "Android couldn't do that. Check media permissions and try again.",
                            "Android अनुरोध पूरा नहीं कर पाया। मीडिया की अनुमति जाँचें और फिर कोशिश"
                                    + " करें।"));
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request != action || action == 0) return;
        action = 0;
        if (!canRead()) {
            sent.clear();
            accessScreen();
            return;
        }
        if (result == RESULT_OK) {
            if (request == RESTORE) {
                restoring = null;
                images.clear();
                sent.clear();
                toast(t("Restored", "फ़ाइल वापस आ गई"));
                reload(true);
                return;
            }
            if (deck == null) {
                sent.clear();
                reload(true);
                return;
            }
            if (request == SINGLE) deck.advance(Deck.Choice.TRASHED);
            if (request == UNDO) deck.undo(true);
            if (request == GROUP) {
                deck.commit(sent);
                showTray = false;
                toast(amount(sent.size()) + t(" moved to Trash", " ट्रैश में भेजीं"));
            }
            rememberNext();
        }
        sent.clear();
        redraw();
    }
}

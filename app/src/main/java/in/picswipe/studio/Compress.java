package in.picswipe.studio;

import static android.view.Gravity.*;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.*;

public final class Compress extends Ui {
    final ExecutorService io = Executors.newSingleThreadExecutor();
    final Handler main = new Handler(Looper.getMainLooper());
    final ArrayList<Catalog.Photo> videos = new ArrayList<>(), visible = new ArrayList<>();
    final LinkedHashSet<String> picked = new LinkedHashSet<>();
    Catalog.Images images;
    ListView list;
    TextView start, all, count;
    int order, min, offset, scrollTop;
    boolean exact = true, results, loaded, foreground, first = true, submitted, wasRunning;
    String[] pendingTrash;
    JSONArray data;
    String snapshot = "";
    int savedScroll;
    final Runnable tick =
            new Runnable() {
                public void run() {
                    if (!foreground || !results) return;
                    String raw = ShrinkService.db(Compress.this).getString("list", "[]");
                    if (!snapshot.equals(raw) || wasRunning != ShrinkService.running) {
                        displayResults();
                        return;
                    }
                    if (wasRunning) updateProgress();
                    main.postDelayed(this, 700);
                }
            };
    TextView progressLabel;
    ProgressBar progressBar;

    void onOff() {
        main.removeCallbacks(tick);
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        images = new Catalog.Images(this);
        order = prefs.getInt("order", 0);
        min = prefs.getInt("min", 0);
        exact = prefs.getBoolean("lossless", true);
        results = ShrinkService.running || ShrinkService.pending(ShrinkService.jobs(this));
        if (state != null) {
            results = state.getBoolean("results") || results;
            offset = state.getInt("pos");
            scrollTop = state.getInt("top");
            savedScroll = state.getInt("resultsTop");
        }
        picked.addAll(prefs.getStringSet("picked", Collections.emptySet()));
    }

    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (ShrinkService.jobs(this).length() > 0) displayResults();
    }

    void saveScroll() {
        if (list != null && list.getChildCount() > 0) {
            int y = list.getChildAt(0).getTop();
            if (results) savedScroll = list.getFirstVisiblePosition();
            else {
                offset = list.getFirstVisiblePosition();
                scrollTop = y;
            }
        }
    }

    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        saveScroll();
        b.putBoolean("results", results);
        b.putInt("pos", offset);
        b.putInt("top", scrollTop);
        b.putInt("resultsTop", savedScroll);
    }

    protected void onResume() {
        super.onResume();
        foreground = true;
        if (results || ShrinkService.running) displayResults();
        else if (!loaded) fetch();
        first = false;
    }

    protected void onPause() {
        foreground = false;
        saveScroll();
        onOff();
        super.onPause();
    }

    protected void onDestroy() {
        onOff();
        images.close();
        io.shutdownNow();
        super.onDestroy();
    }

    public void onBackPressed() {
        if (results && !ShrinkService.running && !ShrinkService.pending(data)) {
            results = false;
            list = null;
            fetch();
        } else finish();
    }

    LinearLayout title(LinearLayout l, String name) {
        LinearLayout bar = row();
        put(
                bar,
                iconButton(R.drawable.ic_back, t("Back", "पीछे"), INK, 0, this::onBackPressed),
                d(46),
                d(46));
        flex(bar, line(name, 21, INK, true));
        margin(l, bar, F, d(60), 10, 4, 2);
        return bar;
    }

    void fetch() {
        loaded = false;
        results = false;
        onOff();
        LinearLayout l = screen(false);
        title(l, t("Compress videos", "वीडियो का साइज़ घटाएँ"));
        loading(l);
        io.execute(
                () -> {
                    try {
                        Catalog catalog =
                                Catalog.read(getContentResolver(), false, true, false, true);
                        main.post(
                                () -> {
                                    if (isDestroyed() || results) return;
                                    videos.clear();
                                    videos.addAll(catalog.all);
                                    HashSet<String> ids = new HashSet<>();
                                    for (Catalog.Photo v : videos) ids.add(v.toString());
                                    picked.retainAll(ids);
                                    loaded = true;
                                    library();
                                });
                    } catch (Exception e) {
                        main.post(
                                () -> {
                                    if (isDestroyed()) return;
                                    LinearLayout error = screen(false);
                                    title(error, t("Videos", "वीडियो"));
                                    empty(
                                            error,
                                            R.drawable.ic_lock,
                                            t("Video access needed", "वीडियो की अनुमति दें"),
                                            t(
                                                    "Allow videos from the gallery and try again.",
                                                    "गैलरी में वीडियो की अनुमति देकर फिर आएँ।"));
                                });
                    }
                });
    }

    String range() {
        return min == 0 ? t("All sizes", "सभी साइज़") : min == 1000 ? "1 GB+" : min + " MB+";
    }

    void filters() {
        String[] labels = {
            t("All sizes", "सभी साइज़"), "50 MB+", "100 MB+", "250 MB+", "500 MB+", "1 GB+"
        };
        int[] values = {0, 50, 100, 250, 500, 1000};
        new AlertDialog.Builder(this)
                .setTitle(t("Minimum file size", "कम से कम साइज़"))
                .setItems(
                        labels,
                        (dialog, n) -> {
                            min = values[n];
                            offset = scrollTop = 0;
                            prefs.edit().putInt("min", min).apply();
                            library();
                        })
                .show();
    }

    void library() {
        results = false;
        onOff();
        list = null;
        LinearLayout l = screen(false);
        LinearLayout bar = title(l, t("Compress videos", "वीडियो का साइज़ घटाएँ"));
        if (ShrinkService.jobs(this).length() > 0) {
            TextView prev =
                    pill(
                            t("Results", "नतीजे"),
                            0,
                            PURPLE,
                            LILAC,
                            () -> {
                                saveScroll();
                                displayResults();
                            });
            pad(prev, 10, 0);
            put(bar, prev, W, d(40));
        }
        LinearLayout row = row();
        TextView by =
                pill(
                        order == 0 ? t("Largest ↓", "बड़े पहले ↓") : t("Smallest ↑", "छोटे पहले ↑"),
                        0,
                        PURPLE,
                        LILAC,
                        () -> {
                            order = 1 - order;
                            prefs.edit().putInt("order", order).apply();
                            offset = scrollTop = 0;
                            library();
                        });
        flex(row, by);
        gap(row, 9);
        flex(row, pill(range(), R.drawable.ic_sort, INK, 0xffecebf3, this::filters));
        margin(l, row, F, d(46), 15, 2, 8);
        visible.clear();
        for (Catalog.Photo v : videos) if (v.bytes >= min * 1000000L) visible.add(v);
        visible.sort(
                (a, b) ->
                        order == 0
                                ? Long.compare(b.bytes, a.bytes)
                                : Long.compare(a.bytes, b.bytes));
        LinearLayout meta = row();
        count = line("", 13, DIM, true);
        flex(meta, count);
        all =
                pill(
                        "",
                        0,
                        PURPLE,
                        0,
                        () -> {
                            boolean clear = selectedVisible();
                            for (Catalog.Photo v : visible) {
                                if (clear) picked.remove(v.toString());
                                else picked.add(v.toString());
                            }
                            update();
                        });
        pad(all, 6, 0);
        put(meta, all, W, F);
        margin(l, meta, F, d(44), 17, 0, 0);
        if (visible.isEmpty())
            empty(
                    l,
                    R.drawable.ic_video,
                    t("No matching videos", "कोई वीडियो नहीं मिला"),
                    t(
                            "Allow access to videos or lower the size filter.",
                            "वीडियो की अनुमति दें या साइज़ फ़िल्टर घटाएँ।"));
        else {
            list = new ListView(this);
            list.setDividerHeight(d(1));
            list.setAdapter(
                    new BaseAdapter() {
                        public int getCount() {
                            return visible.size();
                        }

                        public Object getItem(int i) {
                            return visible.get(i);
                        }

                        public long getItemId(int i) {
                            return i;
                        }

                        public View getView(int i, View reuse, ViewGroup parent) {
                            Catalog.Photo v = visible.get(i);
                            LinearLayout item = (LinearLayout) reuse;
                            if (item == null) {
                                item = row();
                                item.setLayoutParams(new AbsListView.LayoutParams(F, d(84)));
                                pad(item, 15, 9);
                                ImageView thumb = new ImageView(Compress.this);
                                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                thumb.setBackground(round(LILAC, 12));
                                thumb.setClipToOutline(true);
                                put(item, thumb, d(70), d(62));
                                gap(item, 12);
                                LinearLayout col = col();
                                col.setGravity(CENTER_VERTICAL);
                                TextView name = line("", 15, INK, true);
                                name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                                put(col, name, F, d(25));
                                put(col, line("", 13, DIM, false), F, d(24));
                                flex(item, col);
                                gap(item, 8);
                                ImageView icon = icon(R.drawable.ic_check, WHITE, 16);
                                pad(icon, 4, 4);
                                put(item, icon, d(27), d(27));
                            }
                            images.bind((ImageView) item.getChildAt(0), v, 260, null);
                            LinearLayout words = (LinearLayout) item.getChildAt(2);
                            ((TextView) words.getChildAt(0)).setText(v.name);
                            ((TextView) words.getChildAt(1))
                                    .setText(
                                            bytes(v.bytes)
                                                    + "   ·   "
                                                    + ClipPlayer.clock(v.duration)
                                                    + "   ·   "
                                                    + v.album);
                            boolean on = picked.contains(v.toString());
                            ImageView tick = (ImageView) item.getChildAt(4);
                            tick.setBackground(round(on ? PURPLE : 0xffe4e1eb, 16));
                            item.setBackgroundColor(on ? 0xfff0edff : WHITE);
                            item.setSelected(on);
                            item.setContentDescription(
                                    v.name
                                            + " "
                                            + bytes(v.bytes)
                                            + (on ? t(" selected", " चुना") : ""));
                            return item;
                        }
                    });
            list.setOnItemClickListener(
                    (p, v, i, id) -> {
                        String key = visible.get(i).toString();
                        if (!picked.add(key)) picked.remove(key);
                        update();
                    });
            list.setOnItemLongClickListener(
                    (p, v, i, id) -> {
                        play(visible.get(i).toString());
                        return true;
                    });
            flex(l, list);
            list.setSelectionFromTop(offset, scrollTop);
        }
        LinearLayout modes = row();
        modes.setBackground(round(0xffedebf7, 18));
        pad(modes, 4, 4);
        for (int i = 0; i < 2; i++) {
            boolean loss = i == 0;
            TextView b =
                    pill(
                            loss ? "Lossless" : "High Quality",
                            0,
                            exact == loss ? PURPLE : DIM,
                            exact == loss ? WHITE : 0,
                            () -> {
                                saveScroll();
                                exact = loss;
                                prefs.edit().putBoolean("lossless", exact).apply();
                                library();
                            });
            pad(b, 4, 0);
            flex(modes, b);
        }
        margin(l, modes, F, d(47), 14, 8, 4);
        TextView description =
                text(
                        exact
                                ? t(
                                        "No re-encoding. Often saves little or nothing. Originals"
                                            + " stay safe.",
                                        "गुणवत्ता समान रहेगी। साइज़ कम होना तय नहीं है। मूल वीडियो"
                                            + " रहेगा।")
                                : t(
                                        "Same resolution. Quality can change slightly. Originals"
                                            + " stay safe.",
                                        "रेज़ोल्यूशन वही रहेगा। क्वालिटी थोड़ी बदल सकती है। मूल"
                                            + " वीडियो रहेगा।"),
                        13,
                        DIM,
                        false);
        margin(l, description, F, W, 18, 3, 9);
        start = pill("", R.drawable.ic_shrink, WHITE, PURPLE, this::begin);
        margin(l, start, F, d(53), 14, 0, 12);
        update();
    }

    boolean selectedVisible() {
        if (visible.isEmpty()) return false;
        for (Catalog.Photo v : visible) if (!picked.contains(v.toString())) return false;
        return true;
    }

    void update() {
        prefs.edit().putStringSet("picked", new HashSet<>(picked)).apply();
        long total = 0;
        for (Catalog.Photo v : videos) if (picked.contains(v.toString())) total += v.bytes;
        count.setText(
                visible.size()
                        + t(" videos", " वीडियो")
                        + "   ·   "
                        + bytes(total)
                        + t(" selected", " चुना"));
        all.setText(selectedVisible() ? t("Unselect", "चयन हटाएँ") : t("Select all", "सभी चुनें"));
        start.setEnabled(!picked.isEmpty());
        start.setAlpha(picked.isEmpty() ? .48f : 1f);
        start.setText(t("Compress", "साइज़ घटाएँ") + "  ·  " + picked.size());
        if (list != null) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
    }

    void begin() {
        if (submitted || picked.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("notified", false)) {
            prefs.edit().putBoolean("notified", true).apply();
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 16);
            return;
        }
        ArrayList<Catalog.Photo> selected = new ArrayList<>();
        for (Catalog.Photo p : videos) if (picked.contains(p.toString())) selected.add(p);
        if (selected.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle((exact ? "Lossless" : "High Quality") + "  ·  " + selected.size())
                .setMessage(
                        t(
                                "Smaller copies go to Movies/PicSwipe. Originals stay in place."
                                    + " Selection includes videos hidden by any filter. File"
                                    + " metadata may change. The results list will show this"
                                    + " batch.",
                                "छोटी कॉपी Movies/PicSwipe में बनेगी। मूल वीडियो रहेगा। फ़िल्टर में"
                                    + " छिपे चुने वीडियो भी शामिल हैं। फ़ाइल का मेटाडेटा बदल सकता"
                                    + " है। नतीजों में यह बैच दिखेगा।"))
                .setNegativeButton(t("Cancel", "रद्द करें"), null)
                .setPositiveButton(
                        t("Start", "शुरू करें"),
                        (d, i) -> {
                            try {
                                submitted = true;
                                saveScroll();
                                ShrinkService.submit(this, selected, exact);
                                picked.clear();
                                prefs.edit().remove("picked").apply();
                                savedScroll = 0;
                                displayResults();
                            } catch (Exception e) {
                                toast(t("Try again", "फिर कोशिश करें"));
                            } finally {
                                submitted = false;
                            }
                        })
                .show();
    }

    public void onRequestPermissionsResult(int req, String[] names, int[] values) {
        super.onRequestPermissionsResult(req, names, values);
        if (req == 16 && !results) begin();
    }

    String reason(String s) {
        switch (s) {
            case "larger":
                return t("Already compact · no smaller copy", "छोटी कॉपी नहीं बनी");
            case "efficient":
                return t(
                        "Efficient source or no matching encoder",
                        "पहले से छोटा या एन्कोडर उपलब्ध नहीं");
            case "hdr":
                return t("HDR or advanced color · skipped", "HDR या विशेष रंग · छोड़ा");
            case "tracks":
                return t("Extra tracks · skipped", "अतिरिक्त ट्रैक · छोड़ा");
            case "changed":
                return t("Source changed or unavailable", "मूल वीडियो बदला या उपलब्ध नहीं");
            case "space":
                return t("Not enough temporary space", "खाली जगह कम है");
            case "waiting":
                return t("Waiting", "कतार में");
            case "trashed":
                return t("Original sent to Trash", "मूल वीडियो ट्रैश में");
            default:
                return t("Unsupported or failed validation", "फ़ॉर्मैट या जाँच की समस्या");
        }
    }

    void updateProgress() {
        if (progressBar == null) return;
        progressBar.setProgress(ShrinkService.progress);
        progressLabel.setText(
                ShrinkService.stopping
                        ? t("Pausing…", "रुक रहा है…")
                        : Math.max(1, ShrinkService.number)
                                + " / "
                                + data.length()
                                + "    ·    "
                                + ShrinkService.progress
                                + "%");
    }

    void displayResults() {
        if (isDestroyed()) return;
        onOff();
        if (results) saveScroll();
        results = true;
        list = null;
        wasRunning = ShrinkService.running;
        snapshot = ShrinkService.db(this).getString("list", "[]");
        data = ShrinkService.jobs(this);
        LinearLayout l = screen(false);
        title(l, wasRunning ? t("Compressing", "वीडियो छोटे हो रहे हैं") : t("Results", "नतीजे"));
        int done = 0;
        long potential = 0;
        for (int i = 0; i < data.length(); i++) {
            JSONObject j = data.optJSONObject(i);
            if (j.has("out")) {
                done++;
                potential += j.optLong("size") - j.optLong("newSize");
            }
        }
        LinearLayout panel = col();
        panel.setBackground(round(0xff512bc7, 21));
        pad(panel, 18, 14);
        put(
                panel,
                line(
                        done
                                + t(" smaller copies", " छोटी कॉपी")
                                + "   ·   "
                                + bytes(potential)
                                + t(" smaller", " कम"),
                        18,
                        WHITE,
                        true),
                F,
                W);
        gap(panel, 6);
        put(
                panel,
                text(
                        t(
                                "Movies/PicSwipe · Review copies before trashing originals. Trash"
                                    + " still uses storage.",
                                "Movies/PicSwipe · मूल वीडियो हटाने से पहले कॉपी देखें। ट्रैश में"
                                    + " भी जगह लगती है।"),
                        13,
                        0xffeeeaff,
                        false),
                F,
                W);
        if (wasRunning) {
            gap(panel, 10);
            progressLabel = line("", 14, WHITE, true);
            put(panel, progressLabel, F, W);
            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff84f3ce));
            put(panel, progressBar, F, d(15));
            updateProgress();
        }
        margin(l, panel, F, W, 14, 4, 10);
        list = new ListView(this);
        list.setDividerHeight(1);
        list.setAdapter(
                new BaseAdapter() {
                    public int getCount() {
                        return data.length();
                    }

                    public JSONObject getItem(int i) {
                        return data.optJSONObject(i);
                    }

                    public long getItemId(int i) {
                        return i;
                    }

                    public View getView(int i, View old, ViewGroup parent) {
                        JSONObject o = getItem(i);
                        LinearLayout cell = col();
                        pad(cell, 17, 12);
                        boolean good = o.has("out");
                        TextView name = line(o.optString("name"), 15, INK, true);
                        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                        put(cell, name, F, d(24));
                        String summary =
                                good
                                        ? bytes(o.optLong("size"))
                                                + " → "
                                                + bytes(o.optLong("newSize"))
                                                + "   ·   "
                                                + o.optString("codec")
                                        : reason(o.optString("state"));
                        put(cell, line(summary, 14, good ? GREEN : DIM, true), F, d(25));
                        if (good) {
                            LinearLayout actions = row();
                            TextView view =
                                    pill(
                                            t("Play copy", "कॉपी देखें"),
                                            R.drawable.ic_play,
                                            PURPLE,
                                            LILAC,
                                            () -> play(o.optString("out")));
                            pad(view, 8, 0);
                            flex(actions, view);
                            if (o.optString("state").equals("done") && !wasRunning) {
                                gap(actions, 8);
                                TextView trash =
                                        pill(
                                                t("Trash original", "मूल ट्रैश में"),
                                                R.drawable.ic_trash,
                                                RED,
                                                0xffffebef,
                                                () -> trash(Collections.singletonList(o)));
                                trash.setTextSize(13);
                                pad(trash, 6, 0);
                                flex(actions, trash);
                            }
                            put(cell, actions, F, d(46));
                            if (o.optString("state").equals("trashed"))
                                put(cell, line(reason("trashed"), 13, DIM, false), F, d(24));
                        }
                        return cell;
                    }
                });
        flex(l, list);
        list.setSelection(savedScroll);
        if (wasRunning) {
            margin(
                    l,
                    pill(
                            t("Pause batch", "बैच रोकें"),
                            R.drawable.ic_pause,
                            PURPLE,
                            LILAC,
                            ShrinkService::pause),
                    F,
                    d(48),
                    15,
                    8,
                    12);
            if (foreground) main.postDelayed(tick, 700);
        } else if (ShrinkService.pending(data)) {
            margin(
                    l,
                    text(
                            t(
                                    "The unfinished video will restart. Completed copies are safe.",
                                    "अधूरा वीडियो फिर से शुरू होगा। बनी हुई कॉपी सुरक्षित हैं।"),
                            13,
                            DIM,
                            false),
                    F,
                    W,
                    17,
                    5,
                    3);
            LinearLayout row = row();
            flex(
                    row,
                    pill(
                            t("End batch", "बैच खत्म करें"),
                            0,
                            RED,
                            0xffffe5eb,
                            () -> {
                                try {
                                    for (int i = 0; i < data.length(); i++) {
                                        JSONObject o = data.getJSONObject(i);
                                        if ("waiting".equals(o.optString("state")))
                                            o.put("state", "cancelled");
                                    }
                                    ShrinkService.db(this)
                                            .edit()
                                            .putString("list", data.toString())
                                            .apply();
                                    displayResults();
                                } catch (Exception ignored) {
                                }
                            }));
            gap(row, 8);
            flex(
                    row,
                    pill(
                            t("Resume", "जारी रखें"),
                            0,
                            WHITE,
                            PURPLE,
                            () -> {
                                try {
                                    ShrinkService.launch(this);
                                    displayResults();
                                } catch (Exception ex) {
                                    toast("Try again");
                                }
                            }));
            margin(l, row, F, d(50), 15, 8, 12);
        } else {
            ArrayList<JSONObject> available = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONObject o = data.optJSONObject(i);
                if (o.optString("state").equals("done") && available.size() < 200) available.add(o);
            }
            if (available.size() > 1)
                margin(
                        l,
                        pill(
                                t("Review originals", "मूल वीडियो जाँचें")
                                        + " · "
                                        + available.size(),
                                R.drawable.ic_trash,
                                RED,
                                0xffffebef,
                                () -> trash(available)),
                        F,
                        d(48),
                        15,
                        6,
                        4);
            margin(
                    l,
                    pill(
                            t("Choose videos", "वीडियो चुनें"),
                            R.drawable.ic_video,
                            WHITE,
                            PURPLE,
                            this::onBackPressed),
                    F,
                    d(51),
                    15,
                    5,
                    12);
        }
    }

    void play(String uri) {
        try {
            startActivity(
                    new Intent(Intent.ACTION_VIEW)
                            .setDataAndType(Uri.parse(uri), "video/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            toast(t("Open Movies/PicSwipe in your gallery", "गैलरी में Movies/PicSwipe खोलें"));
        }
    }

    void trash(List<JSONObject> selected) {
        StringBuilder names = new StringBuilder();
        for (JSONObject o : selected) names.append("\n").append(o.optString("name"));
        new AlertDialog.Builder(this)
                .setTitle(t("Trash originals?", "मूल वीडियो ट्रैश में भेजें?"))
                .setMessage(
                        t(
                                        "Only continue if you checked the smaller copies. Originals"
                                            + " in Android Trash will eventually expire.",
                                        "छोटी कॉपी जाँचने के बाद ही आगे बढ़ें। Android ट्रैश की"
                                            + " अवधि के बाद मूल वीडियो हट जाएँगे।")
                                + "\n"
                                + names)
                .setNegativeButton(t("Cancel", "रद्द करें"), null)
                .setPositiveButton(
                        t("Move to Trash", "ट्रैश में भेजें"),
                        (d, i) -> {
                            io.execute(
                                    () -> {
                                        ArrayList<Uri> uris = new ArrayList<>();
                                        for (JSONObject o : selected) {
                                            try (android.database.Cursor c =
                                                    getContentResolver()
                                                            .query(
                                                                    Uri.parse(o.optString("out")),
                                                                    new String[] {
                                                                        "_size", "is_trashed"
                                                                    },
                                                                    null,
                                                                    null,
                                                                    null)) {
                                                if (c != null
                                                        && c.moveToFirst()
                                                        && c.getLong(0) == o.optLong("newSize")
                                                        && c.getInt(1) == 0
                                                        && ShrinkService.unchanged(this, o))
                                                    uris.add(Uri.parse(o.optString("src")));
                                            } catch (Exception ignored) {
                                            }
                                        }
                                        main.post(
                                                () -> {
                                                    if (isDestroyed() || !foreground) return;
                                                    if (uris.size() != selected.size()) {
                                                        toast(
                                                                t(
                                                                        "A file changed. Check each"
                                                                            + " copy.",
                                                                        "फ़ाइल बदली है। हर कॉपी"
                                                                            + " जाँचें।"));
                                                        return;
                                                    }
                                                    try {
                                                        pendingTrash = new String[uris.size()];
                                                        for (int j = 0; j < uris.size(); j++)
                                                            pendingTrash[j] =
                                                                    uris.get(j).toString();
                                                        startIntentSenderForResult(
                                                                MediaStore.createTrashRequest(
                                                                                getContentResolver(),
                                                                                uris,
                                                                                true)
                                                                        .getIntentSender(),
                                                                44,
                                                                null,
                                                                0,
                                                                0,
                                                                0);
                                                    } catch (Exception ex) {
                                                        toast(
                                                                t(
                                                                        "Could not trash",
                                                                        "ट्रैश में नहीं गया"));
                                                    }
                                                });
                                    });
                        })
                .show();
    }

    protected void onActivityResult(int request, int result, Intent e) {
        super.onActivityResult(request, result, e);
        if (request == 44 && result == RESULT_OK && pendingTrash != null)
            try {
                for (int j = 0; j < data.length(); j++) {
                    JSONObject o = data.getJSONObject(j);
                    if (Arrays.asList(pendingTrash).contains(o.optString("src")))
                        o.put("state", "trashed");
                }
                ShrinkService.db(this).edit().putString("list", data.toString()).apply();
                displayResults();
            } catch (Exception ignored) {
            }
        pendingTrash = null;
    }
}

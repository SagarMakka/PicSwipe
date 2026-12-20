package in.picswipe.studio;

import static android.view.Gravity.*;

import static in.picswipe.studio.DocStore.*;

import android.app.*;
import android.content.*;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class Documents extends Ui {
    final ExecutorService pool = Executors.newSingleThreadExecutor();
    Future<?> load;
    final Handler main = new Handler(Looper.getMainLooper());
    ArrayList<Entry> items = new ArrayList<>();
    int pos, filter, index, token;
    boolean bin, busy, scanned;
    File base, backFile;
    int backPos = -1;
    String wanted = "";
    PhotoView card;
    Preview current;

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        base = Environment.getExternalStorageDirectory();
        filter = b == null ? prefs.getInt("docsFilter", 0) : b.getInt("filter");
        if (b != null) {
            bin = b.getBoolean("bin");
            index = b.getInt("page");
            wanted = b.getString("path", "");
        }
    }

    protected void onResume() {
        super.onResume();
        if (!Environment.isExternalStorageManager()) {
            scanned = false;
            token++;
            access();
        } else if (!scanned) scan(true);
        else if (!busy && pos < items.size() && !items.get(pos).valid()) scan(true);
    }

    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("filter", filter);
        b.putBoolean("bin", bin);
        b.putInt("page", index);
        if (pos < items.size()) b.putString("path", items.get(pos).f.getPath());
    }

    protected void onDestroy() {
        token++;
        pool.shutdownNow();
        super.onDestroy();
    }

    public void onBackPressed() {
        if (busy) return;
        if (bin) {
            bin = false;
            index = 0;
            scan(true);
        } else finish();
    }

    void access() {
        LinearLayout l = screen(false);
        header(l);
        empty(
                l,
                R.drawable.ic_docs,
                t("Document previews", "दस्तावेज़ प्रीव्यू"),
                t(
                        "To find documents in Downloads, Documents and other shared folders, allow"
                            + " All files access. This is broad read and write access. It is"
                            + " optional for photos and videos. Previews stay on your phone.",
                        "Downloads और दूसरे साझा फ़ोल्डरों में दस्तावेज़ ढूँढ़ने के लिए All files"
                            + " access दें। इससे ऐप को साझा फ़ाइलें पढ़ने और बदलने का अधिकार मिलता"
                            + " है। फ़ोटो और वीडियो के लिए यह ज़रूरी नहीं है। प्रीव्यू फ़ोन पर ही"
                            + " बनते हैं।"));
        margin(
                l,
                pill(
                        t("Open settings", "सेटिंग्स खोलें"),
                        R.drawable.ic_lock,
                        WHITE,
                        PURPLE,
                        () -> {
                            try {
                                startActivity(
                                        new Intent(
                                                Settings
                                                        .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                Uri.parse("package:" + getPackageName())));
                            } catch (Exception ex) {
                                try {
                                    startActivity(
                                            new Intent(
                                                    Settings
                                                            .ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                                } catch (Exception ignored) {
                                    toast("All files access");
                                }
                            }
                        }),
                F,
                d(52),
                18,
                8,
                12);
    }

    void header(LinearLayout l) {
        LinearLayout bar = row();
        put(
                bar,
                iconButton(R.drawable.ic_back, t("Back", "पीछे"), INK, 0, this::onBackPressed),
                d(46),
                d(46));
        flex(
                bar,
                line(
                        bin ? t("Document trash", "फ़ाइल ट्रैश") : t("Documents", "दस्तावेज़"),
                        22,
                        INK,
                        true));
        if (Environment.isExternalStorageManager()) {
            put(
                    bar,
                    iconButton(R.drawable.ic_info, t("Info", "जानकारी"), DIM, 0, this::help),
                    d(44),
                    d(46));
            if (!bin)
                put(
                        bar,
                        iconButton(
                                R.drawable.ic_trash,
                                t("Document trash", "फ़ाइल ट्रैश"),
                                PURPLE,
                                LILAC,
                                () -> {
                                    if (!busy) {
                                        bin = true;
                                        index = 0;
                                        scan(false);
                                    }
                                }),
                        d(46),
                        d(46));
        }
        margin(l, bar, F, d(56), 10, 4, 3);
    }

    void help() {
        new AlertDialog.Builder(this)
                .setTitle(t("Review files", "फ़ाइलें छाँटें"))
                .setMessage(
                        t(
                                        "Right keeps the file. Left moves it to a hidden"
                                            + " .PicSwipeTrash folder beside the original. Tap the"
                                            + " bin to restore. There is no automatic expiry or"
                                            + " space recovery for documents in the bin.\\n"
                                            + "\\n"
                                            + "PDF pages are rendered. Office files show excerpts"
                                            + " of text or cell values, without full formatting."
                                            + " Pinch to zoom. Only supported formats in visible"
                                            + " shared folders of primary storage appear.",
                                        "दाएँ स्वाइप से फ़ाइल रहेगी। बाएँ स्वाइप से वह मूल फ़ोल्डर"
                                            + " के अंदर छिपे .PicSwipeTrash में जाएगी। ट्रैश से"
                                            + " वापस ला सकते हैं। यहाँ रखे दस्तावेज़ अपने आप नहीं"
                                            + " मिटते और जगह लेते हैं।\\n"
                                            + "\\n"
                                            + "PDF में पेज और Office में टेक्स्ट या सेल की झलक"
                                            + " दिखती है। ज़ूम के लिए पिंच करें। मुख्य स्टोरेज के"
                                            + " साझा फ़ोल्डरों में उपलब्ध समर्थित फ़ाइलें दिखती"
                                            + " हैं।")
                                .replace("\\n", "\n"))
                .setPositiveButton("OK", null)
                .show();
    }

    String key() {
        return "docCursor" + filter;
    }

    void scan(boolean resume) {
        if (busy) return;
        scanned = true;
        int id = ++token;
        backPos = -1;
        backFile = null;
        if (load != null) load.cancel(true);
        LinearLayout l = screen(false);
        header(l);
        loading(l);
        final boolean trash = bin;
        final int mode = trash ? 0 : filter;
        String anchor =
                wanted.isEmpty() ? (resume && !bin ? prefs.getString(key(), "") : "") : wanted;
        wanted = "";
        load =
                pool.submit(
                        () -> {
                            ArrayList<Entry> data = DocStore.scan(base, trash, mode);
                            main.post(
                                    () -> {
                                        if (id != token || isDestroyed()) return;
                                        items = data;
                                        pos = 0;
                                        for (int i = 0; i < items.size(); i++)
                                            if (items.get(i).f.getPath().equals(anchor)) {
                                                pos = i;
                                                break;
                                            }
                                        show();
                                    });
                        });
    }

    void remember() {
        if (!bin)
            prefs.edit()
                    .putString(key(), pos < items.size() ? items.get(pos).f.getPath() : "")
                    .putInt("docsFilter", filter)
                    .apply();
    }

    void show() {
        int id = ++token;
        if (load != null) load.cancel(true);
        card = null;
        current = null;
        LinearLayout l = screen(false);
        header(l);
        if (!bin) {
            LinearLayout tabs = row();
            tabs.setBackground(round(0xffeeeaf9, 17));
            pad(tabs, 4, 4);
            String[] names = {t("All", "सभी"), "PDF", "Excel", t("Text", "टेक्स्ट")};
            for (int i = 0; i < 4; i++) {
                int n = i;
                TextView tab =
                        pill(
                                names[i],
                                0,
                                n == filter ? PURPLE : DIM,
                                n == filter ? WHITE : 0,
                                () -> {
                                    if (busy || filter == n) return;
                                    filter = n;
                                    index = 0;
                                    scan(true);
                                });
                pad(tab, 2, 0);
                tab.setTextSize(14);
                flex(tabs, tab);
            }
            margin(l, tabs, F, d(46), 16, 0, 8);
        }
        remember();
        if (pos >= items.size()) {
            empty(
                    l,
                    bin ? R.drawable.ic_trash : R.drawable.ic_check,
                    bin
                            ? t("End of trash", "ट्रैश का अंत")
                            : items.isEmpty()
                                    ? t("No matching files", "कोई फ़ाइल नहीं मिली")
                                    : t("Review complete", "छँटाई पूरी"),
                    bin
                            ? t(
                                    "Only PicSwipe document trash appears here.",
                                    "यहाँ सिर्फ़ PicSwipe के दस्तावेज़ आते हैं।")
                            : t(
                                    "PDF, XLS, XLSX, DOCX, PPTX, ODS, ODT, CSV and text files",
                                    "PDF, XLS, XLSX, DOCX, PPTX, ODS, ODT, CSV और टेक्स्ट"
                                        + " फ़ाइलें"));
            if (backPos >= 0)
                margin(
                        l,
                        pill(
                                t("Undo", "पिछला स्वाइप बदलें"),
                                R.drawable.ic_undo,
                                PURPLE,
                                LILAC,
                                this::undo),
                        F,
                        d(48),
                        16,
                        4,
                        6);
            margin(
                    l,
                    pill(
                            t("Scan again", "फिर से स्कैन करें"),
                            R.drawable.ic_albums,
                            WHITE,
                            PURPLE,
                            () -> {
                                index = 0;
                                scan(false);
                            }),
                    F,
                    d(50),
                    16,
                    4,
                    14);
            return;
        }
        Entry item = items.get(pos);
        int page = index;
        TextView title = line(item.f.getName(), 17, INK, true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        margin(l, title, F, d(26), 18, 0, 0);
        String path =
                (bin ? item.f.getParentFile().getParentFile() : item.f.getParentFile()).getName();
        margin(
                l,
                line(
                        (pos + 1)
                                + " / "
                                + items.size()
                                + "   ·   "
                                + bytes(item.size)
                                + "   ·   "
                                + path
                                + "   ·   "
                                + date(item.modified),
                        13,
                        DIM,
                        false),
                F,
                d(23),
                18,
                0,
                5);
        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(0xffe5e3ef);
        flex(l, stage);
        TextView stamp = pill("", 0, WHITE, GREEN, null);
        stamp.setAlpha(0);
        PhotoView v =
                new PhotoView(
                        this,
                        true,
                        new PhotoView.Listener() {
                            public void drag(float dx) {
                                stamp.setText(
                                        dx > 0
                                                ? t("Keep", "रखें")
                                                : bin
                                                        ? t("Restore", "वापस लाएँ")
                                                        : t("Trash", "ट्रैश"));
                                stamp.setBackground(round(dx > 0 || bin ? GREEN : RED, 18));
                                stamp.setAlpha(Math.min(1, Math.abs(dx)));
                            }

                            public void choose(boolean keep) {
                                if (token != id) return;
                                if (keep) {
                                    backPos = pos;
                                    backFile = null;
                                    pos++;
                                    index = 0;
                                    show();
                                } else change(item, bin, false);
                            }

                            public void toggle() {
                                if (card.zoom > 1.01f) card.resetZoom();
                                else card.scale(1.7f, card.getWidth() / 2, card.getHeight() / 2);
                            }
                        });
        card = v;
        frame(stage, v, F, F, CENTER);
        frame(stage, stamp, W, d(48), CENTER);
        TextView wait = center(t("Loading preview…", "प्रीव्यू खुल रहा है…"), 15, DIM, false);
        pad(wait, 18, 2);
        frame(stage, wait, F, W, CENTER);
        LinearLayout pages = row();
        TextView counter = center("", 13, DIM, true);
        ImageView prev =
                iconButton(
                        R.drawable.ic_back,
                        t("Previous", "पिछला"),
                        INK,
                        0,
                        () -> {
                            if (!busy && current != null && index > 0) {
                                index--;
                                show();
                            }
                        });
        ImageView next =
                iconButton(
                        R.drawable.ic_next,
                        t("Next", "अगला"),
                        INK,
                        0,
                        () -> {
                            if (!busy && current != null && index + 1 < current.pages) {
                                index++;
                                show();
                            }
                        });
        prev.setAlpha(.3f);
        next.setAlpha(.3f);
        put(pages, prev, d(48), F);
        flex(pages, counter);
        put(pages, next, d(48), F);
        margin(l, pages, F, d(44), 12, 0, 1);
        LinearLayout actions = row();
        TextView left =
                pill(
                        bin ? t("Restore", "वापस लाएँ") : t("Trash", "ट्रैश"),
                        bin ? R.drawable.ic_undo : R.drawable.ic_trash,
                        bin ? PURPLE : RED,
                        bin ? LILAC : 0xffffdce4,
                        () -> {
                            if (!busy && v.canDecide()) v.finishMove(false);
                        });
        left.setEnabled(false);
        left.setAlpha(.4f);
        pad(left, 6, 0);
        flex(actions, left);
        gap(actions, 10);
        ImageView undo =
                iconButton(
                        R.drawable.ic_undo,
                        t("Undo", "पिछला फ़ैसला बदलें"),
                        INK,
                        0xffebe8f5,
                        this::undo);
        undo.setEnabled(backPos >= 0);
        if (backPos < 0) undo.setAlpha(.32f);
        put(actions, undo, d(48), d(48));
        gap(actions, 10);
        TextView right =
                pill(
                        t("Keep", "रखें"),
                        R.drawable.ic_check,
                        GREEN,
                        0xffbff3da,
                        () -> {
                            if (!busy) v.finishMove(true);
                        });
        pad(right, 6, 0);
        flex(actions, right);
        margin(l, actions, F, d(56), 16, 2, 10);
        margin(
                l,
                center(
                        bin
                                ? t(
                                        "← Restore      Keep in trash →",
                                        "← वापस लाएँ       ट्रैश में रखें →")
                                : t("← Document trash       Keep →", "← फ़ाइल ट्रैश       रखें →"),
                        13,
                        DIM,
                        false),
                F,
                d(25),
                10,
                0,
                6);
        load =
                pool.submit(
                        () -> {
                            Preview result = null;
                            try {
                                if (item.valid()) result = Preview.make(item.f, page);
                            } catch (Exception | OutOfMemoryError ignored) {
                            }
                            Preview out = result;
                            main.post(
                                    () -> {
                                        if (token != id || isDestroyed()) return;
                                        if (out == null) {
                                            wait.setText(
                                                    t(
                                                            "Preview unavailable. Keep to skip.",
                                                            "प्रीव्यू नहीं खुला। आगे जाने के लिए"
                                                                + " रखें दबाएँ।"));
                                            counter.setText(
                                                    Office.ext(item.f.getName())
                                                            .toUpperCase(Locale.ROOT));
                                            if (bin) {
                                                left.setEnabled(true);
                                                left.setAlpha(1);
                                                click(
                                                        left,
                                                        () -> {
                                                            if (!busy) change(item, true, false);
                                                        });
                                            }
                                            return;
                                        }
                                        current = out;
                                        index = out.index;
                                        v.setImageBitmap(out.image);
                                        wait.setVisibility(View.GONE);
                                        left.setEnabled(true);
                                        left.setAlpha(1);
                                        prev.setAlpha(index > 0 ? 1 : .24f);
                                        next.setAlpha(index + 1 < out.pages ? 1 : .24f);
                                        counter.setText(
                                                (out.label.isEmpty()
                                                                ? item.kind == 1
                                                                        ? t("Page", "पेज")
                                                                        : t("Preview", "प्रीव्यू")
                                                                : out.label)
                                                        + "    "
                                                        + (index + 1)
                                                        + " / "
                                                        + out.pages);
                                    });
                        });
    }

    void undo() {
        if (busy || backPos < 0 || card != null && card.busy) return;
        if (backFile == null) {
            pos = backPos;
            backPos = -1;
            index = 0;
            show();
        } else change(new Entry(backFile), !bin, true);
    }

    void change(Entry entry, boolean restore, boolean reversing) {
        if (busy) return;
        busy = true;
        token++;
        pool.execute(
                () -> {
                    File moved = null;
                    try {
                        moved = DocStore.move(entry, restore);
                    } catch (Exception ignored) {
                    }
                    File dest = moved;
                    if (dest != null)
                        try {
                            MediaScannerConnection.scanFile(
                                    this,
                                    new String[] {entry.f.getPath(), dest.getPath()},
                                    null,
                                    null);
                        } catch (Exception ignored) {
                        }
                    main.post(
                            () -> {
                                if (isDestroyed()) return;
                                busy = false;
                                if (dest == null) {
                                    toast(
                                            t(
                                                    "Could not move. Check access or a matching"
                                                        + " filename.",
                                                    "फ़ाइल नहीं जा सकी। अनुमति या उसी नाम की फ़ाइल"
                                                        + " जाँचें।"));
                                    show();
                                    return;
                                }
                                if (reversing) {
                                    pos = backPos;
                                    items.set(pos, new Entry(dest));
                                    backPos = -1;
                                    backFile = null;
                                } else {
                                    backFile = dest;
                                    backPos = pos;
                                    pos++;
                                }
                                index = 0;
                                show();
                            });
                });
    }
}

package in.picswipe.studio;

import org.xmlpull.v1.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/**
 * Read only a bounded sample. Never run macros, evaluate formulas or follow relationships outside
 * the container.
 */
final class Office {
    static final int MAX = 4 * 1024 * 1024;

    static final class Page {
        String name = "", text = "";
        int count = 1;
        final ArrayList<String[]> rows = new ArrayList<>();
        boolean table;

        boolean valid() {
            return !text.trim().isEmpty() || !rows.isEmpty();
        }
    }

    static String ext(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    static int kind(String name) {
        switch (ext(name)) {
            case "pdf":
                return 1;
            case "xlsx":
            case "xlsm":
            case "xls":
            case "csv":
            case "tsv":
            case "ods":
                return 2;
            case "txt":
            case "md":
            case "json":
            case "log":
            case "docx":
            case "odt":
            case "pptx":
                return 3;
            default:
                return 0;
        }
    }

    static int num(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    static byte[] sample(InputStream in, int bound) throws IOException {
        try (InputStream input = in;
                ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192];
            int n;
            while (bound > 0 && (n = input.read(b, 0, Math.min(bound, b.length))) > 0) {
                data.write(b, 0, n);
                bound -= n;
            }
            return data.toByteArray();
        }
    }

    static String[] csv(String line, char sep) {
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quote = false;
        for (int i = 0; i < line.length() && row.size() < 12; i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quote && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    field.append(c);
                    i++;
                } else quote = !quote;
            } else if (c == sep && !quote) {
                row.add(field.toString());
                field.setLength(0);
            } else if (field.length() < 200) field.append(c);
        }
        row.add(field.toString());
        return row.toArray(new String[0]);
    }

    static String attr(XmlPullParser p, String name) {
        for (int i = 0; i < p.getAttributeCount(); i++)
            if (name.equals(p.getAttributeName(i))) return p.getAttributeValue(i);
        return "";
    }

    static XmlPullParser xml(ZipFile z, String path) throws Exception {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new IOException();
        byte[] raw = sample(z.getInputStream(e), MAX);
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(true);
        XmlPullParser p = factory.newPullParser();
        if (p.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL))
            p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        p.setInput(new ByteArrayInputStream(raw), null);
        return p;
    }

    static boolean more(XmlPullParser p) throws Exception {
        if (Thread.interrupted()) throw new InterruptedIOException();
        int event = p.nextToken();
        if (event == XmlPullParser.DOCDECL) throw new IOException();
        return event != XmlPullParser.END_DOCUMENT;
    }

    static boolean start(XmlPullParser p, String n) throws Exception {
        return p.getEventType() == 2 && n.equals(p.getName());
    }

    static boolean end(XmlPullParser p, String n) throws Exception {
        return p.getEventType() == 3 && n.equals(p.getName());
    }

    static String text(XmlPullParser p) throws Exception {
        int type = p.getEventType();
        return (type == 4 || type == 5 || type == 6) && p.getText() != null ? p.getText() : "";
    }

    static int column(String address, int fallback) {
        int v = 0;
        for (int i = 0; i < address.length(); i++) {
            char c = address.charAt(i);
            if (c < 'A' || c > 'Z') break;
            v = Math.min(60, v * 26 + c - 'A' + 1);
        }
        return v == 0 ? fallback : v - 1;
    }

    static Page read(File file, int index) throws Exception {
        Page out = new Page();
        String e = ext(file.getName());
        out.table = kind(file.getName()) == 2;
        if (e.equals("xls")) return Legacy.read(file, index);
        if (Arrays.asList("csv", "tsv", "txt", "md", "json", "log").contains(e)) {
            byte[] bytes = sample(new FileInputStream(file), 32768);
            String s =
                    new String(
                                    bytes,
                                    bytes.length > 1
                                                    && ((bytes[0] & 255) == 255
                                                            || (bytes[0] & 255) == 254)
                                            ? StandardCharsets.UTF_16
                                            : StandardCharsets.UTF_8)
                            .replace("\uFEFF", "");
            if (!out.table) out.text = s;
            else
                for (String line : s.split("\\r?\\n", 45)) {
                    if (out.rows.size() == 40) break;
                    out.rows.add(csv(line, e.equals("tsv") ? '\t' : ','));
                }
            return out;
        }
        try (ZipFile z = new ZipFile(file)) {
            if (z.size() > 25000) throw new IOException();
            if (e.equals("xlsx") || e.equals("xlsm")) {
                ArrayList<String> names = new ArrayList<>(), ids = new ArrayList<>();
                HashMap<String, String> paths = new HashMap<>();
                XmlPullParser p = xml(z, "xl/workbook.xml");
                while (more(p) && names.size() < 256)
                    if (start(p, "sheet")) {
                        names.add(attr(p, "name"));
                        ids.add(attr(p, "id"));
                    }
                out.count = names.size();
                out.name = names.get(index);
                if (z.getEntry("xl/_rels/workbook.xml.rels") != null) {
                    p = xml(z, "xl/_rels/workbook.xml.rels");
                    while (more(p) && paths.size() < 1500)
                        if (start(p, "Relationship")) paths.put(attr(p, "Id"), attr(p, "Target"));
                }
                String path = paths.get(ids.get(index));
                if (path == null) path = "worksheets/sheet" + (index + 1) + ".xml";
                path = path.startsWith("/") ? path.substring(1) : "xl/" + path;
                ArrayList<String> strings = new ArrayList<>();
                StringBuilder buff = new StringBuilder();
                if (z.getEntry("xl/sharedStrings.xml") != null) {
                    p = xml(z, "xl/sharedStrings.xml");
                    boolean read = false;
                    try {
                        while (more(p) && strings.size() < 24000) {
                            if (start(p, "si")) buff.setLength(0);
                            if (start(p, "t")) read = true;
                            if (end(p, "t")) read = false;
                            if (read && buff.length() < 250) buff.append(text(p));
                            if (end(p, "si")) strings.add(buff.toString());
                        }
                    } catch (XmlPullParserException ex) {
                        if (strings.isEmpty()) throw ex;
                    }
                }
                p = xml(z, path);
                ArrayList<String> row = null;
                boolean value = false;
                String type = "";
                int col = 0;
                while (out.rows.size() < 40 && more(p)) {
                    if (start(p, "row")) row = new ArrayList<>();
                    if (row == null) continue;
                    if (start(p, "c")) {
                        col = column(attr(p, "r"), row.size());
                        type = attr(p, "t");
                        buff.setLength(0);
                    }
                    if (start(p, "v") || start(p, "t")) value = true;
                    if (end(p, "v") || end(p, "t")) value = false;
                    if (value && buff.length() < 240) buff.append(text(p));
                    if (end(p, "c") && col < 12) {
                        String v = buff.toString();
                        if (type.equals("s")) {
                            int id = num(v, -1);
                            v = id >= 0 && id < strings.size() ? strings.get(id) : "…";
                        }
                        while (row.size() <= col) row.add("");
                        row.set(col, v);
                    }
                    if (end(p, "row")) {
                        if (!row.isEmpty()) out.rows.add(row.toArray(new String[0]));
                        row = null;
                    }
                }
            } else if (e.equals("ods")) {
                XmlPullParser p = xml(z, "content.xml");
                ArrayList<String> row = null;
                StringBuilder buf = new StringBuilder();
                int repeat = 1;
                while (out.rows.size() < 40 && more(p)) {
                    if (start(p, "table")) out.name = attr(p, "name");
                    if (start(p, "table-row")) row = new ArrayList<>();
                    if (row == null) continue;
                    if (start(p, "table-cell")) {
                        buf.setLength(0);
                        repeat = Math.max(1, num(attr(p, "number-columns-repeated"), 1));
                    }
                    if (buf.length() < 256) buf.append(text(p));
                    if (end(p, "table-cell"))
                        for (int i = 0; i < repeat && row.size() < 12; i++)
                            row.add(buf.toString().trim());
                    if (end(p, "table-row")) {
                        out.rows.add(row.toArray(new String[0]));
                        row = null;
                    }
                }
            } else {
                String path = e.equals("docx") ? "word/document.xml" : "content.xml";
                if (e.equals("pptx")) {
                    int count = 0;
                    while (count < 500
                            && z.getEntry("ppt/slides/slide" + (count + 1) + ".xml") != null)
                        count++;
                    out.count = count;
                    path = "ppt/slides/slide" + (index + 1) + ".xml";
                }
                XmlPullParser p = xml(z, path);
                StringBuilder text = new StringBuilder();
                boolean capture = false;
                String tag = e.equals("odt") ? "p" : "t";
                while (text.length() < 14000 && more(p)) {
                    if (start(p, tag)) capture = true;
                    if (end(p, tag)) capture = false;
                    if (end(p, "p") || start(p, "br")) text.append('\n');
                    if (start(p, "tab")) text.append("    ");
                    if (capture) text.append(text(p));
                }
                out.text = text.toString().trim();
            }
        }
        return out;
    }
}

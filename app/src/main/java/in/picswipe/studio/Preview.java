package in.picswipe.studio;

import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.text.*;

import java.io.*;
import java.util.*;

final class Preview {
    Bitmap image;
    String label = "";
    int pages = 1, index;
    boolean usable;

    static Preview make(File file, int index) throws Exception {
        Preview p = new Preview();
        if (Office.kind(file.getName()) == 1) {
            try (ParcelFileDescriptor fd =
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                    PdfRenderer pdf = new PdfRenderer(fd)) {
                p.pages = pdf.getPageCount();
                p.index = Math.min(index, p.pages - 1);
                try (PdfRenderer.Page page = pdf.openPage(p.index)) {
                    float s = 1900f / Math.max(page.getWidth(), page.getHeight());
                    p.image =
                            Bitmap.createBitmap(
                                    Math.max(1, Math.round(page.getWidth() * s)),
                                    Math.max(1, Math.round(page.getHeight() * s)),
                                    Bitmap.Config.ARGB_8888);
                    p.image.eraseColor(Color.WHITE);
                    page.render(p.image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    p.usable = true;
                    return p;
                }
            }
        }
        Office.Page content = Office.read(file, 0);
        if (index > 0 && content.count > 1)
            content = Office.read(file, Math.min(content.count - 1, index));
        if (!content.valid()) throw new IOException();
        p.pages = content.count;
        p.index = Math.min(index, p.pages - 1);
        p.label = content.name;
        int w = 1200, h = 1610;
        p.image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(p.image);
        c.drawColor(Color.WHITE);
        Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        pen.setColor(content.table ? 0xff117354 : 0xff5a39d4);
        c.drawRect(0, 0, w, 12, pen);
        pen.setTextSize(34);
        pen.setFakeBoldText(true);
        String heading =
                Office.ext(file.getName()).toUpperCase(Locale.ROOT)
                        + "    /    "
                        + (content.name.isEmpty() ? file.getName() : content.name);
        c.drawText(heading.substring(0, Math.min(54, heading.length())), 46, 77, pen);
        if (content.table) {
            int cols = 1;
            for (String[] row : content.rows)
                for (int j = 0; j < row.length; j++)
                    if (!row[j].isEmpty()) cols = Math.max(cols, j + 1);
            cols = Math.min(7, Math.max(3, cols));
            int cw = 1064 / cols;
            pen.setTextSize(29);
            pen.setFakeBoldText(false);
            for (int r = -1; r < Math.min(25, content.rows.size()); r++) {
                int y = 112 + (r + 1) * 56;
                pen.setColor(r < 0 ? 0xff146f57 : r % 2 == 0 ? 0xffeaf5f0 : 0xfff7faf9);
                c.drawRect(40, y, w - 40, y + 55, pen);
                pen.setColor(r < 0 ? Color.WHITE : 0xff56766b);
                c.drawText(r < 0 ? "#" : "" + (r + 1), 51, y + 38, pen);
                for (int j = 0; j < cols; j++) {
                    int x = 100 + cw * j;
                    pen.setColor(r < 0 ? Color.WHITE : 0xff1f3030);
                    pen.setFakeBoldText(r <= 0);
                    String[] row = r < 0 ? null : content.rows.get(r);
                    String v = r < 0 ? "" + (char) ('A' + j) : row.length > j ? row[j] : "";
                    c.save();
                    c.clipRect(x, y, x + cw - 3, y + 56);
                    c.drawText(v.replace('\n', ' '), x + 6, y + 38, pen);
                    c.restore();
                    pen.setColor(0x2590a49e);
                    c.drawLine(x, y, x, y + 56, pen);
                }
            }
        } else {
            TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            text.setColor(0xff232035);
            text.setTextSize(38);
            StaticLayout layout =
                    StaticLayout.Builder.obtain(content.text, 0, content.text.length(), text, 1080)
                            .setLineSpacing(10, 1)
                            .setMaxLines(26)
                            .setEllipsize(TextUtils.TruncateAt.END)
                            .build();
            c.translate(58, 126);
            layout.draw(c);
        }
        p.usable = true;
        return p;
    }
}

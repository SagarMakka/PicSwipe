package in.picswipe.studio;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class DocStore {
    static final String BIN = ".PicSwipeTrash";

    static final class Entry {
        final File f;
        final long size, modified;
        final int kind;

        Entry(File file) {
            f = file;
            kind = Office.kind(f.getName());
            size = f.length();
            modified = f.lastModified();
        }

        boolean valid() {
            return f.isFile()
                    && !Files.isSymbolicLink(f.toPath())
                    && f.length() == size
                    && f.lastModified() == modified;
        }
    }

    static ArrayList<Entry> scan(File root, boolean trash, int filter) {
        ArrayList<Entry> result = new ArrayList<>();
        ArrayDeque<File> q = new ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty() && !Thread.currentThread().isInterrupted()) {
            File dir = q.removeFirst();
            File[] children = dir.listFiles();
            if (children == null) continue;
            boolean bin = dir.getName().equals(BIN);
            for (File f : children) {
                if (Thread.currentThread().isInterrupted()) return result;
                String n = f.getName();
                if (n.startsWith(".") && !(trash && BIN.equals(n))) continue;
                if (f.isDirectory()) {
                    if (bin || Files.isSymbolicLink(f.toPath())) continue;
                    if (dir.getName().equals("Android") && (n.equals("data") || n.equals("obb")))
                        continue;
                    q.addLast(f);
                } else if (trash == bin
                        && Office.kind(n) > 0
                        && (filter == 0 || Office.kind(n) == filter)
                        && !Files.isSymbolicLink(f.toPath())
                        && f.isFile()) result.add(new Entry(f));
            }
        }
        result.sort(
                (a, b) -> {
                    int order = Long.compare(b.modified, a.modified);
                    return order != 0 ? order : a.f.compareTo(b.f);
                });
        return result;
    }

    static File move(Entry entry, boolean restore) throws IOException {
        File file = entry.f, folder = file.getParentFile();
        if (!entry.valid()
                || !file.equals(file.getCanonicalFile())
                || entry.kind == 0
                || restore != folder.getName().equals(BIN)) throw new IOException();
        File targetDir = restore ? folder.getParentFile() : new File(folder, BIN);
        if (!restore && !targetDir.exists() && !targetDir.mkdir()) throw new IOException();
        if (!targetDir.isDirectory() || Files.isSymbolicLink(targetDir.toPath()))
            throw new IOException();
        File dest = new File(targetDir, file.getName());
        if (Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException(dest.getName());
        Files.move(file.toPath(), dest.toPath());
        return dest;
    }
}

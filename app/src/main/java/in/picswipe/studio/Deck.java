package in.picswipe.studio;

import java.util.*;

/** Holds only an active review. Entries never imply a filesystem operation. */
final class Deck<T> {
    enum Choice {
        KEEP,
        MARK,
        TRASHED
    }

    static final class Move<T> {
        final T item;
        Choice choice;

        Move(T item, Choice c) {
            this.item = item;
            choice = c;
        }
    }

    final List<T> items;
    final ArrayList<Move<T>> past = new ArrayList<>();
    final LinkedHashSet<T> pending = new LinkedHashSet<>();
    int index;
    int kept, moved;

    Deck(List<T> source, int start) {
        items = new ArrayList<>(source);
        index = Math.max(0, Math.min(items.size(), start));
    }

    T current() {
        return index < items.size() ? items.get(index) : null;
    }

    Move<T> last() {
        return past.isEmpty() ? null : past.get(past.size() - 1);
    }

    void advance(Choice c) {
        T item = current();
        if (item == null) return;
        past.add(new Move<>(item, c));
        if (c == Choice.MARK) pending.add(item);
        else if (c == Choice.KEEP) kept++;
        else moved++;
        index++;
    }

    void unmark(T item) {
        if (!pending.remove(item)) return;
        for (int i = past.size() - 1; i >= 0; i--) {
            Move<T> m = past.get(i);
            if (m.item.equals(item)) {
                m.choice = Choice.KEEP;
                kept++;
                return;
            }
        }
    }

    void commit(Collection<T> confirmed) {
        Set<T> ok = new HashSet<>(confirmed);
        for (Move<T> m : past) {
            if (m.choice == Choice.MARK && ok.contains(m.item)) {
                m.choice = Choice.TRASHED;
                pending.remove(m.item);
                moved++;
            }
        }
    }

    boolean undo(boolean restored) {
        Move<T> m = last();
        if (m == null || (m.choice == Choice.TRASHED && !restored)) return false;
        if (m.choice == Choice.MARK) pending.remove(m.item);
        if (m.choice == Choice.KEEP) kept--;
        if (m.choice == Choice.TRASHED) moved--;
        past.remove(past.size() - 1);
        index--;
        return true;
    }

    static float threshold(int width, float density) {
        return Math.min(width * .19f, 132 * density);
    }

    static int swipe(float dx, float dy, int width, boolean blocked) {
        return swipe(dx, dy, width, blocked, 0, 0, 2);
    }

    static int swipe(
            float dx, float dy, int width, boolean blocked, float vx, float vy, float density) {
        float travel = Math.abs(dx);
        if (width <= 0
                || blocked
                || travel < Math.abs(dy) * 1.28f
                || vx * dx < 0 && Math.abs(vx) > 420 * density) return 0;
        boolean flick =
                travel >= Math.max(32 * density, Math.min(60 * density, width * .07f))
                        && vx * dx > 0
                        && Math.abs(vx) > 760 * density
                        && Math.abs(vx) > 1.5f * Math.abs(vy);
        if (!flick && travel < threshold(width, density)) return 0;
        return dx > 0 ? 1 : -1;
    }
}

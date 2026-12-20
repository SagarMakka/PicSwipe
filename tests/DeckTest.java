package in.picswipe.studio;

import static in.picswipe.studio.Deck.Choice.*;

import java.util.*;

public class DeckTest {
    static int checks;

    static void verify(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        verify(Deck.swipe(-200, 0, 720, false) == -1, "left");
        verify(Deck.swipe(200, 0, 720, false) == 1, "right");
        verify(Deck.swipe(135, 0, 720, false) == 0, "short flick");
        verify(Deck.swipe(-400, 370, 720, false) == 0, "diagonal");
        verify(Deck.swipe(-520, 5, 720, true) == 0, "pinch");
        verify(Deck.swipe(0, 300, 720, false) == 0, "vertical");
        verify(Deck.swipe(-120, 0, 0, false) == 0, "unmeasured");
        verify(Deck.swipe(-80, 2, 1080, false, -2200, 21, 2) == -1, "fast left");
        verify(Deck.swipe(80, 2, 1080, false, 2200, 21, 2) == 1, "fast right");
        verify(Deck.swipe(-30, 1, 1080, false, -2200, 21, 2) == 0, "tiny flick");
        verify(Deck.swipe(-350, 5, 1080, false, 990, 10, 2) == 0, "aborted direction");
        verify(Deck.swipe(-120, 3, 1080, true, -2800, 25, 2) == 0, "zoom");
        verify(Deck.swipe(140, 180, 1080, false, 3000, 2500, 2) == 0, "diagonal flick");
        List<Integer> photos = Arrays.asList(10, 20, 30, 40, 50);
        Deck<Integer> s = new Deck<>(photos, 1);
        verify(s.current() == 20, "from grid");
        s.advance(KEEP);
        verify(s.current() == 30 && s.kept == 1 && s.pending.isEmpty(), "keep and advance");
        s.advance(TRASHED);
        verify(s.current() == 40 && s.moved == 1, "approved");
        verify(!s.undo(false) && s.current() == 40, "denied restore");
        verify(s.undo(true) && s.current() == 30 && s.moved == 0, "approved restore");
        s.advance(MARK);
        s.advance(MARK);
        s.advance(MARK);
        verify(s.current() == null && s.pending.size() == 3, "finish pending");
        s.unmark(40);
        verify(!s.pending.contains(40) && s.kept == 2, "unmark");
        s.commit(Collections.singletonList(30));
        verify(s.pending.size() == 1 && s.moved == 1, "subset");
        s.commit(s.pending);
        verify(s.pending.isEmpty() && s.moved == 2, "approval");
        verify(!s.undo(false), "requires restore");
        s.undo(true);
        s.undo(false);
        s.undo(true);
        s.undo(false);
        verify(!s.undo(false) && s.index == 1 && s.kept == 0 && s.moved == 0, "rewind");
        Deck<Integer> empty = new Deck<>(new ArrayList<>(), 0);
        empty.advance(TRASHED);
        verify(empty.last() == null && !empty.undo(true), "empty");
        Random r = new Random(3);
        List<Integer> many = new ArrayList<>();
        for (int i = 0; i < 12000; i++) many.add(i);
        s = new Deck<>(many, 0);
        for (int i = 0; i < 18000; i++) {
            switch (r.nextInt(7)) {
                case 0:
                    s.advance(KEEP);
                    break;
                case 1:
                    s.advance(TRASHED);
                    break;
                case 2:
                    s.advance(MARK);
                    break;
                case 3:
                    s.undo(r.nextBoolean());
                    break;
                case 4:
                    s.commit(s.pending);
                    break;
                case 5:
                    if (!s.pending.isEmpty()) s.unmark(s.pending.iterator().next());
                    break;
                case 6:
                    break;
            }
            verify(s.past.size() == s.index, "index");
            verify(s.kept + s.moved + s.pending.size() == s.index, "choice counts");
            verify(s.current() == null || s.index == s.current(), "current");
            verify(s.index >= 0 && s.index <= s.items.size(), "bounds");
        }
        System.out.println("PASS: " + checks + " checks including 18000 randomized review steps");
    }
}

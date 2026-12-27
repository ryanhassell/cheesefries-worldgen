package org.realisticworldgen.client;

/** All geometry is in whole GUI pixels, shared by the painter and hit testing. */
final class GuideSelection {
    static final int WIDTH = 312, HEIGHT = 214, PAGE = 16;
    static final Rect MINERALS = new Rect(16, 33, 69, 16), PAIRS = new Rect(88, 33, 50, 16);
    static final Rect BACK = new Rect(17, 182, 23, 16), NEXT = new Rect(114, 182, 23, 16);
    static final Rect CLOSE = new Rect(277, -2, 16, 20);
    static final Rect PREVIOUS_LINE = new Rect(291, 79, 8, 18), NEXT_LINE = new Rect(291, 174, 8, 18);

    record Rect(int x, int y, int w, int h) {
        boolean hit(double px, double py) { return px >= x && py >= y && px < x + w && py < y + h; }
        int cx() { return x + w / 2; }
        int cy() { return y + h / 2; }
    }

    private final int minerals, comparisons;
    private boolean pairs;
    private int mineral, pair;

    GuideSelection(int minerals, int comparisons) {
        if (minerals < 1 || comparisons < 1) throw new IllegalArgumentException("Missing guide section");
        this.minerals = minerals;
        this.comparisons = comparisons;
    }

    boolean pairs() { return pairs; }
    int selected() { return pairs ? pair : mineral; }
    int size() { return pairs ? comparisons : minerals; }
    int columns() { return pairs ? 2 : 4; }
    int capacity() { return pairs ? 6 : PAGE; }
    int page() { return selected() / capacity(); }
    int pages() { return (size() + capacity() - 1) / capacity(); }
    int start() { return page() * capacity(); }
    int end() { return Math.min(start() + capacity(), size()); }

    boolean show(boolean compare) {
        if (pairs == compare) return false;
        pairs = compare;
        return true;
    }

    boolean select(int slot) {
        int next = Math.clamp(slot, 0, size() - 1);
        if (next == selected()) return false;
        if (pairs) pair = next;
        else mineral = next;
        return true;
    }

    boolean move(int step) { return select(selected() + step); }
    boolean turn(int delta) {
        int page = page() + delta;
        return page >= 0 && page < pages() && select(page * capacity());
    }

    Rect cell(int slot) {
        if (slot < start() || slot >= end()) throw new IndexOutOfBoundsException(slot);
        int offset = slot - start();
        return pairs ? new Rect(18 + offset % 2 * 62, 69 + offset / 2 * 36, 56, 30)
                : new Rect(17 + offset % 4 * 31, 67 + offset / 4 * 27, 28, 25);
    }

    int hit(double x, double y) {
        for (int i = start(); i < end(); i++) if (cell(i).hit(x, y)) return i;
        return -1;
    }
}

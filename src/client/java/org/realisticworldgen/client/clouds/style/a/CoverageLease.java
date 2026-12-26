package org.realisticworldgen.client.clouds.style.a;

/**
 * Render-thread ownership for the optional coverage target. Drop the old allocation on the
 * first incompatible frame. Acquire only after three matching frames, so continuously
 * dragging a window does not allocate one texture pair per size.
 */
abstract class CoverageLease<T> {
    private int width, height, stableFrames, idleFrames;
    private Object owner;
    private boolean visited, failed, closed;
    private T resource;
    abstract T create();
    abstract void initialize(T resource, int width, int height);
    abstract void dispose(T resource);

    final boolean disabled() { return closed || failed; }
    final T target() { return resource; }

    final boolean matches(Object key, int w, int h) {
        return !disabled() && owner != null && owner == key && width == w && height == h;
    }

    final boolean begin(Object key, int w, int h, boolean needed) {
        visited = true;
        if (disabled() || key == null || w <= 0 || h <= 0) {
            reset();
            return false;
        }
        if (!matches(key, w, h)) {
            reset();
            owner = key;
            width = w;
            height = h;
        }
        if (stableFrames < 3) stableFrames++;
        if (!needed) {
            if (resource != null && ++idleFrames >= 60) reset();
            return false;
        }
        idleFrames = 0;
        if (stableFrames < 3) return false;
        if (resource == null) {
            try {
                // Own the empty target before either attachment allocates.
                resource = java.util.Objects.requireNonNull(create());
                initialize(resource, w, h);
            } catch (RuntimeException ex) {
                failed = true;
                reset();
                throw ex;
            }
        }
        return true;
    }

    /** A failure while the main pass is open must not free resources still bound to it. */
    final void failLease() { failed = true; }

    /** The cloud end hook also runs when OFF prevented prepare and render. */
    final void endLease() {
        if (!visited || disabled()) reset();
        visited = false;
    }

    final void reset() {
        T previous = resource;
        resource = null;
        owner = null;
        stableFrames = idleFrames = 0;
        if (previous != null) dispose(previous);
    }

    final void closeLease() {
        closed = true;
        reset();
    }
}

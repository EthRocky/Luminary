package net.luminary.palette;

import java.util.*;

/**
 * A named list of colours, kept by {@link PaletteManager}. Colour names are unique ignoring case,
 * and the list keeps the order colours were added in. Not thread-safe: server thread only.
 */
public class ColourPalette {

    /** One named colour in a palette, each channel 0..1. Immutable. */
    public static class Entry {
        private String name;
        private float r, g, b;

        /** Stores the values as given; nothing is clamped. */
        public Entry(String name, float r, float g, float b) {
            this.name = name;
            this.r = r;
            this.g = g;
            this.b = b;
        }

        /** The colour's name as given, case kept. */
        public String getName() { return name; }
        /** Red, normally 0..1. */
        public float getR() { return r; }
        /** Green, normally 0..1. */
        public float getG() { return g; }
        /** Blue, normally 0..1. */
        public float getB() { return b; }
    }

    private String name;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    /** An empty palette. The name is kept as given; {@link PaletteManager} looks it up ignoring case. */
    public ColourPalette(String name) {
        this.name = name;
    }

    /** The palette's name as given, case kept. */
    public String getName() { return name; }

    /** For {@link PaletteManager#rename}, which also moves the palette's key; the colours stay as they are. */
    void setName(String name) { this.name = name; }

    /**
     * Adds a colour at the end, each channel stored as given. False, with nothing changed, when a
     * colour already has that name ignoring case.
     */
    public boolean addEntry(String entryName, float r, float g, float b) {
        if (entries.containsKey(entryName.toLowerCase(java.util.Locale.ROOT))) return false;
        entries.put(entryName.toLowerCase(java.util.Locale.ROOT), new Entry(entryName, r, g, b));
        return true;
    }

    /**
     * Gives the colour with this name, ignoring case, new channels, stored as given. It keeps its
     * name's spelling and its place in the list. False, with nothing changed, when there is none.
     */
    public boolean setEntryColour(String entryName, float r, float g, float b) {
        // A new Entry under the same key: a LinkedHashMap keeps a replaced key where it was.
        return entries.computeIfPresent(entryName.toLowerCase(java.util.Locale.ROOT),
                (key, old) -> new Entry(old.getName(), r, g, b)) != null;
    }

    /** Removes the colour with this name, ignoring case; false when there is none. */
    public boolean removeEntry(String entryName) {
        return entries.remove(entryName.toLowerCase(java.util.Locale.ROOT)) != null;
    }

    /** The colour with this name, ignoring case. */
    public Optional<Entry> getEntry(String entryName) {
        return Optional.ofNullable(entries.get(entryName.toLowerCase(java.util.Locale.ROOT)));
    }

    /** Read-only live view of the colours in the order they were added. */
    public Collection<Entry> getEntries() {
        return Collections.unmodifiableCollection(entries.values());
    }
}

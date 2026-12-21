/**
 * Colour palettes: named lists of colours for operators to put on lights.
 *
 * <p>{@link PaletteManager} keeps the world's palettes in {@code world/luminary/palettes.json} and
 * adds the built-in Cinematic and Neon palettes back each time the world loads.
 * {@link ColourPalette} is one palette. Palettes live on the server only and are never sent to
 * clients; applying a colour sets it on the light, which then syncs like any light change.
 *
 * <p>Server side, on the server thread.
 */
package net.luminary.palette;

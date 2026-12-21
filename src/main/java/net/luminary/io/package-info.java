/**
 * File reading and writing shared by the rest of Luminary.
 *
 * <p>{@link ImportExportManager} exports and imports whole light setups, single lights and scene
 * templates, as files in {@code world/luminary/exports/} or as Base64 text for the clipboard. It
 * runs on the server thread. {@link SafeJsonFile} reads and writes every Luminary JSON save file,
 * on the server and on the client, so that a damaged file is never lost: one that can't be read is
 * kept and not saved over, and each save goes to a temporary file first and is then moved into
 * place.
 */
package net.luminary.io;

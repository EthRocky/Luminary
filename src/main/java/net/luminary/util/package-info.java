/**
 * Small helpers with no state of their own. {@link ColorParser} reads the colours commands take,
 * {@link KelvinConverter} turns a colour temperature into a light colour, and {@link Env} answers
 * loader questions (the game and config folders, mod versions, whether a mod is loaded) the same
 * way on Fabric and NeoForge.
 *
 * <p>Safe from any thread, on the server and the client. {@code Env} needs the loader to have
 * finished loading mods.
 */
package net.luminary.util;

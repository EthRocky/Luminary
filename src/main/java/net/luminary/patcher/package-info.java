/**
 * The shader pack patcher: turns a player's own copy of a supported shader pack into one that reads
 * Luminary's lights.
 *
 * <p>{@link ShaderPackPatcher} recognises a pack by what is inside it, picks the release manifest
 * that fits, and writes a new {@code <name> + Luminary} pack beside it without touching the
 * original. It also holds the binding points the patched GLSL reads Luminary's buffers at.
 * {@link PatchCatalog} is the list of packs it can patch: the manifests built into the jar, plus
 * the online patch list that {@link RemotePatchList} fetches and {@link PatchListParser} reads, with
 * signed releases checked by {@link PatchSigning}.
 * {@link PackRequests} sends a request for a pack Luminary can't patch yet, from the patcher window
 * or from the client command in {@link PackRequestCommand} ({@code /luminarypack request}). The
 * same command has {@code /luminarypack patch}, the Patch Shader Pack key as a command, which can
 * also patch one pack by file name; both report in chat and open no window. What such a patch would
 * do is worked out by {@link ShaderPackPatcher#planNamed} and {@link ShaderPackPatcher#planSelected}
 * with no game class, so a test can check it on a server.
 *
 * <p>Client only. Nothing is fetched at game start. Patching, fetching the list and sending a
 * request run on worker threads, started by {@code net.luminary.ui.LuminaryPanePatcher} (the
 * patcher window, the Patch Shader Pack key and the patch commands) or the request command. The
 * jar carries only Luminary's own GLSL and find and replace manifests, never shader pack code.
 */
package net.luminary.patcher;

/**
 * The server's store of custom projector images (gobos).
 *
 * <p>{@link ProjectorAssets} keeps the PNG and GIF images operators share, in
 * {@code world/luminary/projectors/}. A client sends an image in numbered pieces
 * ({@code GoboChunkC2SPacket}), as a client to server payload can't pass 32767 bytes. The server
 * joins them, saves the file and sends it on to every player, and to each player who joins later
 * ({@code GoboChunkS2CPacket}). The largest image the server takes is set in
 * {@code config/luminary-server.json}. The client side, which draws the pattern in a spotlight's
 * cone, is {@code net.luminary.render.shadow.GoboTexture}.
 *
 * <p>Server side. The methods are synchronized; the packet handlers and the server tick call them
 * on the server thread.
 */
package net.luminary.projector;

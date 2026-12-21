/**
 * Luminary's networking: payload registration, the protocol gate and the client's send side.
 *
 * <ul>
 *   <li>{@link LuminaryPackets}: lists every payload for both loaders, holds the server's handlers
 *       for client payloads and sends to clients. A client's hello decides what it gets: a
 *       matching protocol stamp gets the full state, any other gets one chat line. Until a hello
 *       matches, the server sends that player no Luminary payload but the light list, and ignores
 *       everything they send apart from the hello.</li>
 *   <li>{@link LuminaryProtocol}: the protocol stamp and the bounds checks every decoder runs, so a
 *       payload from another build, or a bad one, is dropped instead of disconnecting the
 *       player.</li>
 *   <li>{@link ClientNet}: the client half. It registers the client's handlers, sends the hello,
 *       and sends anything else only once the server's stamp has matched. A send it drops before
 *       then shows the player a toast saying why.</li>
 * </ul>
 *
 * <p>The payloads themselves are in {@link net.luminary.network.packets}. Handlers run on the
 * server thread or the client thread; encoders and decoders may run on a network thread. Changing
 * any payload's wire format means bumping {@code LuminaryProtocol.VERSION}, so the gate keeps
 * different builds apart.
 */
package net.luminary.network;

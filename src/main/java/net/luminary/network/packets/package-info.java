/**
 * One record per Luminary payload, each with its type id and codec. A name ending in {@code S2C}
 * goes from server to client, one ending in {@code C2S} from client to server.
 *
 * <p>Every client to server payload except {@link HelloC2SPacket} implements
 * {@code LuminaryProtocol.Stamped} and starts with this build's protocol stamp, as do the server
 * payloads that carry whole lights or presets. One stamped by another build decodes with its other
 * fields left empty, and the receiver skips it. Every count and length read from the wire goes
 * through {@code LuminaryProtocol}'s checks first.
 *
 * <p>The hello is the only client payload the server takes before the player's hello has matched,
 * and needs no permission. {@link ClientSettingsC2SPacket} only reports the player's own settings,
 * so any matched player may send it. Every other client payload changes something on the server and
 * needs operator permission (level 2), which the server's handler checks.
 * {@link SyncLightsS2CPacket} is the only server payload sent before the hello: a joining player
 * gets the light list at once.
 *
 * <p>{@code net.luminary.network.LuminaryPackets} registers them and holds the server's handlers;
 * the client registers its handlers from {@code LuminaryModClient} and
 * {@code net.luminary.ui.ClientActions}. Any change to a payload's fields, or their order, must
 * bump {@code LuminaryProtocol.VERSION}.
 */
package net.luminary.network.packets;

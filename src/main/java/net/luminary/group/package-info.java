/**
 * Light groups. A light's group is a name stored on the light itself, so a group exists while any
 * light carries it or a parent link names it.
 *
 * <p>{@link LightGroupManager} holds what belongs to groups rather than lights: tints, parent
 * links, exclusive sets, and the level each light had when a group switched it off. It also runs
 * the group changes to lights. Toggle, brightness and colour skip locked lights; rename and delete
 * change membership, so they move locked lights too. Every light changed goes through
 * {@code LightManager.markUpdated}, which syncs and saves it. {@link GroupSerializer} reads and
 * writes {@code world/luminary/groups.json}. Tints, parents and exclusive sets reach clients when
 * the caller sends {@code LuminaryPackets.sendSyncGroupData}.
 *
 * <p>Server side, on the server thread.
 */
package net.luminary.group;

/**
 * Light presets: a light's look saved under a name, to put on any light later.
 *
 * <p>{@link LightPreset} is one preset, whose public fields Gson writes by name.
 * {@link PresetManager} is the server's set, saved in {@code world/luminary/presets.json}. Every
 * client whose hello matched gets the whole list ({@code SyncPresetsS2CPacket}) and keeps a copy
 * for the editor. Changes come from the editor's packets, {@code /luminary preset} and the API.
 * Preset names are case sensitive.
 *
 * <p>{@code PresetManager} runs on the server thread; {@code LightPreset} is plain data used on
 * both sides.
 */
package net.luminary.preset;

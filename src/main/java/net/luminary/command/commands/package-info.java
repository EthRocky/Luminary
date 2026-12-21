/**
 * One class per branch of {@code /luminary}, each adding its subcommands to the root that
 * {@code net.luminary.command.LuminaryCommand} builds.
 *
 * <ul>
 *   <li>{@link LightCommands}: {@code light}, everything about one light. {@link TimelineCommands}
 *       builds its {@code timeline} branch, the keyframe editing.</li>
 *   <li>{@link SceneCommands}, {@link GroupCommands}, {@link PaletteCommands},
 *       {@link PresetCommands} and {@link ProjectorCommands}: {@code scene}, {@code group},
 *       {@code palette}, {@code preset} and {@code projector}.</li>
 *   <li>{@link PostProcessCommands}: {@code postprocess}, the global grade.
 *       {@link PlayerPpCommands}: {@code pp}, one player's own grade.
 *       {@link PlayerLightCommands}: {@code plight}, how one player sees a light.</li>
 *   <li>{@link ClientCommands}: settings and windows on one player's own computer, which the server
 *       asks that player's client to change. {@link HelpCommands}: {@code help}, built from the
 *       live command tree.</li>
 *   <li>{@link ClipboardExport} gets a clipboard export to the player who asked for it, and
 *       {@code CommandSupport} holds the pieces the command files share.</li>
 * </ul>
 *
 * <p>Server thread only; the whole tree needs permission level 2 from its root. A locked light
 * refuses single-light edits here, and bulk changes leave it as it is and name it in the reply.
 * Light changes sync and save through {@code LightManager}.
 */
package net.luminary.command.commands;

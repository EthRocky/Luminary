/**
 * The editor and its windows, built on the Pane GUI library (a required dependency), and the client
 * half of the commands that reach one player's own screen.
 *
 * <ul>
 *   <li>{@link LuminaryPaneEditor}: the main window. Its tabs are Lights (with Core, Shape, Shadow,
 *       Anim, Adv and FX for the selected light), Scenes, Groups, Global and Players. Any player
 *       can open it for the client settings on the Global tab; edits need operator permission,
 *       which the server checks again.</li>
 *   <li>{@link LuminaryPaneTimeline}: the keyframe timeline for the light selected in the
 *       editor.</li>
 *   <li>{@link LuminaryPaneGobo}: paints a custom projector image and shares it with the
 *       server.</li>
 *   <li>{@link LuminaryPanePatcher}: the shader pack patcher window, see
 *       {@code net.luminary.patcher}.</li>
 *   <li>{@link UndoStack}: the editor's undo and redo.</li>
 *   <li>{@link FreeMouseKey}: the key that frees the mouse for Luminary's windows or locks it
 *       back.</li>
 *   <li>{@link ClientActions}: carries out what {@code /luminary} client commands ask of this
 *       client, reports this client's settings to the server, and receives clipboard
 *       exports.</li>
 *   <li>{@code PaneWindows} and {@code Tooltips}: small helpers for the windows.</li>
 * </ul>
 *
 * <p>Client only, on the client thread. An edit changes this client's copy of the light at once and
 * goes to the server, which syncs it to everyone. When the server refuses it (a locked light, or a
 * value that is not a number), it sends the light back as it is, which puts the sender's copy
 * right.
 */
package net.luminary.ui;

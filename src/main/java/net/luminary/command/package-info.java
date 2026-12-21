/**
 * The {@code /luminary} command tree.
 *
 * <p>{@link LuminaryCommand} builds the root, which needs permission level 2 (an operator), and
 * adds the ambient, export and import commands itself. Every other branch comes from its own class
 * in {@link net.luminary.command.commands}. On Fabric {@code LuminaryCommand.register} hooks the
 * command registration event; on NeoForge {@code LuminaryNeoForge} calls {@code registerTo}.
 *
 * <p>Server side: commands run on the server thread and change state through the same managers the
 * editor's packets and the API use, so changes sync and save the same way. The client command
 * {@code /luminarypack} is not part of this tree; it lives in {@code net.luminary.patcher}.
 */
package net.luminary.command;

package net.luminary.ui;

import net.ethrocky.pane.core.Rect;
import net.ethrocky.pane.core.State;
import net.ethrocky.pane.core.Toasts;
import net.ethrocky.pane.core.layout.Flex;
import net.ethrocky.pane.core.style.Style;
import net.ethrocky.pane.runtime.PaneOverlay;
import net.ethrocky.pane.widget.Button;
import net.ethrocky.pane.widget.Label;
import net.ethrocky.pane.widget.ListView;
import net.ethrocky.pane.widget.Panel;
import net.ethrocky.pane.widget.ScrollContainer;
import net.ethrocky.pane.widget.TextInput;
import net.ethrocky.pane.widget.Window;
import net.luminary.LuminaryMod;
import net.luminary.patcher.PackRequests;
import net.luminary.patcher.RemotePatchList;
import net.luminary.patcher.ShaderPackPatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Client-side shader pack patcher window: pick a clean shader pack (folder or zip) from the
 * shaderpacks directory, get a {@code <name> + Luminary} pack with the integration applied, then Iris
 * switches to it and reloads. Nothing touches the original. A pack Luminary can't patch yet can
 * be requested from the bottom of the window.
 */
public final class LuminaryPanePatcher {

    private static Window window;
    private static ListView packList;
    private static Panel statusBox;
    /** Where the patch list came from, wrapped like the status line. */
    private static Panel listSourceBox;
    private static final State<String> listSource = State.of("");
    private static final State<String> selectedPack = State.of("");
    private static final State<String> status = State.of("Pick a shader pack, then Patch.");
    private static List<ShaderPackPatcher.Detection> candidates = List.of();
    /** Replace and Cancel, shown under the Patch button while an existing patch waits for an answer. */
    private static Panel askRow;
    /** The pack the Replace and Cancel row asks about, or null when nothing is waiting. */
    private static String asking;
    /** A patch is being written on its own thread. Render thread only. */
    private static boolean patching;
    /** The thread writing the patch, so a game that quits mid-patch waits for it. */
    private static volatile Thread worker;
    /** A finished patch waiting for the render thread, picked up by {@link #tick}. It isn't handed to
     *  Minecraft.execute, which drops the task if the player leaves the world in the same frame. */
    private static final AtomicReference<Runnable> finished = new AtomicReference<>();
    private static boolean shutdownHookAdded;
    /** Widest status line, inside the window's 240 minimum. */
    private static final int STATUS_WIDTH = 228;
    /** The patch list generation the packs on screen were checked against, so a list that arrives
     *  later (or during that check) has them checked again. */
    private static int shownGeneration = -1;
    private static Panel oldPatchBox;
    /** Names of the packs that need patching again, as of the last check. */
    private static List<String> oldPatches = List.of();
    /** Of those, the ones whose Luminary GLSL is another build's, so they show no lights at all. The
     *  rest only miss part of this build's patch, so the note about them says that instead. */
    private static List<String> noLightPatches = List.of();

    // ---- pack requests ----
    private static final State<String> requestPack = State.of("");
    private static final State<String> requestVersion = State.of("");
    private static final State<String> requestNote = State.of("");
    private static Panel requestStatusBox;
    /** What the window last filled in for the selected pack, so text the player typed is never overwritten. */
    private static String filledPack = "";
    private static boolean sending;
    private static final AtomicReference<Runnable> requestDone = new AtomicReference<>();

    /** A patch from the Patch Shader Pack key or {@code /luminarypack patch} held while the online
     *  patch list is fetched: where its chat line goes, or null when none is waiting. Only one waits;
     *  {@link #tick} starts it once the fetch is over, or after {@link #LIST_WAIT_NANOS} with the list
     *  already in use. Render thread only. */
    private static java.util.function.Consumer<String> waitingReport;
    /** The waiting patch's pack file name, null for the pack selected in the shader pack options. */
    private static String waitingPack;
    /** Whether the waiting patch may replace a pack already at its output name. */
    private static boolean waitingReplace;
    /** When the waiting request was held, from System.nanoTime. */
    private static long waitingSince;
    /** The longest a request waits for the patch list. A host that sends its headers and then stops
     *  keeps the fetch open with no end, so the request would otherwise wait the whole session. */
    private static final long LIST_WAIT_NANOS = 20_000_000_000L;
    /** A request already stopped waiting for the fetch still running, so later ones don't wait for it
     *  again. Cleared once that fetch is over. Render thread only. */
    private static boolean listWaitGivenUp;
    private static final String LIST_TOO_SLOW =
            "Still no patch list after 20 seconds, so the patch starts now with the list already in use.";

    private LuminaryPanePatcher() {}

    /** Client tick, also with no world open: applies a patch or request that has finished, starts a
     *  Patch Shader Pack request that waited for the online patch list (or waited too long for it),
     *  and shows a patch list that has just arrived. */
    public static void tick() {
        Runnable f = finished.getAndSet(null);
        if (f != null) f.run();
        Runnable r = requestDone.getAndSet(null);
        if (r != null) r.run();
        boolean fetching = RemotePatchList.fetching();
        if (!fetching) listWaitGivenUp = false;
        boolean tooLong = fetching && waitingReport != null && System.nanoTime() - waitingSince >= LIST_WAIT_NANOS;
        if (waitingReport != null && (!fetching || tooLong)) {
            java.util.function.Consumer<String> report = waitingReport;
            String pack = waitingPack;
            boolean replace = waitingReplace;
            waitingReport = null;
            waitingPack = null;
            // Left the world while the list was fetched: nobody is there to read the result.
            if (Minecraft.getInstance().level != null) {
                if (tooLong) {
                    listWaitGivenUp = true;
                    LuminaryMod.LOGGER.info("Luminary patcher: the patch list is still being fetched after 20 seconds, patching with the list in use");
                    report.accept(LIST_TOO_SLOW);
                }
                patchChosenPack(pack, replace, report);
            } else {
                LuminaryMod.LOGGER.debug("Luminary patcher: Patch Shader Pack dropped, the world was left while the patch list was fetched");
            }
        }
        if (isShown() && shownGeneration != RemotePatchList.generation()) {
            String source = RemotePatchList.describe();
            if (!source.equals(listSource.get())) listSource.set(source);
            // The change is only taken once the packs have been checked against it, so a list that
            // arrives while the fetch is finishing, a patch is running or Replace is waiting for an
            // answer is still checked once that is over.
            if (!RemotePatchList.fetching() && !patching && asking == null) refresh(false);
        }
    }

    /** Opens the patcher or brings it to the front; never toggles it closed. */
    public static void show() {
        tick();
        if (window == null) build();
        boolean opening = !PaneOverlay.hasWindow(window);
        RemotePatchList.refresh(false);   // once per session; the window updates when it arrives
        refresh();
        if (opening) placeBesideEditor();
        // Remove then add puts it on top, so the editor can't sit over it and eat its clicks.
        PaneOverlay.removeWindow(window);
        PaneOverlay.addWindow(window);
    }

    /** Closes the patcher window. A Replace question still open is dropped, unanswered. */
    public static void close() {
        dropQuestion("window closed");
        PaneWindows.interrupt(window);
        if (window != null) PaneOverlay.removeWindow(window);
    }

    /** A press held in the patcher will get no release: drop it. */
    static void interrupt() {
        PaneWindows.interrupt(window);
    }

    static boolean isShown() {
        return window != null && PaneOverlay.hasWindow(window);
    }

    /** The editor is closing with a press still held: end it without a click. */
    static void releaseHeld() {
        if (isShown()) PaneWindows.releaseHeld(window);
    }

    /** To the right of the editor rather than on top of it, kept on screen. */
    private static void placeBesideEditor() {
        Rect editor = LuminaryPaneEditor.shownBounds();
        if (editor != null) window.at(editor.right() + 8, editor.y());
        PaneWindows.keepOnScreen(window);
    }

    private static void build() {
        window = PaneWindows.mouseHint(Window.of("Shaderpack Patcher").at(120, 80)).minSize(240, 120)
                .closable(LuminaryPanePatcher::close);
        window.add(Label.of("Shader packs in your shaderpacks folder").dim(true));
        packList = ListView.of(selectedPack, List.of());
        ScrollContainer scroll = ScrollContainer.of(90);
        scroll.align(Flex.Align.STRETCH);
        scroll.add(packList);
        window.add(scroll);
        // Wrapped, as the status is: a plain label keeps the width it was built at, so a longer line
        // arriving later ("... HTTP 404).") would run past the right edge until something widens the window.
        listSourceBox = Panel.column();
        listSourceBox.style(Style.empty().padding(0).gap(0));
        window.add(listSourceBox);
        listSource.onChange(v -> wrapInto(listSourceBox, v));
        listSource.set(RemotePatchList.describe());
        wrapInto(listSourceBox, listSource.get());
        // Packs another Luminary build patched, or only partly, which need patching again.
        oldPatchBox = Panel.column();
        oldPatchBox.style(Style.empty().padding(0).gap(0));
        window.add(oldPatchBox);

        Panel row = Panel.row();
        row.style(Style.empty().padding(0).gap(4));
        row.add(Button.of("Patch").onClick(LuminaryPanePatcher::patchSelected)
                .tooltip(Tooltips.wrap("Creates a '<name> + Luminary' copy with the integration applied. The original is untouched.")));
        row.add(Button.of("Refresh").onClick(() -> {
            RemotePatchList.refresh(true);
            refresh();
        }).tooltip(Tooltips.wrap("Looks at the shaderpacks folder again and checks ethrocky.net for new patches")));
        // Always reachable, even if the window ends up wider than the screen.
        row.add(Button.of("Close").onClick(LuminaryPanePatcher::close));
        window.add(row);
        askRow = Panel.row();
        askRow.style(Style.empty().padding(0).gap(4));
        window.add(askRow);
        statusBox = Panel.column();
        statusBox.style(Style.empty().padding(0).gap(0));
        window.add(statusBox);
        status.onChange(LuminaryPanePatcher::showStatus);
        selectedPack.onChange(v -> {
            // An answer only counts for the pack it was asked about.
            dropQuestion("another pack selected");
            if (!patching) describeSelection();
        });
        showStatus(status.get());
        buildRequest();
    }

    /** "Request a pack": the same request /luminarypack request sends. */
    private static void buildRequest() {
        window.add(Label.of("Request a pack Luminary can't patch yet").dim(true));
        window.add(TextInput.of(requestPack).placeholder("Pack name").maxLength(PackRequests.MAX_PACK));
        window.add(TextInput.of(requestVersion).placeholder("Version, if you know it").maxLength(PackRequests.MAX_VERSION));
        window.add(TextInput.of(requestNote).placeholder("Note (optional)").maxLength(PackRequests.MAX_NOTE));
        Panel row = Panel.row();
        row.style(Style.empty().padding(0).gap(4));
        row.add(Button.of("Send request").onClick(LuminaryPanePatcher::sendRequest)
                .tooltip(Tooltips.wrap("Files a request at " + PackRequests.ISSUES_PAGE + ". It sends the pack name, "
                        + "version and note you typed, your Luminary and Minecraft versions and your loader's name. For the pack "
                        + "selected above it also sends its file name, checksum and what the patcher found. A request "
                        + "isn't a promise the pack will be added.")));
        window.add(row);
        requestStatusBox = Panel.column();
        requestStatusBox.style(Style.empty().padding(0).gap(0));
        window.add(requestStatusBox);
    }

    /** Pane labels don't wrap, so a long status line ("Created ... Iris reloaded with it.") would widen
     *  the window after it is placed and push the close button off the screen. The status is
     *  broken into lines that fit the window instead. */
    private static void showStatus(String text) {
        wrapInto(statusBox, text);
    }

    private static void wrapInto(Panel box, String text) {
        if (box == null) return;   // the window hasn't been built: a patch from the key or command
        box.clearChildren();
        Font font = Minecraft.getInstance().font;
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.length() == 0 ? word : line + " " + word;
            if (line.length() > 0 && font.width(candidate) > STATUS_WIDTH) {
                box.add(Label.of(line.toString()).dim(true));
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) box.add(Label.of(line.toString()).dim(true));
        if (isShown()) PaneWindows.keepOnScreen(window);
    }

    /** Opening the window and Refresh: check the packs and say what the selected one is. */
    private static void refresh() {
        refresh(true);
    }

    /** Checks the packs against the patch list in use now. {@code describe}: say what the selected
     *  pack is even if nothing about it changed. A list that arrived on its own (from {@link #tick})
     *  only rewrites the status when the selected pack now reads differently, so a pack picked
     *  before the list arrived turns ready to patch, and a "Created ..." line from a patch stays. */
    private static void refresh(boolean describe) {
        dropQuestion("list refreshed");
        ShaderPackPatcher.Detection before = selected();
        // The generation comes from before the packs are read: a list arriving during the read then
        // shows as newer, and the next tick checks them again (see ShaderPackPatcher.scan).
        ShaderPackPatcher.Scan scan = ShaderPackPatcher.scan();
        candidates = scan.candidates();
        shownGeneration = scan.generation();
        listSource.set(scan.source());
        showOldPatches(scan.oldPatches(), scan.noLights());
        List<String> names = new ArrayList<>();
        for (ShaderPackPatcher.Detection d : candidates) {
            names.add(d.path().getFileName().toString());
            if (d.kind() == ShaderPackPatcher.Kind.UNREADABLE) {
                LuminaryMod.LOGGER.warn("Luminary patcher: can't read {}: {}", d.path().getFileName(), d.detail());
            }
        }
        packList.setItems(names);
        if (patching) return;   // the running patch reports when it's done
        if (describe || !sameFinding(before, selected())) describeSelection();
    }

    /** The same pack read the same way: same kind, pack, release and reason. */
    private static boolean sameFinding(ShaderPackPatcher.Detection a, ShaderPackPatcher.Detection b) {
        if (a == null || b == null) return a == b;
        return a.kind() == b.kind()
                && java.util.Objects.equals(a.pack() == null ? null : a.pack().id(), b.pack() == null ? null : b.pack().id())
                && java.util.Objects.equals(a.manifest() == null ? null : a.manifest().id(), b.manifest() == null ? null : b.manifest().id())
                && java.util.Objects.equals(a.detail(), b.detail());
    }

    private static ShaderPackPatcher.Detection selected() {
        for (ShaderPackPatcher.Detection d : candidates) {
            if (d.path().getFileName().toString().equals(selectedPack.get())) return d;
        }
        return null;
    }

    /** Says what the selected pack is, so a pack the patcher can't fit is explained before Patch,
     *  and fills in the request for a pack it can't patch. */
    private static void describeSelection() {
        ShaderPackPatcher.Detection d = selected();
        if (d != null) {
            status.set(d.supported() ? d.pack().name() + ", " + d.manifest().name() + ". Ready to patch." + againNote(d) : whyNot(d));
            if (fillsRequest(d)) fillRequest(d);
        } else {
            status.set(candidates.isEmpty()
                    ? "No shader pack found. Put a shader pack download in your shaderpacks folder and press Refresh."
                    : "Pick a shader pack, then Patch.");
        }
    }

    /** Lists the packs that need patching again, or nothing when there are none. {@code noLights}: the
     *  ones among them that show no lights until then. */
    private static void showOldPatches(List<String> names, List<String> noLights) {
        oldPatches = names;
        noLightPatches = noLights;
        wrapInto(oldPatchBox, names.isEmpty() ? ""
                : "Patched by another Luminary build, patch again: " + String.join(", ", names) + ".");
    }

    /** For a pack whose patched copy needs patching again. A copy whose GLSL is another build's shows
     *  no lights; one that only misses part of this build's patch still does, so it isn't told that. */
    private static String againNote(ShaderPackPatcher.Detection d) {
        String out = ShaderPackPatcher.outputName(d.path());
        if (oldPatches.stream().noneMatch(out::equalsIgnoreCase)) return "";
        return noLightPatches.stream().anyMatch(out::equalsIgnoreCase)
                ? " Your '" + out + "' is from another Luminary build and shows no lights: patch it again."
                : " Your '" + out + "' is from another Luminary build and lacks part of this build's patch: patch it again.";
    }

    /**
     * Why the pack can't be patched as it is, for this window's status line, so "below" points at its
     * request box. A pack holding an old patch is patched again from its download in this window's
     * list. The words are ShaderPackPatcher.whyNot's, which the key and the patch commands use too with
     * the player sent to the patcher instead, so the server can test them.
     */
    private static String whyNot(ShaderPackPatcher.Detection d) {
        return ShaderPackPatcher.whyNot(d, true, d.kind() == ShaderPackPatcher.Kind.OLD_PATCH
                ? ShaderPackPatcher.cleanSourceAmong(d, candidates) : null);
    }

    /** Whether picking this pack puts its name in the request. A pack holding an old patch is patched again
     *  from its download, not requested, and one that can't be read has nothing to send. sendRequest uses
     *  the same test, so a request filled for one pack never goes out with another pack's details. */
    private static boolean fillsRequest(ShaderPackPatcher.Detection d) {
        return !d.supported() && d.kind() != ShaderPackPatcher.Kind.UNREADABLE
                && d.kind() != ShaderPackPatcher.Kind.OLD_PATCH;
    }

    /** Puts the selected pack's name in the request, unless the player has typed their own. */
    private static void fillRequest(ShaderPackPatcher.Detection d) {
        // Cut to what the field takes, so a long file name can still be sent with its details.
        String name = PackRequests.cut(d.pack() != null ? d.pack().name() : ShaderPackPatcher.displayName(d.path()),
                PackRequests.MAX_PACK).strip();
        String typed = requestPack.get().strip();
        if (typed.isEmpty() || typed.equals(filledPack)) {
            requestPack.set(name);
            filledPack = name;
        }
    }

    private static void sendRequest() {
        if (sending) return;
        ShaderPackPatcher.Detection d = selected();
        // The selected pack's details go with the request only when the request is about it.
        boolean aboutSelected = d != null && fillsRequest(d) && requestPack.get().strip().equals(filledPack);
        Path file = aboutSelected ? d.path() : null;
        String packId = aboutSelected && d.pack() != null ? d.pack().id() : PackRequests.knownPackId(requestPack.get());
        String detail = aboutSelected ? whyNot(d) : "";
        PackRequests.Request check = new PackRequests.Request(requestPack.get(), requestVersion.get().trim(),
                requestNote.get(), "patcher", packId, "", "", "");
        String problem = PackRequests.problem(check);
        if (problem != null) {
            wrapInto(requestStatusBox, problem);
            return;
        }
        sending = true;
        wrapInto(requestStatusBox, "Sending...");
        CompletableFuture.supplyAsync(() -> file == null ? "" : PackRequests.sha1Of(file))
                .thenCompose(sha1 -> PackRequests.send(new PackRequests.Request(check.pack(), check.version(),
                        check.note(), "patcher", packId, file == null ? "" : file.getFileName().toString(), sha1, detail)))
                .exceptionally(e -> new PackRequests.Outcome(false, "Request not sent: " + e.getMessage(), ""))
                .thenAccept(o -> requestDone.set(() -> {
                    sending = false;
                    if (o.ok()) {
                        requestNote.set("");
                        Toasts.show("Pack request sent");
                    }
                    wrapInto(requestStatusBox, o.ok() ? o.message() + " " + o.url() : o.message());
                }));
    }

    /** {@code /luminary patcher refresh}: what the Refresh button does. */
    static void refreshNow() {
        RemotePatchList.refresh(true);
        refresh();
    }

    /** {@code /luminary patcher patch}: picks the pack with this file name (any case) and presses
     *  Patch. {@code replace}: a patch already at the output name is replaced without asking. */
    static void patchByName(String file, boolean replace) {
        String found = null;
        for (ShaderPackPatcher.Detection d : candidates) {
            String n = d.path().getFileName().toString();
            if (n.equalsIgnoreCase(file)) found = n;
        }
        if (found == null) {
            status.set("No shader pack called '" + file + "' in your shaderpacks folder.");
            return;
        }
        selectedPack.set(found);
        patchSelected(replace);
    }

    private static void patchSelected() {
        patchSelected(false);
    }

    /** Where the result of a patch started by the key or {@code /luminarypack patch} goes: one chat line. */
    private static java.util.function.Consumer<String> quickReport;

    /** The Patch Shader Pack key and {@code /luminary patcher patchselected}: {@link #patchPack} for
     *  the pack selected in the shader pack options, replacing an earlier patch of it. */
    public static void patchSelectedPack(java.util.function.Consumer<String> report) {
        patchPack(null, true, report);
    }

    /**
     * The Patch Shader Pack key, {@code /luminary patcher patchselected} and both forms of
     * {@code /luminarypack patch}: patches a shader pack without opening the editor or this window,
     * then turns Iris to the result, as the window's Patch does. {@code named}: the pack's file name in
     * the shaderpacks folder, or null for the pack selected in the shader pack options. When the pack
     * is already a Luminary patch, or holds an old or partial one, its own download is patched again.
     * {@code replace}: an earlier patch under the same name is replaced; without it that pack is left
     * alone and the chat line says to add replace. The selected pack always replaces, as there is
     * nowhere to ask. {@code report} gets every outcome as one short line for chat: a refusal, the wait
     * for the patch list, and the result when the patch is done. The decision itself is
     * ShaderPackPatcher.planSelected or planNamed, which a test can run without the game.
     *
     * <p>The online patch list is fetched first, once a session, as opening the window does, so a pack
     * only that list can patch is patched here too. While it is being fetched the request waits and
     * {@link #tick} starts it when the fetch is over. One request waits at a time. A fetch still
     * running after 20 seconds isn't waited for any longer: the patch starts with the list already in
     * use (the saved copy or the built-in patches), the chat line says so, and later requests don't
     * wait for that fetch either. With the online list turned off nothing is fetched and the patch
     * starts straight away. For the selected pack, with shaders turned off nothing is patched: Iris
     * still names the last pack, but it isn't in use (see ShaderPackPatcher.choosePack). A pack named
     * outright is patched with shaders off too, as the window does. Render thread only.
     */
    public static void patchPack(String named, boolean replace, java.util.function.Consumer<String> report) {
        tick();
        if (patching) {
            report.accept("A shader pack is already being patched.");
            return;
        }
        if (waitingReport != null) {
            report.accept("Still checking for new patches. The patch you asked for starts when that is done.");
            return;
        }
        if (named == null) {
            ShaderPackPatcher.Choice choice = chosenPack();
            if (!choice.ok()) {
                report.accept(choice.refusal());
                return;
            }
        } else if (!ShaderPackPatcher.validPackFile(named)) {
            report.accept(ShaderPackPatcher.PACK_NAME_HINT);
            return;
        }
        RemotePatchList.refresh(false);   // once a session; does nothing with the online list turned off
        if (RemotePatchList.fetching()) {
            if (listWaitGivenUp) {
                report.accept(LIST_TOO_SLOW);
            } else {
                waitingReport = report;
                waitingPack = named;
                waitingReplace = replace;
                waitingSince = System.nanoTime();
                report.accept("Checking for new patches first. The patch starts when that is done.");
                return;
            }
        }
        patchChosenPack(named, replace, report);
    }

    /** Ends the refusal {@code /luminarypack repatch} gives for a release the patches already loaded don't
     *  cover, as that command never checks online. */
    private static final String ONLINE_HINT = " " + ShaderPackPatcher.ONLINE_CHECK;

    /**
     * {@code /luminarypack repatch}, and the [Patch again] in the chat line about a pack another Luminary
     * build patched: patches the pack selected in the shader pack options again, as the Patch Shader Pack
     * key does, but only with the patches Luminary already has: the jar's, plus the saved copy of the
     * online patch list or the one fetched earlier this session. Nothing is fetched, so it works offline.
     * A "+ Luminary" pack is patched again from its download, an earlier patch under the same name is
     * replaced, and Iris turns to the result. Every outcome is one line for {@code report}; a release those
     * patches don't cover gets a line saying the patcher and {@code /luminarypack patch} check online.
     * Render thread only.
     */
    public static void repatchInUse(java.util.function.Consumer<String> report) {
        repatchInUse(null, report);
    }

    /**
     * {@link #repatchInUse(java.util.function.Consumer)} for the pack {@code named}, as the [Patch again]
     * in a chat line names it: patched only while it is still the pack selected in the shader pack
     * options (case ignored), as the patch turns Iris to the result. Otherwise nothing is patched and the
     * line says to select it first, so a button from an earlier line never patches some other pack.
     * {@code named} null: the pack selected, whatever it is.
     */
    public static void repatchInUse(String named, java.util.function.Consumer<String> report) {
        tick();
        if (waitingReport != null) {
            report.accept("Still checking for new patches for another patch. Try again once that patch is done.");
            return;
        }
        if (named != null) {
            ShaderPackPatcher.Choice choice = chosenPack();
            if (!choice.ok()) {
                report.accept(choice.refusal());
                return;
            }
            if (!choice.pack().equalsIgnoreCase(named)) {
                report.accept("'" + named + "' isn't the shader pack selected in your shader pack options now ('"
                        + choice.pack() + "' is), so nothing was patched. Select it there first, then patch it again.");
                return;
            }
        }
        patchChosenPack(null, true, report, ONLINE_HINT);
    }

    /** How an automatic repatch ended, once its files are written (see {@link #autoRepatch}). */
    public interface AutoRepatchResult {
        /** Patched again from {@code download}, its file name. {@code reloaded}: Iris reloaded with it. */
        void patched(String download, boolean reloaded);
        /** Not patched: {@code why}, a few words without a capital or a full stop. */
        void failed(String why);
    }

    /** Why an automatic repatch didn't start (see {@link #autoRepatch}). {@code why}: a few words without a
     *  capital or a full stop. {@code hint}: the patcher's own line when the pack itself is why (see
     *  ShaderPackPatcher.planRepatch), else null. {@code retry}: whether [Patch again] can still work
     *  (ShaderPackPatcher.patchAgainCanWork). */
    public record AutoRepatchRefusal(String why, String hint, boolean retry) {}

    /** The automatic repatch being written, and its download's file name, or null for any other
     *  patch. Render thread only. */
    private static AutoRepatchResult autoResult;
    private static String autoDownload;

    /**
     * Patches {@code pack}, the pack in use, again by itself, after ShaderBuffers found it patched by an
     * older Luminary. It goes ahead only when nothing else is being patched, {@code pack} is the pack
     * selected in the shader pack options, and ShaderPackPatcher.planRepatch allows it: a pack called
     * "X + Luminary" with an unedited download X or X.zip beside it that the patches Luminary already has
     * can patch. Nothing is fetched. Null when the patch started: {@code result} then hears how it ended,
     * once, and Iris has been turned to the result. Otherwise nothing is started and {@code result} is not
     * called; the return value says why. Render thread only.
     */
    public static AutoRepatchRefusal autoRepatch(String pack, AutoRepatchResult result) {
        tick();
        if (patching || waitingReport != null) return new AutoRepatchRefusal("another shader pack was being patched", null, true);
        ShaderPackPatcher.Choice choice = chosenPack();
        if (!choice.ok() || !choice.pack().equalsIgnoreCase(pack)) {
            return new AutoRepatchRefusal("it isn't the pack selected in the shader pack options", null, true);
        }
        ShaderPackPatcher.PackPlan plan;
        try {
            plan = ShaderPackPatcher.planRepatch(pack, ShaderPackPatcher.shaderpacksDir(),
                    net.luminary.patcher.PatchCatalog.current());
        } catch (RuntimeException e) {
            LuminaryMod.LOGGER.warn("Luminary patcher: could not check {} for a repatch", pack, e);
            return new AutoRepatchRefusal("its download couldn't be read", null, true);
        }
        if (!plan.ok()) {
            LuminaryMod.LOGGER.info("Luminary patcher: {} not patched again by itself: {}", pack, plan.refusal());
            return new AutoRepatchRefusal(plan.refusal(), plan.note(), ShaderPackPatcher.patchAgainCanWork(plan));
        }
        String download = plan.source().path().getFileName().toString();
        LuminaryMod.LOGGER.info("Luminary patcher: {} was patched by an older Luminary, patching it again from {}", pack, download);
        quickReport = null;
        autoResult = result;
        autoDownload = download;
        run(plan.source().path(), plan.source().manifest(), plan.replaces());
        return null;
    }

    /** The patch itself, once the patch list is settled. Only the pack named, or the downloads its
     *  name points to, are opened, never every pack in the folder, as this runs on the render thread. */
    private static void patchChosenPack(String named, boolean replace, java.util.function.Consumer<String> report) {
        patchChosenPack(named, replace, report, "");
    }

    /** {@link #patchChosenPack(String, boolean, java.util.function.Consumer)}, with {@code cantPatchTail}
     *  added to the line for a release the patches in use don't cover. The other refusals keep their own
     *  line, as checking online can't help them. */
    private static void patchChosenPack(String named, boolean replace, java.util.function.Consumer<String> report,
                                        String cantPatchTail) {
        if (patching) {
            report.accept("A shader pack is already being patched.");
            return;
        }
        String chosen = named;
        if (named == null) {
            // Asked again: shaders may have been turned off while the patch list was fetched.
            ShaderPackPatcher.Choice choice = chosenPack();
            if (!choice.ok()) {
                report.accept(choice.refusal());
                return;
            }
            chosen = choice.pack();
        }
        try {
            Path dir = ShaderPackPatcher.shaderpacksDir();
            List<net.luminary.patcher.PatchCatalog.Pack> catalog = net.luminary.patcher.PatchCatalog.current();
            ShaderPackPatcher.PackPlan plan = named == null ? ShaderPackPatcher.planSelected(chosen, dir, catalog)
                    : ShaderPackPatcher.planNamed(chosen, replace, dir, catalog);
            ShaderPackPatcher.Detection found = plan.found();
            if (found != null && found.kind() == ShaderPackPatcher.Kind.OLD_PATCH) {
                LuminaryMod.LOGGER.info("Luminary patcher: {} needs patching again ({}), {}", found.path().getFileName(),
                        found.reason(), plan.source() == null ? "and no download of it is beside it"
                                : "from " + plan.source().path().getFileName());
            }
            if (plan.verdict() == ShaderPackPatcher.Verdict.CANT_PATCH) {
                LuminaryMod.LOGGER.warn("Luminary patcher: {} can't be patched ({}: {})", found.path().getFileName(),
                        found.kind().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '), found.reason());
            } else if (!plan.ok() && plan.verdict() != ShaderPackPatcher.Verdict.NEEDS_DOWNLOAD) {
                LuminaryMod.LOGGER.info("Luminary patcher: {} not patched ({})", chosen,
                        plan.verdict().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
            }
            if (!plan.ok()) {
                String line = plan.refusal();
                if (plan.verdict() == ShaderPackPatcher.Verdict.CANT_PATCH && !cantPatchTail.isEmpty()
                        && found != null && found.kind() == ShaderPackPatcher.Kind.UNSUPPORTED) {
                    line = (line.endsWith(".") ? line : line + ".") + cantPatchTail;
                }
                report.accept(line);
                return;
            }
            if (plan.note() != null) report.accept(plan.note());
            quickReport = report;
            autoResult = null;
            run(plan.source().path(), plan.source().manifest(), plan.replaces());
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary patcher: could not start the patch", e);
            report.accept("Patch failed: " + e.getMessage());
        }
    }

    /** The shader pack chosen in the shader pack options, or why there is none to patch. Shaders must
     *  be on: Iris keeps the last pack's name while they are off, but that pack isn't in use then. The
     *  decision is ShaderPackPatcher.choosePack; this only reads Iris. A call Iris
     *  refuses counts as shaders on, as in {@link #shadersOn}, and as no name. */
    private static ShaderPackPatcher.Choice chosenPack() {
        if (!net.luminary.util.Env.isModLoaded("iris")) return ShaderPackPatcher.choosePack(false, false, null, null);
        boolean on = true;
        String config = null;
        String current = null;
        try {
            on = net.irisshaders.iris.Iris.getIrisConfig().areShadersEnabled();
        } catch (Throwable ignored) {
        }
        try {
            config = net.irisshaders.iris.Iris.getIrisConfig().getShaderPackName().orElse(null);
        } catch (Throwable ignored) {
        }
        try {
            current = net.irisshaders.iris.Iris.getCurrentPackName();
        } catch (Throwable ignored) {
        }
        return ShaderPackPatcher.choosePack(true, on, config, current);
    }

    private static void patchSelected(boolean replaceWithoutAsking) {
        tick();
        if (patching) {
            LuminaryMod.LOGGER.debug("Luminary patcher: Patch pressed while a patch is still running, ignored");
            return;
        }
        if (selected() == null) {
            LuminaryMod.LOGGER.debug("Luminary patcher: Patch pressed with no pack selected");
            status.set("Select a pack first.");
            return;
        }
        try {
            // Read again: the file may have changed since the list was made.
            ShaderPackPatcher.Detection found = ShaderPackPatcher.detect(selected().path());
            // A pack holding an old or partial patch is patched again from its own download: one that
            // pairs with it by name, else the same pack and release from this window's list. The download
            // is read again too. Without one the status says the pack's own download is needed.
            if (found.kind() == ShaderPackPatcher.Kind.OLD_PATCH) {
                ShaderPackPatcher.Detection clean = ShaderPackPatcher.cleanSourceAmong(found, candidates);
                if (clean == null) {
                    LuminaryMod.LOGGER.info("Luminary patcher: {} needs patching again ({}), and no download of it is listed",
                            found.path().getFileName(), found.reason());
                    status.set(ShaderPackPatcher.oldPatchLine(found, null));
                    return;
                }
                LuminaryMod.LOGGER.debug("Luminary patcher: {} needs patching again, from {}", found.path().getFileName(),
                        clean.path().getFileName());
                found = ShaderPackPatcher.detect(clean.path());
            }
            Path source = found.path();
            if (!found.supported()) {
                LuminaryMod.LOGGER.warn("Luminary patcher: {} can't be patched ({}: {})", source.getFileName(),
                        found.kind().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '), found.reason());
                status.set(whyNot(found));
                return;
            }
            ShaderPackPatcher.Manifest m = found.manifest();
            LuminaryMod.LOGGER.debug("Luminary patcher: {} is {} {} ({})", source.getFileName(), found.pack().name(), m.name(), m.origin());
            Path out = ShaderPackPatcher.shaderpacksDir().resolve(ShaderPackPatcher.outputName(source));
            // Asks whenever a pack under the output name is already there, on every version. Its
            // contents aren't compared, so an up-to-date patch is asked about too.
            boolean exists = Files.exists(out);
            LuminaryMod.LOGGER.debug("Luminary patcher: {} -> {} ({})", source.getFileName(), out,
                    exists ? "already there, asking before replacing it" : "no pack by that name yet");
            if (exists && !replaceWithoutAsking) {
                askToReplace(source, m, out);
            } else {
                run(source, m, exists);
            }
        } catch (Exception e) {
            LuminaryMod.LOGGER.warn("Luminary patcher: could not start the patch", e);
            status.set("Patch failed: " + e.getMessage());
        }
    }

    /** Asks in this window, under the Patch button, so no game screen can hide the question. */
    private static void askToReplace(Path source, ShaderPackPatcher.Manifest m, Path out) {
        clearAsk();
        String name = out.getFileName().toString();
        askRow.add(Button.of("Replace").onClick(() -> {
            clearAsk();
            LuminaryMod.LOGGER.debug("Luminary patcher: Replace pressed, patching over {}", name);
            run(source, m, Files.exists(out));   // the old pack may have gone since the question
        }));
        askRow.add(Button.of("Cancel").onClick(() -> {
            clearAsk();
            LuminaryMod.LOGGER.debug("Luminary patcher: Cancel pressed, {} kept, not patched", name);
            status.set("Not patched. The existing pack is kept.");
        }));
        asking = name;
        status.set(name + " already exists. Replace it?");
        if (isShown()) PaneWindows.keepOnScreen(window);
    }

    /** Takes the question away without an answer. Logged at debug, so a report can tell it from Cancel. */
    private static void dropQuestion(String why) {
        if (asking != null) {
            LuminaryMod.LOGGER.debug("Luminary patcher: no answer about {} ({}), not patched", asking, why);
        }
        clearAsk();
    }

    private static void clearAsk() {
        asking = null;
        if (askRow != null) askRow.clearChildren();
    }

    /** {@code replacing}: an earlier patch under the same name was there and the player confirmed
     *  replacing it. The status and toast say which, so a missing prompt can be told apart from
     *  a patch that never ran.
     *
     *  The files are written on a worker thread; Iris is reloaded on the render thread. */
    private static void run(Path source, ShaderPackPatcher.Manifest m, boolean replacing) {
        clearAsk();   // a row left from an earlier Patch press can't be answered mid-patch
        patching = true;
        status.set("Patching...");
        addShutdownHook();
        Thread t = new Thread(() -> {
            ShaderPackPatcher.Result result;
            try {
                result = ShaderPackPatcher.patch(source, m);
            } catch (Throwable e) {   // patch() reports its own I/O failures; this is anything else
                LuminaryMod.LOGGER.warn("Luminary patcher: patch stopped", e);
                result = new ShaderPackPatcher.Result(false, source.getFileName().toString(), List.of(e.toString()));
            }
            // Logged here, so the outcome is in the log even if the game closes before the next tick.
            // A game that quits while the files are still being written waits for them (see
            // addShutdownHook), but logging may already have stopped by then and this line is lost;
            // a pack with no ".partial" beside it is the record in that case.
            if (result.ok()) {
                // With the summary, which names the patch used (built-in or online) and its patch version.
                LuminaryMod.LOGGER.info("Luminary patcher: {}{}: {}", replacing ? "Replaced " : "Created ", result.packName(),
                        String.join("; ", result.messages()));
            } else {
                LuminaryMod.LOGGER.warn("Luminary patcher: patch failed");
                for (String msg : result.messages()) LuminaryMod.LOGGER.warn("Luminary patcher: {}", msg);
            }
            ShaderPackPatcher.Result r = result;
            finished.set(() -> finish(r, replacing));
        }, "Luminary patcher");
        t.setDaemon(true);
        worker = t;
        t.start();
    }

    /** Quitting the game ends every other thread mid-write, which could leave a half-copied pack, so
     *  the game waits for a running patch (a few seconds at most) before it closes. */
    private static void addShutdownHook() {
        if (shutdownHookAdded) return;
        shutdownHookAdded = true;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                Thread t = worker;
                if (t == null || !t.isAlive()) return;
                try {
                    t.join(15_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "Luminary patcher shutdown"));
        } catch (IllegalStateException ignored) {   // already shutting down
        }
    }

    private static void finish(ShaderPackPatcher.Result r, boolean replacing) {
        patching = false;
        worker = null;
        java.util.function.Consumer<String> report = quickReport;
        quickReport = null;
        AutoRepatchResult auto = autoResult;
        String autoFrom = autoDownload;
        autoResult = null;
        autoDownload = null;
        if (!r.ok()) {
            String why = r.messages().isEmpty() ? "unknown" : r.messages().get(0);
            status.set("Failed: " + why);
            Toasts.show("Patch failed. See the log.");
            if (report != null) report.accept("Patch failed: " + why);
            if (auto != null) auto.failed("the patch failed (" + why + ")");
            return;
        }
        String done = (replacing ? "Replaced " : "Created ") + r.packName();
        Toasts.show(done);
        List<String> stillOld = new ArrayList<>(oldPatches);
        stillOld.removeIf(n -> n.equalsIgnoreCase(r.packName()));   // Windows folders ignore case
        List<String> stillDark = new ArrayList<>(noLightPatches);
        stillDark.removeIf(n -> n.equalsIgnoreCase(r.packName()));
        showOldPatches(stillOld, stillDark);
        LuminaryPaneEditor.refreshSubsurfaceStatus();
        if (applyWithIris(r.packName())) {
            LuminaryPaneEditor.refreshSubsurfaceStatus();
            status.set(done + ". Iris reloaded with it.");
            if (report != null) report.accept(done + (shadersOn() ? ", now in use."
                    : ", now selected. Shaders are off: turn them on to use it."));
            if (auto != null) auto.patched(autoFrom, true);
        } else {
            status.set(done + ". Select it in your shader pack options.");
            if (report != null) report.accept(done + ". Select it in your shader pack options.");
            if (auto != null) auto.patched(autoFrom, false);
        }
    }

    /** What the Subsurface setting still needs from the shader pack, or "" when it has everything.
     *  Pane labels don't wrap, so these stay short enough not to widen the editor. */
    public static String subsurfaceStatus() {
//? if >=26.2 {
        /*if (!net.luminary.compat.Backend.isOpenGl()) return "Needs OpenGL. Set Graphics API to Default.";
*///?}
        if (!net.luminary.util.Env.isModLoaded("iris")) return "Needs Iris with a patched shader pack.";
        try {
            if (!net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse()) return "Turn on a patched pack to see this.";
            String pack = net.irisshaders.iris.Iris.getCurrentPackName();
            if (pack == null || pack.isEmpty()) return "Turn on a patched pack to see this.";
            return switch (ShaderPackPatcher.subsurfaceOf(net.irisshaders.iris.Iris.getShaderpacksDirectory().resolve(pack))) {
                case READY -> "";
                case OLD_PATCH -> "Old patch. Patch it again on the Global tab.";
                case NOT_PATCHED -> "Needs a patched pack that supports this.";
                case NOT_LISTED -> "Can't tell: the patch list lacks this patch.";
                case UNREADABLE -> "Couldn't read this pack to check it.";
            };
        } catch (Throwable t) {
            return "Needs Iris with a patched shader pack.";
        }
    }

    /** Changes when the active pack or the patch list does, so the status is only worked out again when it
     *  could differ. */
    public static String activePackKey() {
        if (!net.luminary.util.Env.isModLoaded("iris")) return "";
        try {
            return RemotePatchList.generation() + ":" + net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse()
                    + ":" + net.irisshaders.iris.Iris.getCurrentPackName();
        } catch (Throwable t) {
            return "";
        }
    }

    /** Whether Iris has a shader pack in use, so a chat line doesn't say the new pack is in use while
     *  shaders are turned off. Unknown counts as on. */
    private static boolean shadersOn() {
        try {
            return net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse();
        } catch (Throwable t) {
            return true;
        }
    }

    /** Point Iris at the new pack and reload. Direct calls, guarded so a missing or
     *  reshaped Iris degrades to "select it yourself" instead of crashing. */
    private static boolean applyWithIris(String packName) {
        if (!net.luminary.util.Env.isModLoaded("iris")) return false;
        try {
            net.irisshaders.iris.config.IrisConfig config = net.irisshaders.iris.Iris.getIrisConfig();
            config.setShaderPackName(packName);
            config.save();
            net.irisshaders.iris.Iris.reload();
            return true;
        } catch (Throwable t) {
            LuminaryMod.LOGGER.warn("Luminary patcher: Iris reload failed", t);
            return false;
        }
    }
}

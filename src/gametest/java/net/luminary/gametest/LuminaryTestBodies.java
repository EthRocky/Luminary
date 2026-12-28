package net.luminary.gametest;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.luminary.api.LuminaryLights;
import net.luminary.group.LightGroupManager;
import net.luminary.io.ImportExportManager;
import net.luminary.light.LightManager;
import net.luminary.light.LightNames;
import net.luminary.light.LuminaryLight;
import net.luminary.network.LuminaryPackets;
import net.luminary.network.LuminaryProtocol;
import net.luminary.network.packets.ClientActionS2CPacket;
import net.luminary.network.packets.ClientSettingsC2SPacket;
import net.luminary.network.packets.HelloC2SPacket;
import net.luminary.palette.ColourPalette;
import net.luminary.palette.PaletteManager;
import net.luminary.patcher.PatchCatalog;
import net.luminary.patcher.PatchListParser;
import net.luminary.patcher.PatchSigning;
import net.luminary.patcher.RemotePatchList;
import net.luminary.patcher.ShaderPackPatcher;
import net.luminary.preset.PresetManager;
import net.luminary.projector.ProjectorAssets;
import net.luminary.render.shadow.GlassShareMath;
import net.luminary.render.shadow.ShadowManager;
import net.luminary.render.shadow.ShadowMapBudget;
import net.luminary.render.shadow.ShadowQuality;
import net.luminary.scene.LuminaryScene;
import net.luminary.scene.SceneManager;
import net.luminary.util.Env;
import net.luminary.util.KelvinConverter;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The bodies of Luminary's game tests, the same on every loader and version. LuminaryGameTests hands
 * them to Fabric and to NeoForge before 1.21.5; LuminaryGameTestMod registers {@link #TESTS} on
 * NeoForge from 1.21.5. A body fails by throwing, which every game test runner reports as a failed
 * test, and passes by calling {@code succeed()}.
 * <p>
 * The game test server is shared by every test and so is Luminary's state, so each body names its own
 * lights, scenes, groups, palettes and files, removes them again in a {@code finally}, and takes its mock
 * players out of the player list. A body runs to its end in one go on the server thread, so no other
 * test changes anything while it runs.
 * <p>
 * The root build's gametestSummary counts the {@code TESTS.put} lines below to know how many tests each
 * node must report, so a new test needs its line here and its method in LuminaryGameTests.
 */
public final class LuminaryTestBodies {

    private LuminaryTestBodies() {}

    /** The test mod's id, the namespace of its tests and of its structure. */
    public static final String NAMESPACE = "luminary_gametest";

    /** Every test by name, for the loaders that register tests by hand. */
    public static final Map<String, Consumer<GameTestHelper>> TESTS = new LinkedHashMap<>();
    static {
        TESTS.put("fancy_turns_on_glass_tint", LuminaryTestBodies::fancyTurnsOnGlassTint);
        TESTS.put("shadowquality_command", LuminaryTestBodies::shadowQualityCommand);
        TESTS.put("patchselected_needs_a_player", LuminaryTestBodies::patchSelectedNeedsAPlayer);
        TESTS.put("patchselected_needs_a_matched_client", LuminaryTestBodies::patchSelectedNeedsAMatchedClient);
        TESTS.put("patchselected_forwards_to_the_client", LuminaryTestBodies::patchSelectedForwardsToTheClient);
        TESTS.put("patchselected_is_op_only", LuminaryTestBodies::patchSelectedIsOpOnly);
        TESTS.put("light_tags", LuminaryTestBodies::lightTags);
        TESTS.put("light_tag_rules", LuminaryTestBodies::lightTagRules);
        TESTS.put("fancy_tier_keeps_its_limits", LuminaryTestBodies::fancyTierKeepsItsLimits);
        TESTS.put("scene_rename", LuminaryTestBodies::sceneRename);
        TESTS.put("scene_info", LuminaryTestBodies::sceneInfo);
        TESTS.put("scene_copy", LuminaryTestBodies::sceneCopy);
        TESTS.put("group_info", LuminaryTestBodies::groupInfo);
        TESTS.put("group_on_off", LuminaryTestBodies::groupOnOff);
        TESTS.put("group_delete", LuminaryTestBodies::groupDelete);
        TESTS.put("group_setkelvin", LuminaryTestBodies::groupSetKelvin);
        TESTS.put("light_info_all", LuminaryTestBodies::lightInfoAll);
        TESTS.put("light_solo_query", LuminaryTestBodies::lightSoloQuery);
        TESTS.put("light_fadeorigin", LuminaryTestBodies::lightFadeOrigin);
        TESTS.put("palette_setcolor", LuminaryTestBodies::paletteSetColor);
        TESTS.put("palette_rename", LuminaryTestBodies::paletteRename);
        TESTS.put("preset_info", LuminaryTestBodies::presetInfo);
        TESTS.put("export_list", LuminaryTestBodies::exportList);
        TESTS.put("export_delete", LuminaryTestBodies::exportDelete);
        TESTS.put("projector_removegobo", LuminaryTestBodies::projectorRemoveGobo);
        TESTS.put("new_commands_need_an_operator", LuminaryTestBodies::newCommandsNeedAnOperator);
        TESTS.put("patch_key_needs_shaders_on", LuminaryTestBodies::patchKeyNeedsShadersOn);
        TESTS.put("patch_list_windows_paths", LuminaryTestBodies::patchListWindowsPaths);
        TESTS.put("half_patched_packs", LuminaryTestBodies::halfPatchedPacks);
        TESTS.put("unknown_pack_wording", LuminaryTestBodies::unknownPackWording);
        TESTS.put("built_in_packs", LuminaryTestBodies::builtInPacks);
        TESTS.put("saved_patch_list_location", LuminaryTestBodies::savedPatchListLocation);
        TESTS.put("photon_pane_tint", LuminaryTestBodies::photonPaneTint);
        TESTS.put("glass_share_rule", LuminaryTestBodies::glassShareRule);
        TESTS.put("photon_glass_share", LuminaryTestBodies::photonGlassShare);
        TESTS.put("photon_gobo_beam", LuminaryTestBodies::photonGoboBeam);
        TESTS.put("photon_seed_beside_glass", LuminaryTestBodies::photonSeedBesideGlass);
        TESTS.put("shadow_slots_full", LuminaryTestBodies::shadowSlotsFull);
        TESTS.put("saved_list_older_than_jar", LuminaryTestBodies::savedListOlderThanJar);
        TESTS.put("named_pack_patch", LuminaryTestBodies::namedPackPatch);
        TESTS.put("patcher_patch_forwards_to_the_client", LuminaryTestBodies::patcherPatchForwardsToTheClient);
        TESTS.put("non_photon_packs_have_no_light_shadows", LuminaryTestBodies::nonPhotonPacksHaveNoLightShadows);
        TESTS.put("shadow_slots_nearest_first", LuminaryTestBodies::shadowSlotsNearestFirst);
        TESTS.put("shadow_slot_counts", LuminaryTestBodies::shadowSlotCounts);
        TESTS.put("pane_toggle_key_is_free", LuminaryTestBodies::paneToggleKeyIsFree);
        TESTS.put("light_cleargroup_and_wording", LuminaryTestBodies::lightClearGroupAndWording);
        TESTS.put("scene_sequence_saved", LuminaryTestBodies::sceneSequenceSaved);
        TESTS.put("default_keys_are_free", LuminaryTestBodies::defaultKeysAreFree);
        TESTS.put("setbrightness_parks_the_animation", LuminaryTestBodies::setBrightnessParksTheAnimation);
        TESTS.put("presets_and_keys_take_base_settings", LuminaryTestBodies::presetsAndKeysTakeBaseSettings);
        TESTS.put("light_restore", LuminaryTestBodies::lightRestore);
        TESTS.put("scene_restore", LuminaryTestBodies::sceneRestore);
        TESTS.put("list_replies_line_by_line", LuminaryTestBodies::listRepliesLineByLine);
        TESTS.put("projector_create_aim_wording", LuminaryTestBodies::projectorCreateAimWording);
        TESTS.put("mismatch_lines_say_which_side_is_older", LuminaryTestBodies::mismatchLinesSayWhichSideIsOlder);
        TESTS.put("signed_patch_release", LuminaryTestBodies::signedPatchRelease);
        TESTS.put("tampered_patch_release", LuminaryTestBodies::tamperedPatchRelease);
        TESTS.put("patch_list_library_and_version", LuminaryTestBodies::patchListLibraryAndVersion);
        TESTS.put("old_list_releases_get_library", LuminaryTestBodies::oldListReleasesGetLibrary);
        TESTS.put("pack_argument", LuminaryTestBodies::packArgument);
        TESTS.put("auto_repatch_plan", LuminaryTestBodies::autoRepatchPlan);
        TESTS.put("older_release_patch_again", LuminaryTestBodies::olderReleasePatchAgain);
        TESTS.put("closest_release_wording", LuminaryTestBodies::closestReleaseWording);
        TESTS.put("light_dimension_from_source", LuminaryTestBodies::lightDimensionFromSource);
        TESTS.put("light_dimension_save_round_trip", LuminaryTestBodies::lightDimensionSaveRoundTrip);
        TESTS.put("light_dimension_sync", LuminaryTestBodies::lightDimensionSync);
        TESTS.put("light_dimension_resync", LuminaryTestBodies::lightDimensionResync);
        TESTS.put("attached_light_follows_entity", LuminaryTestBodies::attachedLightFollowsEntity);
        TESTS.put("headlamp_offset_turns_with_facing", LuminaryTestBodies::headlampOffsetTurnsWithFacing);
        TESTS.put("import_keeps_dimension", LuminaryTestBodies::importKeepsDimension);
        TESTS.put("scene_template_keeps_dimension", LuminaryTestBodies::sceneTemplateKeepsDimension);
        TESTS.put("light_remove_position_here_and_addnote", LuminaryTestBodies::lightRemovePositionHereAndAddNote);
        TESTS.put("editor_control_commands", LuminaryTestBodies::editorControlCommands);
    }

    // ---- the tests

    /** Fancy is the first tier where stained glass tints the light; Off and Fast leave the tint off. Fast
     *  still lets glass cast its plain (1 - alpha) shadow, and Off casts none. */
    public static void fancyTurnsOnGlassTint(GameTestHelper helper) {
        check(ShadowQuality.FANCY.coloredShadows, "Fancy must turn the glass tint on");
        check(ShadowQuality.ULTRA.coloredShadows && ShadowQuality.EXTREME.coloredShadows,
                "Ultra and Extreme must keep the glass tint on");
        check(!ShadowQuality.OFF.coloredShadows && !ShadowQuality.FAST.coloredShadows,
                "Off and Fast must leave the glass tint off");
        for (ShadowQuality q : ShadowQuality.values()) {
            check(q.glassShadows == (q != ShadowQuality.OFF), q + (q.glassShadows ? " casts" : " casts no") + " glass shadows");
        }
        check(ShadowQuality.FAST.maxTranslucent > 0, "Fast collects no glass, so its plain glass shadow never shows");
        // Besides the tint, Fancy has these maps, range and caster limits.
        check(ShadowQuality.FANCY.resolution == 1024 && ShadowQuality.FANCY.blockRangeCap == 32
                        && ShadowQuality.FANCY.maxSpotCasters == 12 && ShadowQuality.FANCY.maxPointCasters == 4,
                "Fancy's maps, range or caster limits changed");
        // /luminary shadowquality sends the level's name and returns its place in this list; the
        // client picks the tier whose name matches, ignoring case.
        String[] levels = {"off", "fast", "fancy", "ultra", "extreme"};
        check(ShadowQuality.values().length == levels.length, "the command's levels and the tiers differ");
        for (int i = 0; i < levels.length; i++) {
            check(ShadowQuality.values()[i].name().equalsIgnoreCase(levels[i]),
                    "tier " + i + " is " + ShadowQuality.values()[i] + ", the command calls it " + levels[i]);
        }
        helper.succeed();
    }

    /** /luminary shadowquality fancy reaches a matched client and is what a get then says. */
    public static void shadowQualityCommand(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = joinMockPlayer(helper);
        try {
            hello(player);
            report(player, Map.of("shadowquality", "fast", "glasstint", "1.000"));
            Feedback out = new Feedback();
            CommandSourceStack source = op(player.createCommandSourceStack()).withSource(out);
            check(run(source, "luminary shadowquality") == 1, "a get of fast should return 1: " + out);
            check(run(source, "luminary shadowquality fancy") == 1, "setting fancy failed: " + out);
            check(run(source, "luminary shadowquality") == 2, "a get after setting fancy should return 2: " + out);
            check(clientWasAsked(player, "shadowquality", "fancy"), "the client was not asked to switch to fancy");
            check(run(source, "luminary shadowquality shiny") == 0, "an unknown level was taken");
        } finally {
            leave(server, player);
        }
        helper.succeed();
    }

    /** patchselected changes one player's screen, so the console can't run it. */
    public static void patchSelectedNeedsAPlayer(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack console = helper.getLevel().getServer().createCommandSourceStack().withSource(out);
        check(run(console, "luminary patcher patchselected") == 0, "the console ran patchselected: " + out);
        check(out.contains("needs a player"), "the console was not told it needs a player: " + out);
        helper.succeed();
    }

    /** A player whose client never said hello (no Luminary, or another version) is refused. */
    public static void patchSelectedNeedsAMatchedClient(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = joinMockPlayer(helper);
        try {
            Feedback out = new Feedback();
            CommandSourceStack source = op(player.createCommandSourceStack()).withSource(out);
            check(run(source, "luminary patcher patchselected") == 0, "an unmatched client was sent patchselected: " + out);
            check(out.contains("doesn't match"), "the refusal does not say the versions don't match: " + out);
        } finally {
            leave(server, player);
        }
        helper.succeed();
    }

    /** From a matched player, patchselected succeeds. Typed by the player it forwards patcher/patchselected;
     *  run for the player by anything else it forwards patcher/ask:patchselected, so their game asks first. */
    public static void patchSelectedForwardsToTheClient(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = joinMockPlayer(helper);
        try {
            hello(player);
            // Typed by the player: the player's own source, so the action goes as it is. Its reply goes
            // to the player's chat, so only the result and the action are checked here.
            CommandSourceStack own = op(player.createCommandSourceStack());
            check(run(own, "luminary patcher patchselected") == 1, "patchselected typed by the player failed");
            check(clientWasAsked(player, "patcher", "patchselected"), "the client action patcher/patchselected was not sent");
            // Run for the player by something else (as execute as, a function or another operator do).
            Feedback out = new Feedback();
            CommandSourceStack other = op(player.createCommandSourceStack()).withSource(out);
            check(run(other, "luminary patcher patchselected") == 1, "patchselected run for the player failed: " + out);
            check(out.contains("confirm it in chat"), "unexpected reply: " + out);
            check(clientWasAsked(player, "patcher", "ask:patchselected"), "the client action patcher/ask:patchselected was not sent");
        } finally {
            leave(server, player);
        }
        helper.succeed();
    }

    /** Like all of /luminary, patchselected needs permission level 2. */
    public static void patchSelectedIsOpOnly(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = joinMockPlayer(helper);
        try {
            hello(player);
            CommandSourceStack source = notOp(player.createCommandSourceStack()).withSource(new Feedback());
            check(run(source, "luminary patcher patchselected") == REFUSED, "a player without permission ran patchselected");
        } finally {
            leave(server, player);
        }
        helper.succeed();
    }

    /** settag, list tag and cleartag, and the tags in info. */
    public static void lightTags(GameTestHelper helper) {
        check(LightManager.get() != null, "no light manager: Luminary's server start hook did not run");
        Feedback out = new Feedback();
        CommandSourceStack source = helper.getLevel().getServer().createCommandSourceStack().withSource(out);
        String a = unique("gt_tags_a"), b = unique("gt_tags_b"), key = unique("gt_scene");
        try {
            check(run(source, "luminary light create " + a) == 1, "creating " + a + " failed: " + out);
            check(run(source, "luminary light create " + b) == 1, "creating " + b + " failed: " + out);
            check(run(source, "luminary light settag " + a + " " + key + " \"act 2\"") == 1, "settag failed: " + out);
            check(run(source, "luminary light settag " + b + " " + key + " act 3") == 1, "settag failed: " + out);
            check("act 2".equals(tag(a, key)), "quotes around a whole value should come off, got " + tag(a, key));
            check("act 3".equals(tag(b, key)), "an unquoted value with a space should be kept whole, got " + tag(b, key));
            check(run(source, "luminary light list tag " + key) == 2, "list tag <key> should find both lights: " + out);
            check(run(source, "luminary light list tag " + key + " act 2") == 1, "list tag <key> <value> should find one: " + out);
            check(run(source, "luminary light list tag " + key + " \"act 2\"") == 1, "a quoted value should match too: " + out);
            out.clear();
            check(run(source, "luminary light info " + a) == 1, "info failed: " + out);
            check(out.contains("tags=" + key + "=act 2"), "info does not show the tag: " + out);
            check(run(source, "luminary light cleartag " + a + " " + key) == 1, "cleartag failed: " + out);
            check(tag(a, key) == null, "cleartag left the tag");
            check(run(source, "luminary light cleartag " + a + " " + key) == 0, "clearing a missing tag should fail");
            check(run(source, "luminary light list tag " + key) == 1, "list tag should only find the other light now: " + out);
        } finally {
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
        }
        helper.succeed();
    }

    /** Locked lights still take tags; missing lights, too long keys and values and a 257th tag are refused. */
    public static void lightTagRules(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = helper.getLevel().getServer().createCommandSourceStack().withSource(out);
        String light = unique("gt_tag_rules");
        try {
            check(run(source, "luminary light create " + light) == 1, "creating " + light + " failed: " + out);
            check(run(source, "luminary light lock " + light) == 1, "lock failed: " + out);
            check(run(source, "luminary light settag " + light + " owner stage_left") == 1,
                    "a locked light refused a tag: " + out);
            check(run(source, "luminary light settag gt_no_such_light owner x") == 0, "a missing light took a tag");
            String tooLong = "k".repeat(LuminaryProtocol.MAX_TAG + 1);
            check(run(source, "luminary light settag " + light + " " + tooLong + " v") == 0, "a key over the limit was taken");
            check(run(source, "luminary light settag " + light + " k " + tooLong) == 0, "a value over the limit was taken");
            // At most 256 tags a light (LightCommands.MAX_TAGS); one it has already can still change.
            for (int i = 1; i < 256; i++) {
                check(run(source, "luminary light settag " + light + " t" + i + " v") == 1, "tag " + i + " was refused: " + out);
            }
            check(tags(light) == 256, "expected 256 tags, found " + tags(light));
            check(run(source, "luminary light settag " + light + " t256 v") == 0, "a 257th tag was taken");
            check(run(source, "luminary light settag " + light + " owner stage_right") == 1,
                    "changing a tag the light has failed at the limit: " + out);
        } finally {
            run(source, "luminary light delete " + light);
        }
        helper.succeed();
    }

    /**
     * Fancy turns the glass tint on, with the map, range, cutout, caster, occluder, glass and video memory
     * limits below. ShadowQuality is a client class, but it is plain data (an enum of numbers, with no
     * imports and nothing that touches the client), so the dedicated test server can load it.
     */
    public static void fancyTierKeepsItsLimits(GameTestHelper helper) {
        ShadowQuality fancy = ShadowQuality.FANCY;
        check(fancy.coloredShadows, "Fancy must tint the light that passes through stained glass");
        check(fancy.resolution == 1024, "Fancy's shadow maps should be 1024 pixels, not " + fancy.resolution);
        check(fancy.blockRangeCap == 32, "Fancy should scan blocks to 32, not " + fancy.blockRangeCap);
        check(fancy.cutout && fancy.maxCutout == 4000,
                "Fancy should draw up to 4000 cutout blocks, not " + (fancy.cutout ? fancy.maxCutout : 0));
        check(fancy.maxSpotCasters == 12, "Fancy should allow 12 spot casters, not " + fancy.maxSpotCasters);
        check(fancy.maxPointCasters == 4, "Fancy should allow 4 point casters, not " + fancy.maxPointCasters);
        check(fancy.maxOccluders == 12000, "Fancy should collect up to 12000 occluders, not " + fancy.maxOccluders);
        check(fancy.glassShadows && fancy.maxTranslucent == 4000,
                "Fancy should collect up to 4000 glass blocks, not " + (fancy.glassShadows ? fancy.maxTranslucent : 0));
        check(fancy.vramBudgetMiB == 128, "Fancy's shadow maps should take up to 128 MiB, not " + fancy.vramBudgetMiB);
        check(fancy.pointResolution() == 1024, "Fancy's point faces should be 1024 pixels, not " + fancy.pointResolution());
        helper.succeed();
    }

    /** scene rename takes a new name and a change of case, refuses another scene's name and a name a
     *  command can't type, and keeps the scene's id, so the sequence still holds it. scene create
     *  refuses such a name too. */
    public static void sceneRename(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String first = unique("gt_rename_scene"), other = unique("gt_rename_other"), renamed = unique("gt_rename_new");
        String bad = tooLongName();
        try {
            must(source, out, "luminary scene create " + first);
            must(source, out, "luminary scene create " + other);
            UUID id = scene(first).getId();
            must(source, out, "luminary scene sequence add " + first);
            expect(source, out, "luminary scene rename " + first + " " + other, 0, "a rename to another scene's name was taken");
            expect(source, out, "luminary scene rename " + first + " " + bad, 0, "a rename to a name a command can't type was taken");
            String upper = first.toUpperCase(Locale.ROOT);
            must(source, out, "luminary scene rename " + first + " " + upper);
            check(upper.equals(sceneById(id).getName()), "a rename that only changes case did not take: " + sceneById(id).getName());
            must(source, out, "luminary scene rename " + upper + " " + renamed);
            check(renamed.equals(sceneById(id).getName()), "the scene is called " + sceneById(id).getName() + ", not " + renamed);
            check(SceneManager.get().findByName(first).isEmpty(), "the old name still finds a scene");
            check(SceneManager.get().getSequence().contains(id), "the renamed scene left the sequence");
            expect(source, out, "luminary scene rename " + unique("gt_no_scene") + " " + unique("gt_rename_none"), 0,
                    "a scene that does not exist was renamed");
            expect(source, out, "luminary scene create " + bad, 0, "scene create took a name a command can't type");
            check(SceneManager.get().findByName(bad).isEmpty(), "scene create made a scene with a name a command can't type");
        } finally {
            run(source, "luminary scene delete " + renamed);   // deleting a scene also takes it out of the sequence
            run(source, "luminary scene delete " + first);
            run(source, "luminary scene delete " + other);
            run(source, "luminary scene delete " + bad);
        }
        helper.succeed();
    }

    /** scene info returns how many lights the scene has, names them, and shows a member whose light is gone
     *  as missing. */
    public static void sceneInfo(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String scene = unique("gt_info_scene"), a = unique("gt_info_first"), b = unique("gt_info_second");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + b);
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene addlight " + scene + " " + a);
            must(source, out, "luminary scene addlight " + scene + " " + b);
            out.clear();
            expect(source, out, "luminary scene info " + scene, 2, "scene info should return how many lights the scene has");
            check(out.contains(scene) && out.contains(a) && out.contains(b), "scene info does not name the scene and its lights: " + out);
            must(source, out, "luminary light delete " + b);   // the scene still lists it
            out.clear();
            int result = run(source, "luminary scene info " + scene);
            check(result > 0, "scene info returned " + result + " once a member's light was gone: " + out);
            check(out.containsIgnoringCase("missing"), "a member whose light is gone is not shown as missing: " + out);
            expect(source, out, "luminary scene info " + unique("gt_no_scene"), 0, "scene info found a scene that does not exist");
        } finally {
            run(source, "luminary scene delete " + scene);
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
        }
        helper.succeed();
    }

    /** scene copy without a name makes <scene>_copy; with one it takes that name, under the same
     *  rules as rename. Each copy holds the original's lights, and the lights list the copy. */
    public static void sceneCopy(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String original = unique("gt_copy_scene"), named = unique("gt_copy_named"), a = unique("gt_copy_light");
        String defaultCopy = original + "_copy";
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary scene create " + original);
            must(source, out, "luminary scene addlight " + original + " " + a);
            UUID lightId = light(a).getId();
            must(source, out, "luminary scene copy " + original);
            LuminaryScene copy = scene(defaultCopy);
            check(copy.getLightIds().equals(List.of(lightId)), "the copy does not hold the original's light: " + copy.getLightIds());
            check(light(a).getSceneIds().contains(copy.getId()), "the light does not list the copy");
            must(source, out, "luminary scene copy " + original + " " + named);
            LuminaryScene namedCopy = scene(named);
            check(!namedCopy.getId().equals(scene(original).getId()), "the named copy is the original");
            check(namedCopy.getLightIds().equals(List.of(lightId)), "the named copy does not hold the original's light: " + namedCopy.getLightIds());
            check(light(a).getSceneIds().contains(namedCopy.getId()), "the light does not list the named copy");
            expect(source, out, "luminary scene copy " + original + " " + named, 0, "a copy took a name another scene has");
            expect(source, out, "luminary scene copy " + original + " " + tooLongName(), 0, "a copy took a name a command can't type");
            expect(source, out, "luminary scene copy " + unique("gt_no_scene") + " " + unique("gt_copy_none"), 0,
                    "a scene that does not exist was copied");
        } finally {
            run(source, "luminary scene delete " + named);
            run(source, "luminary scene delete " + defaultCopy);
            run(source, "luminary scene delete " + original);
            run(source, "luminary scene delete " + tooLongName());
            run(source, "luminary light delete " + a);
        }
        helper.succeed();
    }

    /** group info returns 1 while the group is on and 0 once it is off, and names its lights (a locked one
     *  too), its child group and its exclusive set. */
    public static void groupInfo(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String group = unique("gt_gi_group"), child = unique("gt_gi_child"), set = unique("gt_gi_set");
        String a = unique("gt_gi_lit"), b = unique("gt_gi_locked"), c = unique("gt_gi_kid");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + b);
            must(source, out, "luminary light create " + c);
            must(source, out, "luminary light setgroup " + a + " " + group);
            must(source, out, "luminary light setgroup " + b + " " + group);
            must(source, out, "luminary light setgroup " + c + " " + child);
            // Dark before it is locked, so whether a locked light counts as on can't change the answer.
            must(source, out, "luminary light setbrightness " + b + " 0");
            must(source, out, "luminary light lock " + b);
            must(source, out, "luminary group setparent " + child + " " + group);
            must(source, out, "luminary group settint " + group + " 1 0.5 0.25");
            must(source, out, "luminary group exclusive create " + set);
            must(source, out, "luminary group exclusive add " + set + " " + group);
            out.clear();
            expect(source, out, "luminary group info " + group, 1, "group info should return 1 for a group that is on");
            check(out.contains(a) && out.contains(b), "group info does not list the group's lights: " + out);
            check(out.contains(child), "group info does not name the child group: " + out);
            check(out.contains(set), "group info does not name the exclusive set: " + out);
            must(source, out, "luminary group toggle " + group);
            check(!LightGroupManager.get().isOn(group), "the toggle did not turn the group off");
            out.clear();
            expect(source, out, "luminary group info " + group, 0, "group info should return 0 for a group that is off");
            check(out.contains(a), "group info of a group that is off did not list its lights: " + out);
            expect(source, out, "luminary group info " + unique("gt_no_group"), 0, "group info found a group that does not exist");
        } finally {
            run(source, "luminary group cleartint " + group);
            run(source, "luminary group unparent " + child);
            run(source, "luminary group exclusive delete " + set);
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
            run(source, "luminary light delete " + c);
        }
        helper.succeed();
    }

    /** group off and group on return 1 even when the group is already that way, leave a locked light as it
     *  is and name it as group toggle does, and fail for a group that does not exist. */
    public static void groupOnOff(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String group = unique("gt_onoff_group"), a = unique("gt_onoff_lit"), b = unique("gt_onoff_locked");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + b);
            must(source, out, "luminary light setgroup " + a + " " + group);
            must(source, out, "luminary light setgroup " + b + " " + group);
            must(source, out, "luminary light lock " + b);
            LuminaryLights.GroupHandle handle = api(helper).group(group);
            out.clear();
            must(source, out, "luminary group off " + group);
            check(!light(a).isLit(), "group off left " + a + " lit");
            check(light(b).isLit(), "group off turned off the locked light " + b);
            check(out.contains(b) && out.containsIgnoringCase("locked"), "group off did not name the locked light: " + out);
            check(!handle.isOn(), "the group is still on after group off");
            expect(source, out, "luminary group off " + group, 1, "group off on a group that is off should still return 1");
            check(!light(a).isLit(), "a second group off lit " + a);
            must(source, out, "luminary group on " + group);
            check(light(a).isLit() && handle.isOn(), "group on did not light " + a);
            float level = light(a).getBrightness();
            expect(source, out, "luminary group on " + group, 1, "group on on a group that is on should still return 1");
            check(near(light(a).getBrightness(), level), "a second group on changed the level of " + a);
            expect(source, out, "luminary group on " + unique("gt_no_group"), 0, "group on found a group that does not exist");
            expect(source, out, "luminary group off " + unique("gt_no_group"), 0, "group off found a group that does not exist");
        } finally {
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
        }
        helper.succeed();
    }

    /** group delete takes the group off every light, locked ones too, drops its tint, makes its child group
     *  top level and takes it out of its exclusive set; after that the group is gone. */
    public static void groupDelete(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String group = unique("gt_gd_group"), child = unique("gt_gd_child"), set = unique("gt_gd_set");
        String a = unique("gt_gd_open"), b = unique("gt_gd_locked"), c = unique("gt_gd_kid");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + b);
            must(source, out, "luminary light create " + c);
            must(source, out, "luminary light setgroup " + a + " " + group);
            must(source, out, "luminary light setgroup " + b + " " + group);
            must(source, out, "luminary light setgroup " + c + " " + child);
            must(source, out, "luminary light lock " + b);
            must(source, out, "luminary group setparent " + child + " " + group);
            must(source, out, "luminary group settint " + group + " 1 0.5 0.25");
            must(source, out, "luminary group exclusive create " + set);
            must(source, out, "luminary group exclusive add " + set + " " + group);
            out.clear();
            must(source, out, "luminary group delete " + group);
            LightGroupManager gm = LightGroupManager.get();
            check(light(a).getGroup() == null, a + " is still in group " + light(a).getGroup());
            check(light(b).getGroup() == null, "the locked light " + b + " is still in group " + light(b).getGroup());
            check(child.equals(light(c).getGroup()), "group delete changed the child group's light: " + light(c).getGroup());
            check(gm.getAllTints().keySet().stream().noneMatch(k -> k.equalsIgnoreCase(group)), "the deleted group's tint is still there");
            check(gm.getParent(child) == null, "the child group still has a parent: " + gm.getParent(child));
            check(gm.getAllParents().values().stream().noneMatch(p -> p.equalsIgnoreCase(group)),
                    "a group still has the deleted group as its parent");
            Set<String> members = gm.getAllExclusiveSets().get(set);
            check(members == null || members.stream().noneMatch(g -> g.equalsIgnoreCase(group)),
                    "the deleted group is still in exclusive set " + set + ": " + members);
            check(!gm.groupExists(group), "the deleted group still exists");
            expect(source, out, "luminary group delete " + group, 0, "a group was deleted twice");
        } finally {
            run(source, "luminary group cleartint " + group);
            run(source, "luminary group unparent " + child);
            run(source, "luminary group exclusive delete " + set);
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
            run(source, "luminary light delete " + c);
        }
        helper.succeed();
    }

    /** group setkelvin colours the group's lights as light setkelvin colours one, leaves a locked light and
     *  names it, and takes the same range, 1000 to 12000. */
    public static void groupSetKelvin(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String group = unique("gt_kelvin_group"), a = unique("gt_kelvin_open"), b = unique("gt_kelvin_locked");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + b);
            must(source, out, "luminary light setgroup " + a + " " + group);
            must(source, out, "luminary light setgroup " + b + " " + group);
            must(source, out, "luminary light setcolor " + b + " 0.1 0.2 0.3");
            must(source, out, "luminary light lock " + b);
            out.clear();
            must(source, out, "luminary group setkelvin " + group + " 3200");
            float[] want = KelvinConverter.toRgb(3200);
            check(sameColour(light(a), want[0], want[1], want[2]), "3200K gave " + a + " " + colour(light(a))
                    + ", light setkelvin gives " + want[0] + ", " + want[1] + ", " + want[2]);
            check(sameColour(light(b), 0.1f, 0.2f, 0.3f), "group setkelvin changed the locked light " + b + " to " + colour(light(b)));
            check(out.contains(b) && out.containsIgnoringCase("locked"), "group setkelvin did not name the locked light: " + out);
            for (String outOfRange : new String[] {"999", "12001"}) {
                int result = run(source, "luminary group setkelvin " + group + " " + outOfRange);
                check(result <= 0, outOfRange + "K was taken: it returned " + result);
            }
            check(sameColour(light(a), want[0], want[1], want[2]), "a refused setkelvin changed " + a + " to " + colour(light(a)));
            expect(source, out, "luminary group setkelvin " + unique("gt_no_group") + " 3200", 0,
                    "group setkelvin found a group that does not exist");
        } finally {
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
        }
        helper.succeed();
    }

    /** light info <light> all prints what light info prints and more, among it the scenes the light is in. */
    public static void lightInfoAll(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_infoall_light"), scene = unique("gt_infoall_scene");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene addlight " + scene + " " + a);
            out.clear();
            must(source, out, "luminary light info " + a);
            String plain = out.toString();
            check(!plain.isEmpty(), "light info said nothing");
            out.clear();
            must(source, out, "luminary light info " + a + " all");
            String all = out.toString();
            check(all.contains(plain), "info all does not show what info shows. info: " + plain + " ; info all: " + all);
            check(all.length() > plain.length(), "info all printed nothing more than info: " + all);
            check(all.contains(scene), "info all does not name the scene the light is in: " + all);
            expect(source, out, "luminary light info " + unique("gt_no_light") + " all", 0, "info all found a light that does not exist");
        } finally {
            run(source, "luminary scene delete " + scene);
            run(source, "luminary light delete " + a);
        }
        helper.succeed();
    }

    /** light solo with no light says which light is soloed: 1 and its name when one is, 0 when none is. */
    public static void lightSoloQuery(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_solo_light");
        try {
            must(source, out, "luminary light unsolo");
            out.clear();
            expect(source, out, "luminary light solo", 0, "light solo should return 0 with no light soloed");
            check(!out.toString().isEmpty(), "light solo said nothing with no light soloed");
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light solo " + a);
            out.clear();
            expect(source, out, "luminary light solo", 1, "light solo should return 1 with a light soloed");
            check(out.contains(a), "light solo does not name the soloed light: " + out);
            check(api(helper).soloed().equals(Optional.of(light(a).getId())), "the API does not report " + a + " as soloed");
            must(source, out, "luminary light unsolo");
            expect(source, out, "luminary light solo", 0, "light solo still reports a light after unsolo");
        } finally {
            run(source, "luminary light unsolo");
            run(source, "luminary light delete " + a);
        }
        helper.succeed();
    }

    /** light fadeorigin starts a timed move as fadeOrigin does, refuses a locked light, and the old spelling
     *  still works so older functions load. */
    public static void lightFadeOrigin(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_move_light"), locked = unique("gt_move_locked");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + locked);
            must(source, out, "luminary light lock " + locked);
            must(source, out, "luminary light fadeorigin " + a + " 10 70 -5 40");
            LuminaryLight l = light(a);
            check(near(l.getPosFadeTargetPos(), new Vec3(10, 70, -5)) && l.getPosFadeRemainingTicks() == 40,
                    "fadeorigin did not start the move: target " + l.getPosFadeTargetPos() + ", " + l.getPosFadeRemainingTicks() + " ticks left");
            Vec3 before = light(locked).getPosition();
            out.clear();
            expect(source, out, "luminary light fadeorigin " + locked + " 1 2 3 20", 0, "fadeorigin moved a locked light");
            check(light(locked).getPosFadeRemainingTicks() == 0 && light(locked).getPosition().equals(before),
                    "the locked light started moving anyway");
            check(out.containsIgnoringCase("locked"), "the refusal does not say the light is locked: " + out);
            must(source, out, "luminary light fadeOrigin " + a + " 0 64 0 10");
            check(near(light(a).getPosFadeTargetPos(), new Vec3(0, 64, 0)), "fadeOrigin no longer works: target " + light(a).getPosFadeTargetPos());
            expect(source, out, "luminary light fadeorigin " + unique("gt_no_light") + " 0 64 0 10", 0,
                    "fadeorigin found a light that does not exist");
        } finally {
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + locked);
        }
        helper.succeed();
    }

    /** palette setcolor changes a colour in place: the entry keeps its place in the palette. */
    public static void paletteSetColor(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String palette = unique("gt_setcolor_palette");
        try {
            must(source, out, "luminary palette create " + palette);
            must(source, out, "luminary palette addcolor " + palette + " red 1 0 0");
            must(source, out, "luminary palette addcolor " + palette + " green 0 1 0");
            must(source, out, "luminary palette addcolor " + palette + " blue 0 0 1");
            must(source, out, "luminary palette setcolor " + palette + " green 0.25 0.5 0.75");
            ColourPalette p = palette(palette);
            ColourPalette.Entry green = p.getEntry("green").orElseThrow(() -> new IllegalStateException("setcolor lost the entry"));
            check(near(green.getR(), 0.25f) && near(green.getG(), 0.5f) && near(green.getB(), 0.75f),
                    "green is now " + green.getR() + ", " + green.getG() + ", " + green.getB());
            check(entryNames(p).equals(List.of("red", "green", "blue")), "the entry moved: " + entryNames(p));
            expect(source, out, "luminary palette setcolor " + palette + " purple 1 0 1", 0, "setcolor made an entry that did not exist");
            expect(source, out, "luminary palette setcolor " + unique("gt_no_palette") + " red 1 0 0", 0,
                    "setcolor found a palette that does not exist");
        } finally {
            run(source, "luminary palette delete " + palette);
        }
        helper.succeed();
    }

    /** palette rename keeps the entries in order and refuses a name in use. A built-in palette can be
     *  renamed too; the reply says it comes back, and this test renames it back. */
    public static void paletteRename(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String first = unique("gt_rename_palette"), taken = unique("gt_rename_taken"), renamed = unique("gt_rename_done");
        String neon = unique("gt_rename_neon");
        try {
            must(source, out, "luminary palette create " + first);
            must(source, out, "luminary palette addcolor " + first + " warm 1 0.5 0");
            must(source, out, "luminary palette addcolor " + first + " cold 0 0.5 1");
            must(source, out, "luminary palette create " + taken);
            expect(source, out, "luminary palette rename " + first + " " + taken, 0, "a rename to another palette's name was taken");
            check(PaletteManager.get().find(first).isPresent(), "a refused rename lost the palette");
            must(source, out, "luminary palette rename " + first + " " + renamed);
            ColourPalette p = palette(renamed);
            check(renamed.equals(p.getName()), "the palette is called " + p.getName() + ", not " + renamed);
            check(entryNames(p).equals(List.of("warm", "cold")), "the entries changed: " + entryNames(p));
            check(PaletteManager.get().find(first).isEmpty(), "the old name still finds a palette");
            expect(source, out, "luminary palette rename " + unique("gt_no_palette") + " " + unique("gt_rename_none"), 0,
                    "a palette that does not exist was renamed");
            // The built-in Neon palette: renamed, it comes back under its own name at the next start.
            List<String> neonColours = entryNames(palette("Neon"));
            out.clear();
            must(source, out, "luminary palette rename Neon " + neon);
            check(PaletteManager.get().find("Neon").isEmpty(), "the built-in Neon palette kept its name");
            check(entryNames(palette(neon)).equals(neonColours), "the renamed Neon palette lost its colours: " + entryNames(palette(neon)));
            check(out.containsIgnoringCase("back") || out.containsIgnoringCase("start") || out.containsIgnoringCase("load"),
                    "the reply does not say a built-in palette comes back: " + out);
            must(source, out, "luminary palette rename " + neon + " Neon");
            check(PaletteManager.get().find("Neon").isPresent(), "Neon did not come back under its own name");
        } finally {
            if (PaletteManager.get().find("Neon").isEmpty()) run(source, "luminary palette rename " + neon + " Neon");
            run(source, "luminary palette delete " + renamed);
            run(source, "luminary palette delete " + first);
            run(source, "luminary palette delete " + taken);
        }
        helper.succeed();
    }

    /** preset info prints the preset, and fails for a name no preset has. */
    public static void presetInfo(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_preset_light"), preset = unique("gt_preset_look");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light setcolor " + a + " 0.2 0.4 0.6");
            must(source, out, "luminary preset save " + preset + " " + a);
            check(PresetManager.get().find(preset).isPresent(), "preset save made no preset");
            out.clear();
            must(source, out, "luminary preset info " + preset);
            check(out.contains(preset), "preset info does not name the preset: " + out);
            expect(source, out, "luminary preset info " + unique("gt_no_preset"), 0, "preset info found a preset that does not exist");
        } finally {
            run(source, "luminary preset delete " + preset);
            run(source, "luminary light delete " + a);
        }
        helper.succeed();
    }

    /** setbrightness 0 parks a flicker rather than ending it, and a level other than 0 brings it back
     *  around that level. The base level is the flicker's own, whatever this tick's frame is. */
    public static void setBrightnessParksTheAnimation(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_park_light"), group = unique("gt_park_group");
        String copied = null;
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light setbrightness " + a + " 4");
            must(source, out, "luminary light flicker " + a + " 0.5");
            LuminaryLight l = light(a);
            l.setBrightness(4.2f);   // a frame of the flicker, as a server tick would set it
            check(l.getBaseBrightness() == 4f, "the base level is " + l.getBaseBrightness() + ", not the flicker's 4");
            out.clear();
            must(source, out, "luminary light setbrightness " + a + " 0");
            check(!l.isLit(), "setbrightness 0 left the light lit");
            check(l.getPausedFalloff() != null && l.getPausedFalloff().getMode() == LuminaryLight.FalloffProfile.Mode.FLICKER,
                    "setbrightness 0 did not park the flicker");
            check(out.containsIgnoringCase("parked"), "setbrightness 0 did not say the animation is parked: " + out);
            must(source, out, "luminary light setbrightness " + a + " 3");
            check(l.getFalloff().getMode() == LuminaryLight.FalloffProfile.Mode.FLICKER && l.getBaseBrightness() == 3f,
                    "setbrightness 3 did not bring the flicker back around 3: " + l.getFalloff().getMode() + " at " + l.getBaseBrightness());

            // A flicker started since the park keeps running: raising the level leaves the parked pulse parked.
            must(source, out, "luminary light pulse " + a + " 0.5 40");
            must(source, out, "luminary light setbrightness " + a + " 0");
            check(l.getPausedFalloff() != null && l.getPausedFalloff().getMode() == LuminaryLight.FalloffProfile.Mode.PULSE,
                    "setbrightness 0 did not park the pulse");
            must(source, out, "luminary light flicker " + a + " 0.5");
            out.clear();
            must(source, out, "luminary light setbrightness " + a + " 3");
            check(l.getFalloff().getMode() == LuminaryLight.FalloffProfile.Mode.FLICKER,
                    "setbrightness 3 put the parked pulse back over the newer flicker: " + l.getFalloff().getMode());
            check(!out.containsIgnoringCase("plays again"), "setbrightness 3 said a parked animation plays again: " + out);
            check(l.getPausedFalloff() != null && l.getPausedFalloff().getMode() == LuminaryLight.FalloffProfile.Mode.PULSE,
                    "setbrightness 3 dropped the parked pulse while the newer flicker runs");

            // A timeline parked by setbrightness 0 and played again: its stop leaves the light dark.
            run(source, "luminary light animstop " + a);
            must(source, out, "luminary light setbrightness " + a + " 4");
            LuminaryLight.AnimSequence seq = new LuminaryLight.AnimSequence(true);
            seq.keyframes.add(new LuminaryLight.AnimKeyframe(0, 9f, 1f, 0f, 0f, LuminaryLight.FalloffProfile.EaseCurve.LINEAR));
            l.setAnimSequence(seq);
            l.startAnimSeq();
            l.setBrightness(9f);   // the timeline's frame
            must(source, out, "luminary light setbrightness " + a + " 0");
            check(!l.isAnimSeqPlaying() && l.isPausedSequencePlaying(), "setbrightness 0 did not park the timeline");
            must(source, out, "luminary light animation play " + a);
            check(l.isAnimSeqPlaying() && !l.isPausedSequencePlaying() && l.getBaseBrightness() == 0f,
                    "played from a park, the timeline holds the level " + l.getBaseBrightness() + ", not 0");
            l.setBrightness(9f);
            must(source, out, "luminary light animation stop " + a);
            check(l.getBrightness() == 0f, "stopping a timeline played from a park left the light at " + l.getBrightness());

            // A parked timeline comes back with a level above 0 and holds that level as its own.
            l.startAnimSeq();
            l.setBrightness(9f);
            must(source, out, "luminary light setbrightness " + a + " 0");
            out.clear();
            must(source, out, "luminary light setbrightness " + a + " 5");
            check(l.isAnimSeqPlaying() && !l.isPausedSequencePlaying() && l.getBaseBrightness() == 5f,
                    "setbrightness 5 did not bring the parked timeline back at 5: playing " + l.isAnimSeqPlaying()
                            + " at " + l.getBaseBrightness());
            check(out.containsIgnoringCase("plays again"), "setbrightness 5 did not say the timeline plays again: " + out);
            l.setBrightness(9f);
            l.stopAnimSeq();
            check(l.getBrightness() == 5f, "stopping the timeline setbrightness 5 brought back left the light at " + l.getBrightness());

            // A group toggle relights a timeline that a brightness of 0 parked: it keeps the own level
            // it held when parked, so its stop doesn't leave the light dark.
            must(source, out, "luminary light setgroup " + a + " " + group);
            must(source, out, "luminary light setbrightness " + a + " 4");
            l.startAnimSeq();
            l.setBrightness(9f);
            must(source, out, "luminary group setbrightness " + group + " 0");
            check(!l.isAnimSeqPlaying() && l.isPausedSequencePlaying(), "group setbrightness 0 did not park the timeline");
            must(source, out, "luminary group toggle " + group);
            check(l.isAnimSeqPlaying() && l.getBaseBrightness() == 4f,
                    "the group toggle brought the timeline back holding " + l.getBaseBrightness() + ", not 4");
            l.setBrightness(9f);
            l.stopAnimSeq();
            check(l.getBrightness() == 4f, "after the group toggle the timeline's stop went to " + l.getBrightness() + ", not 4");

            // A scene look at 0 leaves a timeline parked so holding its own level, and a copy of the
            // light is parked the same way, holding the same level.
            l.startAnimSeq();
            l.setBrightness(9f);
            must(source, out, "luminary light setbrightness " + a + " 0");
            l.restoreLook(0f, null, 0);
            check(l.isPausedSequencePlaying() && l.getOwnBrightness() == 4f,
                    "a scene look at 0 left the parked timeline holding " + l.getOwnBrightness() + ", not 4");
            java.util.Set<java.util.UUID> known = new java.util.HashSet<>();
            for (LuminaryLight x : LightManager.get().getAllLights()) known.add(x.getId());
            must(source, out, "luminary light copy " + a);
            LuminaryLight copy = null;
            for (LuminaryLight x : LightManager.get().getAllLights()) {
                if (!known.contains(x.getId())) copy = x;
            }
            if (copy != null) copied = copy.getName();
            check(copy != null && copy.isPausedSequencePlaying() && copy.getOwnBrightness() == 4f,
                    "the copy of a parked light holds " + (copy == null ? "nothing" : copy.getOwnBrightness()) + ", not 4");

            // While the timeline plays, a frame below 0 is not the level a toggle or darken saves:
            // the timeline's own level is.
            must(source, out, "luminary light setbrightness " + a + " 4");
            l.setBrightness(-0.5f);   // the timeline's frame
            check(l.isAnimSeqPlaying() && l.getRestoreBrightness() == 4f,
                    "a frame below 0 gave the restore level " + l.getRestoreBrightness() + ", not 4");
            l.stopAnimSeq();

            // Nor is a fade that waits under a timeline playing over an own level of 0: the light
            // comes back at 1, so its timeline plays again, rather than staying dark.
            must(source, out, "luminary light setbrightness " + a + " 0");
            must(source, out, "luminary light animation play " + a);
            l.setBrightness(5f);   // the timeline's frame
            l.startFade(0f, 40);
            check(l.isAnimSeqPlaying() && l.getRestoreBrightness() == 1f,
                    "a fade under a timeline over an own level of 0 gave the restore level " + l.getRestoreBrightness() + ", not 1");
            l.stopAnimSeq();
        } finally {
            run(source, "luminary light delete " + a);
            if (copied != null) run(source, "luminary light delete " + copied);
        }
        helper.succeed();
    }

    /** A preset and a timeline key take a light's base settings, not a frame of its animation, and a
     *  preset keeps the gobo. Stopping a timeline puts back the light's own level and colour. */
    public static void presetsAndKeysTakeBaseSettings(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_base_light"), b = unique("gt_base_target"), preset = unique("gt_base_look");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light create " + b);
            must(source, out, "luminary light setbrightness " + a + " 4");
            must(source, out, "luminary light setgobo " + a + " leaves");
            must(source, out, "luminary light flicker " + a + " 0.5");
            light(a).setBrightness(4.2f);   // a frame of the flicker
            must(source, out, "luminary preset save " + preset + " " + a);
            var saved = PresetManager.get().find(preset).orElseThrow(() -> new IllegalStateException("preset save made no preset"));
            check(saved.brightness == 4f, "the preset saved brightness " + saved.brightness + ", not the base 4");
            check(saved.hasGobo() && saved.goboIndex == 2 && saved.goboName.isEmpty(),
                    "the preset did not keep the leaves gobo: " + saved.goboIndex + " '" + saved.goboName + "'");
            // The target's own flicker, parked by a brightness of 0: applying the preset's level
            // brings it back around that level, as setbrightness does.
            must(source, out, "luminary light flicker " + b + " 0.5");
            must(source, out, "luminary light setbrightness " + b + " 0");
            must(source, out, "luminary preset apply " + preset + " " + b);
            check(light(b).getGoboIndex() == 2, "applying the preset did not put the gobo on " + b);
            check(light(b).getBaseBrightness() == 4f, "applying the preset set " + light(b).getBaseBrightness() + ", not 4");
            check(light(b).getFalloff().getMode() == LuminaryLight.FalloffProfile.Mode.FLICKER,
                    "applying the preset at 4 did not bring back the target's parked flicker");
            must(source, out, "luminary light animstop " + b);

            // A timeline over a steady light: the own look is kept and comes back at the stop.
            must(source, out, "luminary light animstop " + a);
            must(source, out, "luminary light setcolor " + a + " 0.2 0.4 0.6");
            LuminaryLight l = light(a);
            LuminaryLight.AnimSequence seq = new LuminaryLight.AnimSequence(true);
            seq.keyframes.add(new LuminaryLight.AnimKeyframe(0, 9f, 1f, 0f, 0f, LuminaryLight.FalloffProfile.EaseCurve.LINEAR));
            l.setAnimSequence(seq);
            l.startAnimSeq();
            l.setBrightness(9f);       // the timeline's frame, as a server tick would set it
            l.setColor(1f, 0f, 0f);
            LuminaryLight.Base base = l.getBase();
            check(base.brightness() == 4f && near(base.r(), 0.2f) && near(base.g(), 0.4f) && near(base.b(), 0.6f),
                    "under a timeline the base is " + base + ", not the light's own 4 and 0.2 0.4 0.6");
            must(source, out, "luminary light timeline addkey " + a + " 20");
            LuminaryLight.AnimKeyframe key = null;
            for (LuminaryLight.AnimKeyframe k : l.getAnimSequence().keyframes) if (k.tickOffset == 20) key = k;
            check(key != null && key.brightness == 4f && near(key.r, 0.2f), "the new key did not take the base settings");
            l.stopAnimSeq();
            check(l.getBrightness() == 4f && near(l.getR(), 0.2f) && near(l.getG(), 0.4f) && near(l.getB(), 0.6f),
                    "stopping the timeline did not put back the own look: " + l.getBrightness() + " " + l.getR());

            // copyprops onto a light under a timeline sets the level and colour it goes back to.
            must(source, out, "luminary light setbrightness " + b + " 2");
            must(source, out, "luminary light setcolor " + b + " 0.8 0.1 0.3");
            l.startAnimSeq();
            l.setBrightness(9f);
            l.setColor(1f, 0f, 0f);
            must(source, out, "luminary light copyprops " + b + " " + a);
            check(l.getBaseBrightness() == 2f, "copyprops under a timeline left the own level at " + l.getBaseBrightness() + ", not 2");
            check(near(l.getBaseR(), 0.8f) && near(l.getBaseG(), 0.1f) && near(l.getBaseB(), 0.3f),
                    "copyprops under a timeline left the own colour at " + l.getBase());
            l.stopAnimSeq();
            check(l.getBrightness() == 2f, "after copyprops the timeline's stop went back to " + l.getBrightness() + ", not 2");
            check(near(l.getR(), 0.8f) && near(l.getG(), 0.1f) && near(l.getB(), 0.3f),
                    "after copyprops the timeline's stop went back to the colour " + l.getR() + " " + l.getG() + " " + l.getB());
        } finally {
            run(source, "luminary preset delete " + preset);
            run(source, "luminary light delete " + a);
            run(source, "luminary light delete " + b);
        }
        helper.succeed();
    }

    /** light delete takes a light's id as well as its name, and light restore brings a deleted light
     *  back by name or id with the same id, its settings and its scenes. A name taken in the meantime
     *  gives it a copy name; a light restored once is no longer in the trash, and a name that was never
     *  deleted finds nothing. */
    public static void lightRestore(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_restore_light"), scene = unique("gt_restore_scene");
        String copyName = null;
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene addlight " + scene + " " + a);
            must(source, out, "luminary light setbrightness " + a + " 3");
            must(source, out, "luminary light setpersistent " + a + " true");
            UUID id = light(a).getId();
            UUID sceneId = scene(scene).getId();

            must(source, out, "luminary light delete " + id);
            check(LightManager.get().getLight(id).isEmpty(), "light delete by id left the light");
            check(LightManager.get().getDeleted().stream().anyMatch(d -> d.id().equals(id)),
                    "the deleted light is not in the trash");
            expect(source, out, "luminary light restore " + unique("gt_never_deleted"), 0,
                    "restore found a light that was never deleted");

            must(source, out, "luminary light restore " + a);
            LuminaryLight back = light(a);
            check(back.getId().equals(id), "the restored light has a new id: " + back.getId());
            check(back.getBaseBrightness() == 3f, "the restored light's brightness is " + back.getBaseBrightness());
            check(back.isPersistent(), "the restored light is no longer persistent");
            check(back.getSceneIds().contains(sceneId) && scene(scene).getLightIds().contains(id),
                    "the restored light is not in its scene");
            expect(source, out, "luminary light restore " + a, 0, "a light restored once was restored again");

            // Deleted again, and its name taken meanwhile: it comes back under a copy name.
            must(source, out, "luminary light delete " + a);
            must(source, out, "luminary light create " + a);
            UUID other = light(a).getId();
            must(source, out, "luminary light restore " + id);
            LuminaryLight renamed = LightManager.get().getLight(id).orElse(null);
            check(renamed != null, "restore by id did not bring the light back");
            copyName = renamed.getName();
            check(!copyName.equalsIgnoreCase(a) && light(a).getId().equals(other),
                    "the restored light took the name another light has: " + copyName);
        } finally {
            if (copyName != null) run(source, "luminary light delete " + copyName);
            run(source, "luminary light delete " + a);
            run(source, "luminary scene delete " + scene);
        }
        helper.succeed();
    }

    /** scene restore puts a deleted scene back with the same id, members, default fade, time trigger
     *  and place in the sequence, and puts a captured scene's looks back as they were before the
     *  capture. Each light lists the scene again. */
    public static void sceneRestore(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_srestore_light"), scene = unique("gt_srestore_scene");
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light setbrightness " + a + " 2");
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene addlight " + scene + " " + a);
            must(source, out, "luminary scene setfade " + scene + " 40");
            must(source, out, "luminary scene settime " + scene + " 6000");
            must(source, out, "luminary scene sequence add " + scene);
            UUID id = scene(scene).getId();
            UUID lightId = light(a).getId();

            // Capture, then restore: the look stored before the capture comes back.
            must(source, out, "luminary light setbrightness " + a + " 5");
            run(source, "luminary scene capture " + scene);
            check(scene(scene).getLook(lightId).getBaseBrightness() == 5f, "the capture did not store the new look");
            must(source, out, "luminary scene restore " + scene);
            check(scene(scene).getLook(lightId).getBaseBrightness() == 2f,
                    "restore did not put back the look from before the capture: "
                            + scene(scene).getLook(lightId).getBaseBrightness());

            must(source, out, "luminary scene delete " + scene);
            check(SceneManager.get().findById(id).isEmpty(), "the scene is still there after delete");
            check(!light(a).getSceneIds().contains(id), "the light still lists the deleted scene");
            expect(source, out, "luminary scene restore " + unique("gt_no_scene"), 0,
                    "restore found a scene that was never deleted");
            must(source, out, "luminary scene restore " + id);
            LuminaryScene back = sceneById(id);
            check(back.getName().equals(scene), "the restored scene is called " + back.getName());
            check(back.getLightIds().contains(lightId) && light(a).getSceneIds().contains(id),
                    "the restored scene lost its light");
            check(back.getFadeInTicks() == 40 && back.getTimeTriggerTick() == 6000,
                    "the restored scene's fade is " + back.getFadeInTicks() + " and its time " + back.getTimeTriggerTick());
            check(SceneManager.get().getSequence().contains(id), "the restored scene is not back in the sequence");
        } finally {
            run(source, "luminary scene delete " + scene);
            run(source, "luminary light delete " + a);
        }
        helper.succeed();
    }

    /** export list returns how many files world/luminary/exports holds and names them, scene templates
     *  marked as such. */
    public static void exportList(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        Path exports = ImportExportManager.exportsDir(helper.getLevel().getServer());
        String export = unique("gt_list_setup"), scene = unique("gt_list_scene"), template = unique("gt_list_template");
        try {
            int before = run(source, "luminary export list");
            check(before >= 0, "export list did not run: it returned " + before + ": " + out);
            must(source, out, "luminary export " + export);
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene export " + scene + " " + template);
            out.clear();
            int after = run(source, "luminary export list");
            check(after == before + 2, "export list returned " + after + " after two new files, and " + before + " before: " + out);
            check(after == filesIn(exports), "export list returned " + after + ", the folder holds " + filesIn(exports) + " files");
            check(out.contains(export) && out.contains(template), "export list does not name the new files: " + out);
            check(out.containsIgnoringCase("template"), "export list does not mark the scene template: " + out);
        } finally {
            deleteQuietly(exports.resolve(export + ".json"));
            deleteQuietly(exports.resolve(template + ".lscene.json"));
            run(source, "luminary scene delete " + scene);
        }
        helper.succeed();
    }

    /** export delete removes one file from world/luminary/exports, by a bare name (the whole-setup export)
     *  or as export list shows it, and never a file outside that folder. */
    public static void exportDelete(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        Path exports = ImportExportManager.exportsDir(helper.getLevel().getServer());
        String export = unique("gt_delete_setup"), scene = unique("gt_delete_scene"), template = unique("gt_delete_template");
        Path setupFile = exports.resolve(export + ".json"), templateFile = exports.resolve(template + ".lscene.json");
        Path outside = exports.getParent().resolve(unique("gt_delete_outside") + ".json");
        try {
            must(source, out, "luminary export " + export);
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene export " + scene + " " + template);
            check(Files.isRegularFile(setupFile) && Files.isRegularFile(templateFile), "the exports to delete were not written");
            must(source, out, "luminary export delete " + export);
            check(!Files.exists(setupFile), "export delete left " + setupFile.getFileName());
            check(Files.isRegularFile(templateFile), "deleting the setup export also deleted the scene template");
            must(source, out, "luminary export delete " + template + ".lscene.json");
            check(!Files.exists(templateFile), "export delete left " + templateFile.getFileName());
            expect(source, out, "luminary export delete " + export, 0, "a file that is gone was deleted again");
            // Only files directly in the exports folder: a path out of it is refused and the file stays.
            Files.writeString(outside, "{}");
            for (String escape : new String[] {"\"../" + outside.getFileName() + "\"", ".."}) {
                int result = run(source, "luminary export delete " + escape);
                check(result != 1, "export delete took " + escape + ": " + out);
            }
            check(Files.isRegularFile(outside), "export delete removed a file outside world/luminary/exports");
            check(Files.isDirectory(exports.getParent()), "export delete removed world/luminary");
        } catch (IOException e) {
            throw new IllegalStateException("could not write " + outside, e);
        } finally {
            deleteQuietly(setupFile);
            deleteQuietly(templateFile);
            deleteQuietly(outside);
            run(source, "luminary scene delete " + scene);
        }
        helper.succeed();
    }

    /** projector removegobo removes a custom gobo image from memory and from world/luminary/projectors, and
     *  refuses the built-in patterns and names it doesn't have. */
    public static void projectorRemoveGobo(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        MinecraftServer server = helper.getLevel().getServer();
        String name = unique("gt_gobo") + ".png";
        Path file = ImportExportManager.exportsDir(server).getParent().resolve("projectors").resolve(name);
        try {
            // Stored as an upload from a player is; the bytes are never read as an image here.
            String stored = ProjectorAssets.store(server, name, new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47});
            check(name.equals(stored), "the gobo was stored as " + stored);
            check(ProjectorAssets.has(name) && Files.isRegularFile(file), "the gobo is not on the server");
            must(source, out, "luminary projector removegobo " + name);
            check(!ProjectorAssets.has(name), "the server still holds the gobo");
            check(!Files.exists(file), "the gobo's file is still in world/luminary/projectors");
            expect(source, out, "luminary projector removegobo " + name, 0, "a gobo that is gone was removed again");
            expect(source, out, "luminary projector removegobo blinds", 0, "a built-in gobo was removed");
            expect(source, out, "luminary projector removegobo " + unique("gt_no_gobo") + ".png", 0,
                    "a gobo the server doesn't have was removed");
        } finally {
            deleteQuietly(file);
        }
        helper.succeed();
    }

    /**
     * scene list, projector list and timeline list send each line as a message of its own: no message
     * holds a line break, which the game's chat log writes as \n, and the header is a message by
     * itself. What they return is unchanged.
     */
    public static void listRepliesLineByLine(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String scene = unique("gt_lines_scene"), projector = unique("gt_lines_proj"), light = unique("gt_lines_light");
        try {
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary projector create " + projector);
            must(source, out, "luminary light create " + light);
            must(source, out, "luminary light timeline addkey " + light + " 0");
            must(source, out, "luminary light timeline addkey " + light + " 20 2");

            out.clear();
            int scenes = run(source, "luminary scene list");
            check(scenes >= 1 && out.hasLineStartingWith("  " + scene + " ["), "scene list returned " + scenes + " and said: " + out);
            check(out.hasLine("Scenes:"), "scene list's header is not a message of its own: " + out);
            check(!out.toString().contains("\n"), "scene list put a line break inside a message: " + out);

            out.clear();
            int projectors = run(source, "luminary projector list");
            check(projectors >= 1 && out.hasLineStartingWith("  " + projector + "  gobo="),
                    "projector list returned " + projectors + " and said: " + out);
            check(out.hasLine(net.luminary.util.Plural.of(projectors, "projector") + ":"),
                    "projector list's header is not a message of its own: " + out);
            check(out.hasLineStartingWith("Gobo images on the server: "), "projector list's gobo images line is not a message of its own: " + out);
            check(!out.toString().contains("\n"), "projector list put a line break inside a message: " + out);

            out.clear();
            expect(source, out, "luminary light timeline list " + light, 2, "timeline list should count the two keyframes");
            check(out.hasLineStartingWith("'" + light + "' timeline: 2 keyframes"), "timeline list's header is not a message of its own: " + out);
            check(out.hasLineStartingWith("  tick 0: ") && out.hasLineStartingWith("  tick 20: brightness 2.00"),
                    "timeline list does not give each keyframe a line of its own: " + out);
            check(!out.toString().contains("\n"), "timeline list put a line break inside a message: " + out);
        } finally {
            run(source, "luminary scene delete " + scene);
            run(source, "luminary projector remove " + projector);
            run(source, "luminary light delete " + light);
        }
        helper.succeed();
    }

    /**
     * projector create says how it aimed, with the direction. Under a rotation of the command's own, as
     * execute rotated gives, it is "along the command's rotation", even when the command has a player
     * as its entity. When the command keeps that player's own look but the player did not send it, it
     * names the player. The player typing it themselves ("where you're looking") is for the tester, as
     * that reply goes to the player's own chat.
     */
    public static void projectorCreateAimWording(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack console = console(helper, out);
        String down = unique("gt_aim_down"), level = unique("gt_aim_level"), named = unique("gt_aim_named"), turned = unique("gt_aim_turned");
        // As execute rotated 0 90 gives: x is the pitch, so this looks straight down.
        net.minecraft.world.phys.Vec2 straightDown = new net.minecraft.world.phys.Vec2(90f, 0f);
        ServerPlayer player = joinMockPlayer(helper);
        try {
            must(console.withRotation(straightDown), out, "luminary projector create " + down);
            check(out.contains("'" + down + "' aimed along the command's rotation (0.00, -1.00, 0.00)."),
                    "projector create under a rotation said: " + out);
            check(light(down).getDirection().y < -0.999, "the projector is not aimed straight down: " + light(down).getDirection());
            out.clear();
            must(console, out, "luminary projector create " + level);
            check(out.contains("'" + level + "' aimed along the command's rotation (0.00, 0.00, 1.00)."),
                    "projector create from the console said: " + out);

            String who = player.getName().getString();
            CommandSourceStack forPlayer = op(player.createCommandSourceStack()).withSource(out);
            out.clear();
            must(forPlayer, out, "luminary projector create " + named);
            check(out.contains("'" + named + "' aimed the way " + who + " is facing ("),
                    "projector create run for a player with their own look said: " + out);
            out.clear();
            must(forPlayer.withRotation(straightDown), out, "luminary projector create " + turned);
            check(out.contains("'" + turned + "' aimed along the command's rotation (0.00, -1.00, 0.00)."),
                    "projector create run for a player under a rotation said: " + out);
        } finally {
            leave(server, player);
            run(console, "luminary projector remove " + down);
            run(console, "luminary projector remove " + level);
            run(console, "luminary projector remove " + named);
            run(console, "luminary projector remove " + turned);
        }
        helper.succeed();
    }

    /** Some of the commands and command forms 0.19.0 added, as an operator types them, with made-up names. */
    static final String[] NEW_COMMANDS = {
            "luminary scene rename gt_a gt_b",
            "luminary scene info gt_a",
            "luminary scene copy gt_a gt_b",
            "luminary group info gt_g",
            "luminary group on gt_g",
            "luminary group off gt_g",
            "luminary group delete gt_g",
            "luminary group setkelvin gt_g 3200",
            "luminary light info gt_l all",
            "luminary light solo",
            "luminary light fadeorigin gt_l 0 64 0 20",
            "luminary palette setcolor gt_p gt_e 1 0 0",
            "luminary palette rename gt_p gt_q",
            "luminary preset info gt_preset",
            "luminary export list",
            "luminary export delete gt_file",
            "luminary projector removegobo gt_gobo.png",
    };

    /** Each command in {@link #NEW_COMMANDS} is in the tree for an operator and refused for a source
     *  with no permission, as the whole /luminary tree is. Nothing runs as the operator: the command is
     *  only parsed. */
    public static void newCommandsNeedAnOperator(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        CommandSourceStack operator = server.createCommandSourceStack().withSource(new Feedback());
        CommandSourceStack nobody = notOp(server.createCommandSourceStack()).withSource(new Feedback());
        for (String command : NEW_COMMANDS) {
            check(parses(operator, command), "an operator can't run '" + command + "': it is not in the command tree");
            check(run(nobody, command) == REFUSED, "a source without permission ran '" + command + "'");
        }
        helper.succeed();
    }

    /** The Patch Shader Pack key and the two commands that patch the selected pack choose it from what Iris
     *  says. Iris keeps the last pack's name while shaders are off, but that pack is not patched: nothing
     *  is, and the refusal says to turn shaders on and pick a pack. No Iris and no pack are refused. */
    public static void patchKeyNeedsShadersOn(GameTestHelper helper) {
        ShaderPackPatcher.Choice off = ShaderPackPatcher.choosePack(true, false, "notapack.zip", "(off)");
        check(!off.ok() && off.pack() == null, "with shaders off the key chose " + off.pack());
        check(off.refusal() != null && off.refusal().contains("Shaders are off") && off.refusal().contains("Turn them on")
                && off.refusal().contains("pick a shader pack"), "the refusal does not say to turn shaders on and pick a pack: " + off.refusal());
        check(!off.refusal().contains("notapack"), "the shaders-off refusal names the last pack: " + off.refusal());
        ShaderPackPatcher.Choice noIris = ShaderPackPatcher.choosePack(false, true, "Photon.zip", "Photon.zip");
        check(!noIris.ok() && noIris.refusal() != null && noIris.refusal().contains("needs Iris"),
                "without Iris the key chose " + noIris.pack() + ", saying " + noIris.refusal());
        ShaderPackPatcher.Choice on = ShaderPackPatcher.choosePack(true, true, "Photon.zip", "(off)");
        check(on.ok() && "Photon.zip".equals(on.pack()) && on.refusal() == null,
                "with shaders on the key did not choose the config's pack: " + on.pack() + ", " + on.refusal());
        // No config name: the pack Iris has loaded, unless it names none ("(off)" or "(internal)").
        check("Photon.zip".equals(ShaderPackPatcher.choosePack(true, true, "", "Photon.zip").pack()),
                "with no config name the key did not choose the loaded pack");
        for (String config : new String[] {null, "", "  "}) {
            for (String current : new String[] {"(off)", "(internal)", null}) {
                ShaderPackPatcher.Choice none = ShaderPackPatcher.choosePack(true, true, config, current);
                check(!none.ok() && none.refusal() != null && none.refusal().contains("No shader pack is selected"),
                        "config " + config + " and current " + current + " chose " + none.pack() + ", saying " + none.refusal());
            }
        }
        helper.succeed();
    }

    /** A test patch list given as a Windows path in -Dluminary.patcher.manifest is read as typed. Where a
     *  launcher made "\rain" a carriage return and "ain", the backslash and r come back; the same for \t, \n,
     *  \b and \f. Wrapping quotes and trailing line ends go, and blank counts as not set. */
    public static void patchListWindowsPaths(GameTestHelper helper) {
        String plain = "C:\\Users\\Alex\\rain\\manifest.json";
        check(plain.equals(RemotePatchList.manifestPath(plain)), "a plain path came back as " + visible(RemotePatchList.manifestPath(plain)));
        char[] controls = {'\r', '\t', '\n', '\b', '\f'};
        char[] letters = {'r', 't', 'n', 'b', 'f'};
        for (int i = 0; i < controls.length; i++) {
            String mangled = "C:\\Users\\Alex" + controls[i] + "ain\\manifest.json";
            String want = "C:\\Users\\Alex\\" + letters[i] + "ain\\manifest.json";
            String got = RemotePatchList.manifestPath(mangled);
            check(want.equals(got), "\\" + letters[i] + " turned into a control character came back as " + visible(got) + ", not " + want);
        }
        check(plain.equals(RemotePatchList.manifestPath("\"" + plain + "\"")), "double quotes were kept: "
                + visible(RemotePatchList.manifestPath("\"" + plain + "\"")));
        check("C:/Users/Alex/manifest.json".equals(RemotePatchList.manifestPath("'C:/Users/Alex/manifest.json'")),
                "single quotes were kept: " + RemotePatchList.manifestPath("'C:/Users/Alex/manifest.json'"));
        check(plain.equals(RemotePatchList.manifestPath(plain + "\r\n")), "trailing line ends were kept: "
                + visible(RemotePatchList.manifestPath(plain + "\r\n")));
        check(plain.equals(RemotePatchList.manifestPath("  \"" + plain + "\" \n")), "spaces, quotes and a line end together were kept: "
                + visible(RemotePatchList.manifestPath("  \"" + plain + "\" \n")));
        for (String blank : new String[] {null, "", "   ", "\"\"", "\r\n"}) {
            check(RemotePatchList.manifestPath(blank) == null, "'" + visible(blank) + "' should count as not set, it gave "
                    + visible(RemotePatchList.manifestPath(blank)));
        }
        check(RemotePatchList.windowsStylePath(plain), "a backslash path is not taken as a Windows path");
        check(!RemotePatchList.windowsStylePath("C:/Users/Alex/manifest.json"), "a path with forward slashes is taken as a Windows path");
        check(!RemotePatchList.windowsStylePath("/home/alex/manifest.json"), "a Linux path is taken as a Windows path");
        check(!RemotePatchList.windowsStylePath(RemotePatchList.URL), "the patch list's web address is taken as a Windows path");
        check(!RemotePatchList.windowsStylePath("file:///C:/Users/Alex/manifest.json"), "a file address is taken as a Windows path");
        helper.succeed();
    }

    /**
     * A pack counts as patched only with this build's whole patch. A made-up pack and patch list entry in a
     * folder of their own, so no shader pack download is needed: patched, the pack is CURRENT; with one hunk
     * taken back out it is STALE. A folder holding that patch that isn't a "+ Luminary" pack is OLD_PATCH,
     * not ALREADY_PATCHED, so it can be picked; it is listed to be patched again, and its own download is
     * what gets patched when one sits beside it.
     */
    public static void halfPatchedPacks(GameTestHelper helper) {
        Path dir = tempFolder("half_patched");
        try {
            ShaderPackPatcher.Manifest release = testRelease();
            List<PatchCatalog.Pack> catalog = List.of(testPack(release));
            Path source = writeTestPack(dir.resolve("downloads").resolve(TEST_PACK_NAME));
            Path packs = Files.createDirectories(dir.resolve("shaderpacks"));
            check(ShaderPackPatcher.detect(source, catalog).supported(), "the clean test pack can't be patched: "
                    + ShaderPackPatcher.detect(source, catalog).reason());

            ShaderPackPatcher.Result result = ShaderPackPatcher.patch(source, release, packs);
            check(result.ok(), "patching the test pack failed: " + result.messages());
            Path patched = packs.resolve(ShaderPackPatcher.outputName(source));
            ShaderPackPatcher.PatchCheck whole = ShaderPackPatcher.checkPatch(patched, catalog);
            check(whole.state() == ShaderPackPatcher.PatchState.CURRENT, "a fresh patch is " + whole.state() + ": " + whole.detail());
            check(ShaderPackPatcher.detect(patched, catalog).kind() == ShaderPackPatcher.Kind.ALREADY_PATCHED,
                    "a fresh patch is " + ShaderPackPatcher.detect(patched, catalog).kind());
            check(ShaderPackPatcher.oldPatchesIn(packs, catalog).isEmpty(), "a fresh patch is listed to be patched again: "
                    + ShaderPackPatcher.oldPatchesIn(packs, catalog));

            // The second hunk taken back out of the patched copy: its find text where its replace text was.
            Path fsh = patched.resolve("shaders/final.fsh");
            ShaderPackPatcher.Hunk second = release.hunks().get(1);
            String text = Files.readString(fsh);
            String replace = String.join("\n", second.replace());
            check(text.contains(replace), "the patched copy does not hold the second hunk: " + text);
            Files.writeString(fsh, text.replace(replace, String.join("\n", second.find())));
            ShaderPackPatcher.PatchCheck half = ShaderPackPatcher.checkPatch(patched, catalog);
            check(half.state() == ShaderPackPatcher.PatchState.STALE, "a patch missing a hunk is " + half.state());
            check(!half.noLights(), "a patch missing a hunk but with this build's GLSL should still show its lights");
            check(half.release() == release, "the stale patch's release is " + half.release());
            check(half.detail().contains("patch point 2 of 2"), "the stale patch's detail does not name the missing hunk: " + half.detail());

            // The same half patch in a folder named like a download, as a pack patched in place is.
            Path folder = packs.resolve(TEST_PACK_NAME);
            copyTree(patched, folder);
            ShaderPackPatcher.Detection old = ShaderPackPatcher.detect(folder, catalog);
            check(old.kind() == ShaderPackPatcher.Kind.OLD_PATCH, "a folder holding part of the patch is " + old.kind() + ": " + old.detail());
            check(old.manifest() != null && old.manifest().id().equals(release.id()),
                    "the old patch's release is not told: " + old.manifest());
            check(old.detail().contains("not all of this build's patch"), "the old patch's detail: " + old.detail());
            List<String> listed = new ArrayList<>();
            for (ShaderPackPatcher.OldPatch o : ShaderPackPatcher.oldPatchesIn(packs, catalog)) listed.add(o.name());
            check(listed.equals(List.of(TEST_PACK_NAME, ShaderPackPatcher.outputName(source))),
                    "the packs to patch again are " + listed);

            // No download beside it: nothing to patch again from, so the player is told it needs one.
            check(ShaderPackPatcher.cleanSourceFor(folder, downloadsIn(packs), catalog) == null,
                    "a download was found with none in the folder");
            // Its download beside it, zipped as packs are downloaded: that is what gets patched again.
            Path zip = zip(source, packs.resolve(TEST_PACK_NAME + ".zip"));
            ShaderPackPatcher.Detection clean = ShaderPackPatcher.cleanSourceFor(folder, downloadsIn(packs), catalog);
            check(clean != null && clean.path().equals(zip) && clean.supported() && clean.manifest().id().equals(release.id()),
                    "the download beside the old patch was not found: " + (clean == null ? null : clean.path() + ", " + clean.kind()));
            ShaderPackPatcher.Detection forOutput = ShaderPackPatcher.cleanSourceFor(patched, downloadsIn(packs), catalog);
            check(forOutput != null && forOutput.path().equals(zip), "the stale + Luminary pack does not find its download");
            check(ShaderPackPatcher.oldPatchesIn(packs, catalog).size() == 2, "the clean download is listed to be patched again");
        } catch (IOException e) {
            throw new IllegalStateException("could not build the test pack in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /** A pack no patch list entry recognises says the list doesn't include it yet and to refresh the list or
     *  request it, and not that it "is not the one shader pack" Luminary has a patch for. It counts the
     *  packs: "(one pack)" for the jar's own catalog, Photon alone, and "(2 packs)" for a made-up catalog
     *  of two, so both wordings stay covered whatever the jar carries. */
    public static void unknownPackWording(GameTestHelper helper) {
        Path dir = tempFolder("unknown_pack");
        try {
            Path pack = dir.resolve("Mystery Pack");
            Files.createDirectories(pack.resolve("shaders"));
            Files.writeString(pack.resolve("shaders/final.fsh"), "// a pack no patch list knows\nvoid main() {\n}\n");
            List<PatchCatalog.Pack> builtIn = PatchCatalog.builtIn();
            List<PatchCatalog.Pack> two = List.of(builtIn.get(0), testPack(testRelease()));
            List<List<PatchCatalog.Pack>> catalogs = List.of(builtIn, two, List.of(builtIn.get(0)), List.of(testPack(testRelease())));
            for (List<PatchCatalog.Pack> catalog : catalogs) {
                ShaderPackPatcher.Detection d = ShaderPackPatcher.detect(pack, catalog);
                check(d.kind() == ShaderPackPatcher.Kind.NOT_RECOGNISED, "an unknown pack is " + d.kind() + ": " + d.detail());
                String detail = d.detail();
                check(detail.contains("doesn't include") && detail.contains("refresh the list or request it"),
                        "the refusal does not say to refresh the list or request the pack: " + detail);
                check(!detail.contains("is not the one shader pack") && !detail.contains("is none of the"),
                        "the refusal still has the old wording: " + detail);
                check(detail.contains("'Mystery Pack'"), "the refusal does not name the pack: " + detail);
            }
            String count = builtIn.size() == 1 ? "(one pack)" : "(" + builtIn.size() + " packs)";
            check(ShaderPackPatcher.detect(pack, builtIn).detail().contains(count),
                    "the refusal does not count the built-in packs as " + count + ": " + ShaderPackPatcher.detect(pack, builtIn).detail());
            check(ShaderPackPatcher.detect(pack, two).detail().contains("(2 packs)"),
                    "with two packs the refusal does not say 2 packs: " + ShaderPackPatcher.detect(pack, two).detail());
            check(ShaderPackPatcher.detect(pack, List.of(builtIn.get(0))).detail().contains("(one pack)"),
                    "with one pack the refusal does not say one pack");
        } catch (IOException e) {
            throw new IllegalStateException("could not write the unknown pack in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /** The jar carries the patches for Photon only, live. MakeUp, Mellow and the seven other packs are
     *  in the online list only, so built_in_packs.json lists no pack. Photon's releases are this build's
     *  patch version, and the GLSL files the patches add carry the same number: a list release only
     *  replaces one of these when its patch version is higher. */
    public static void builtInPacks(GameTestHelper helper) {
        List<PatchCatalog.Pack> packs = PatchCatalog.builtIn();
        List<String> ids = new ArrayList<>();
        for (PatchCatalog.Pack p : packs) ids.add(p.id());
        check(ids.equals(List.of("photon")), "the built-in packs are " + ids + ", not Photon alone");
        Map<String, String> statuses = PatchCatalog.builtInStatuses();
        for (PatchCatalog.Pack p : packs) {
            check(!p.versions().isEmpty(), p.id() + " has no built-in release");
            for (ShaderPackPatcher.Manifest m : p.versions()) {
                check("built-in".equals(m.origin()), p.id() + "/" + m.id() + " comes from " + m.origin() + ", not the jar");
                check(statuses.containsKey(p.id() + "/" + m.id()), p.id() + "/" + m.id() + " has no status in the jar: " + statuses);
            }
        }
        check(!statuses.isEmpty(), "the jar lists no release statuses");
        statuses.forEach((key, status) -> check("live".equals(status), key + " is built in as '" + status + "', not live"));
        String[] online = {"makeup-ultra-fast-shaders", "mellow", "complementary-reimagined", "complementary-unbound",
                "bsl-shaders", "solas-shader", "bliss-shader", "rethinking-voxels", "super-duper-vanilla"};
        for (String id : online) {
            check(statuses.keySet().stream().noneMatch(k -> k.startsWith(id + "/")), id + " is in the jar: " + statuses);
        }
        check(statuses.keySet().stream().allMatch(k -> k.startsWith("photon/")), "the jar has releases besides Photon's: " + statuses);

        // Photon's current pane hunks need patch version 33 or later. An older saved list may carry older
        // ones, so the jar's own release keeps its place unless the list's patch version is higher.
        int gen = ShaderPackPatcher.PATCH_GEN;
        check(gen >= 33, "PATCH_GEN is " + gen + ", under 33, the patch version of Photon's pane patch");
        for (PatchCatalog.Pack p : packs) {
            for (ShaderPackPatcher.Manifest m : p.versions()) {
                check(m.generation() == gen, p.id() + "/" + m.id() + " is patch version " + m.generation() + ", not this build's " + gen);
                // Lights below 0 dim everything on a surface, solid, see-through or far away, not only the light volume.
                for (String[] place : new String[][] {{"d4_deferred_shading.fsh", "fragment_color *= luminary_kept;"},
                        {"gbuffers_all_translucent.fsh", "fragment_color.rgb *= luminary_kept;"},
                        {"dh_water.fsh", "fragment_color.rgb *= luminary_kept;"},
                        {"c1_blend_layers.fsh", "water_color.rgb *= luminary_kept;"}}) {
                    check(m.hunks().stream().anyMatch(h -> h.file().endsWith(place[0]) && h.replace().stream().anyMatch(l -> l.contains(place[1]))),
                            p.id() + "/" + m.id() + " doesn't dim " + place[0] + " for lights below 0");
                }
            }
        }
        // The file and its loading code stay for a pack built in later, but today it lists none.
        Map<String, Integer> listed = PatchCatalog.builtInListGenerations();
        check(listed.isEmpty(), "built_in_packs.json still lists " + listed.keySet() + "; Photon is the only pack built in, "
                + "so tools/build_patch_list.py wasn't run after packs.json changed");
        JsonObject builtInList = JsonParser.parseString(jarText("assets/luminary/photon_patch/built_in_packs.json")).getAsJsonObject();
        check(builtInList.has("packs") && builtInList.getAsJsonArray("packs").isEmpty() && builtInList.has("updated")
                        && !builtInList.has("generated"),
                "built_in_packs.json is not the empty list tools/build_patch_list.py writes: " + builtInList.keySet());
        check(PatchCatalog.LIBRARY >= 1 && PatchCatalog.CORE_FILE.equals("shaders/luminary/luminary_core.glsl"),
                "the library is " + PatchCatalog.LIBRARY + " at " + PatchCatalog.CORE_FILE);
        Pattern define = Pattern.compile("#define LUMINARY_PATCH_GEN (\\d+)");
        for (String file : PATCH_GLSL) {
            Matcher m = define.matcher(jarText(PATCH_FILES + file));
            check(m.find(), file + " in the jar has no LUMINARY_PATCH_GEN");
            int said = Integer.parseInt(m.group(1));
            check(said == gen, file + " in the jar says LUMINARY_PATCH_GEN " + said + ", not " + gen);
            check(!m.find(), file + " in the jar defines LUMINARY_PATCH_GEN twice");
        }
        helper.succeed();
    }

    /** The patch list saved for later sessions sits at config/luminary/shaderpack-patches.json, in the
     *  loader's config folder, where every build has saved it. */
    public static void savedPatchListLocation(GameTestHelper helper) {
        Path saved = RemotePatchList.savedFile();
        Path config = Env.configDir();
        check(saved.equals(config.resolve("luminary").resolve("shaderpack-patches.json")),
                "the patch list is saved at " + saved + ", not in " + config.resolve("luminary"));
        check(saved.getParent().getParent().equals(config) && saved.getParent().getFileName().toString().equals("luminary")
                && saved.getFileName().toString().equals("shaderpack-patches.json"), "the saved patch list is at " + saved);
        helper.succeed();
    }

    /**
     * With Photon, a stained glass pane passes exactly its own share of the light, as glass blocks do: the
     * floor that kept at least 60% of the light through any pane is gone. Both Photon manifests in the jar
     * still carry the pane hunks (panes stored at block ids 97 to 112, the pane row in get_tint and the
     * voxelization shift up to those ids, 16 for v1.4 and 33 for v1.2), and the floodfill hunks name neither
     * LUMINARY_PANE_KEEP nor luminary_pane_tint, so a dark pane's tint reaches the light volume as it is.
     */
    public static void photonPaneTint(GameTestHelper helper) {
        String floodfill = "shaders/include/lighting/lpv/floodfill.glsl";
        String voxelization = "shaders/include/lighting/lpv/voxelization.glsl";
        Map<String, String> shifts = new LinkedHashMap<>();
        shifts.put("photon_v1.4", "block_id += 16u;");
        shifts.put("photon_v1.2", "block_id += 33u;");
        for (Map.Entry<String, String> shift : shifts.entrySet()) {
            String id = shift.getKey();
            JsonObject manifest = photonManifest(id);
            List<String> flood = replaces(manifest, floodfill);
            String all = String.join("\n", flood);
            check(all.contains(PANE_HUNK) && all.contains("97u <= block_id && block_id < 113u"),
                    id + ": the floodfill hunks do not take panes as block ids 97 to 112");
            check(!all.contains(PANE_KEEP) && !all.contains("luminary_pane_tint"),
                    id + ": the floodfill hunks still keep a floor of light through a pane (LUMINARY_PANE_KEEP or luminary_pane_tint)");
            // The pane's row of tint colours is its block id less 97, read in get_tint.
            check(flood.stream().anyMatch(r -> r.startsWith("vec3 get_tint(uint block_id, bool is_transparent) {")
                            && r.contains("luminary_is_pane(block_id)") && r.contains("int(block_id) - 97")),
                    id + ": get_tint does not read a pane's tint at its block id less 97");
            check(all.contains("sqr(get_tint(block_id, transparent))"), id + ": the floodfill no longer squares the tint");
            check(String.join("\n", replaces(manifest, voxelization)).contains(shift.getValue()),
                    id + ": the voxelization hunks do not store panes with " + shift.getValue());
            // Luminary's seed (luminary_voxel_open in luminary.glsl) takes one range of ids light passes, set
            // before luminary.glsl is included. It has to reach the panes at 97 to 112, as the floodfill does.
            String csh = String.join("\n", replaces(manifest, "shaders/program/lpv/floodfill.csh"));
            check(csh.contains("#define LUMINARY_TINT_ID_END 113u")
                            && csh.indexOf("LUMINARY_TINT_ID_END 113u") < csh.indexOf("lpv/luminary.glsl"),
                    id + ": Luminary's seed range does not reach the panes at 97 to 112");
            // Nowhere else in the patch either: no file the patch touches keeps a pane floor.
            for (JsonElement h : manifest.getAsJsonArray("hunks")) {
                String text = h.toString();
                check(!text.contains(PANE_KEEP) && !text.contains("luminary_pane_tint"),
                        id + ": a hunk in " + h.getAsJsonObject().get("file").getAsString() + " still keeps a pane floor");
            }
        }
        helper.succeed();
    }

    /**
     * The share of light a block texture lets through, as Luminary measures it for a pack's light volume
     * (luminary_glassShare): per texel brightness x (1 - alpha) x colour, a fully clear texel letting all of
     * it through, averaged over the texture with nothing clamped. A texture of clear and solid texels passes
     * exactly the clear share; tinted glass, stained glass and resource-pack glass with mixed pixels follow
     * their own texels. The atlas is cut into cells every sprite's place and size are a whole number of, each
     * cell naming the sprite under its middle, and a finer atlas than the table allows gets coarser cells.
     */
    public static void glassShareRule(GameTestHelper helper) {
        float tol = 1e-5f;
        // One texel each: clear, solid, half-clear red, and a solid colour that still lets none through.
        checkShare(GlassShareMath.share(new int[] {GlassShareMath.rgba(10, 20, 30, 0)}), 1f, 1f, 1f, tol, "a clear texel");
        checkShare(GlassShareMath.share(new int[] {GlassShareMath.rgba(255, 255, 255, 255)}), 0f, 0f, 0f, tol, "a solid texel");
        float half = 1f - 128f / 255f;
        checkShare(GlassShareMath.share(new int[] {GlassShareMath.rgba(255, 0, 0, 128)}), half, 0f, 0f, tol, "a half-clear red texel");
        float blue = (1f - 89f / 255f) * (153f / 255f);
        checkShare(GlassShareMath.share(new int[] {GlassShareMath.rgba(0, 0, 153, 89)}), 0f, 0f, blue, tol, "a stained blue texel");
        // Mixed: three clear texels and one solid black one pass three quarters, with no floor and no cap.
        int clear = GlassShareMath.rgba(0, 0, 0, 0), solid = GlassShareMath.rgba(0, 0, 0, 255);
        checkShare(GlassShareMath.share(new int[] {clear, clear, clear, solid}), 0.75f, 0.75f, 0.75f, tol, "a three-quarters clear texture");
        // Tinted glass style: every texel dark and nearly solid lets almost nothing through, not a floor.
        int tinted = GlassShareMath.rgba(40, 30, 50, 230);
        float tr = (1f - 230f / 255f) * (40f / 255f);
        checkShare(GlassShareMath.share(new int[] {tinted, tinted}), tr, (1f - 230f / 255f) * (30f / 255f),
                (1f - 230f / 255f) * (50f / 255f), tol, "a tinted glass texture");

        // An atlas of two 16x16 sprites side by side: one fully clear, one half clear red over half solid.
        GlassShareMath.Atlas atlas = new GlassShareMath.Atlas(new int[] {0, 16}, new int[] {0, 0}, new int[] {16, 16},
                new int[] {16, 16}, 32, 16, GlassShareMath.MAX_SIDE);
        check(atlas.cell == 16 && atlas.cw == 2 && atlas.ch == 1, "two 16 texel sprites give cells of " + atlas.cell
                + ", " + atlas.cw + "x" + atlas.ch + ", not 16 and 2x1");
        int[] texels = new int[32 * 16];
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 32; x++) {
                texels[y * 32 + x] = x < 16 ? clear : (y < 8 ? GlassShareMath.rgba(255, 0, 0, 128) : solid);
            }
        }
        // Added in two strips of rows, as the game reads it.
        atlas.add(java.util.Arrays.copyOfRange(texels, 0, 32 * 5), 0, 5);
        atlas.add(java.util.Arrays.copyOfRange(texels, 32 * 5, 32 * 16), 5, 11);
        checkShare(atlas.shareOf(0), 1f, 1f, 1f, tol, "the clear sprite");
        checkShare(atlas.shareOf(1), half / 2f, 0f, 0f, tol, "the half red, half solid sprite");
        check(atlas.spriteAt(0.25f, 0.5f) == 0 && atlas.spriteAt(0.75f, 0.5f) == 1,
                "texture coordinates find sprites " + atlas.spriteAt(0.25f, 0.5f) + " and " + atlas.spriteAt(0.75f, 0.5f));
        // The table as uploaded: each measured cell has its sprite's share and alpha -1, which a pack tells from
        // an unbound sampler (alpha 1) and from the block atlas (alpha 0 to 1).
        float[] table = atlas.table();
        check(table.length == 2 * 4, "the two-cell table holds " + table.length + " floats, not 8");
        checkShare(new float[] {table[0], table[1], table[2]}, 1f, 1f, 1f, tol, "the clear sprite's cell");
        checkShare(new float[] {table[4], table[5], table[6]}, half / 2f, 0f, 0f, tol, "the half red sprite's cell");
        check(table[3] == GlassShareMath.MEASURED && table[7] == GlassShareMath.MEASURED && GlassShareMath.MEASURED < -0.5f,
                "a measured cell's alpha is " + table[3] + " and " + table[7] + ", not below -0.5");

        // A padded atlas: sprites at odd places get one texel cells, and a cell outside every sprite names none.
        GlassShareMath.Atlas padded = new GlassShareMath.Atlas(new int[] {1}, new int[] {1}, new int[] {4},
                new int[] {4}, 8, 8, GlassShareMath.MAX_SIDE);
        check(padded.cell == 1 && padded.cellSprite[0] == -1 && padded.cellSprite[1 * 8 + 1] == 0 && padded.cellSprite[5 * 8 + 5] == -1,
                "a padded sprite's cells are wrong: cell " + padded.cell);
        float[] paddedTable = padded.table();
        check(paddedTable[3] == GlassShareMath.UNKNOWN && paddedTable[(1 * 8 + 1) * 4 + 3] == GlassShareMath.MEASURED
                        && paddedTable[0] == 0f && paddedTable[1] == 0f && paddedTable[2] == 0f,
                "a cell outside every sprite must read 0, 0, 0 and alpha 1, and the sprite's own cell alpha -1");
        // Past the table's side the cells grow: 64 texels across, 8 texel sprites, at most 4 cells a side.
        GlassShareMath.Atlas coarse = new GlassShareMath.Atlas(new int[] {0, 8}, new int[] {0, 0}, new int[] {8, 8},
                new int[] {8, 8}, 64, 64, 4);
        check(coarse.cell == 16 && coarse.cw == 4 && coarse.ch == 4, "a fine atlas gives cells of " + coarse.cell
                + ", " + coarse.cw + "x" + coarse.ch + ", not 16 and 4x4");
        helper.succeed();
    }

    static void checkShare(float[] got, float r, float g, float b, float tol, String what) {
        check(Math.abs(got[0] - r) <= tol && Math.abs(got[1] - g) <= tol && Math.abs(got[2] - b) <= tol,
                what + " lets through " + java.util.Arrays.toString(got) + ", not [" + r + ", " + g + ", " + b + "]");
    }

    /**
     * Glass in Photon's light volume follows its texture. Both Photon manifests in the jar store each glass
     * voxel's measured share in luminary_glass_img (declared for every volume size in shaders.properties),
     * read from luminary_glassShare in the voxelization; the floodfill tints light entering such a voxel by
     * that share (luminary_gather_glass) and keeps Photon's own colour only for voxels with no share, as
     * before Luminary has measured. Clear glass and glass panes move to block id 113 so they get a share
     * too. With Colored Lights and Light Volume both off, the fog pass reads the shadow and glass maps and
     * the projector picture (the adapter defines LUMINARY_MAPS and LUMINARY_VOL_SHADOWS under
     * #ifndef LUMINARY_LPV). A cell counts as measured only at alpha -1, a word records which of its own faces
     * were drawn so the hidden middle of a deep run of glass counts as the same glass, a block the voxel map
     * leaves out marks its voxel so glass beside it never takes it for that middle, the volume's alpha carries
     * the share of light that never crossed glass so glass two or more deep under a carpet, round glowstone or
     * behind wool still colours what comes through its hidden first layer, a light's seed that never crossed glass
     * counts in that share and is coloured where it is seeded inside glass, a light on glass or a pane is seeded
     * in the air on its own side and a light inside glass in the glass, and the library's projector is as it was
     * in r46.
     */
    public static void photonGlassShare(GameTestHelper helper) {
        for (String id : List.of("photon_v1.4", "photon_v1.2")) {
            JsonObject manifest = photonManifest(id);
            String props = String.join("\n", replaces(manifest, "shaders/shaders.properties"));
            for (int size : new int[] {64, 96, 128, 256, 512}) {
                check(props.contains("image.luminary_glass_img = luminary_glass_sampler red_integer r32ui unsigned_int true false "
                        + size + " " + size + " " + size), id + ": no glass share image for a volume of " + size);
            }
            String blocks = String.join("\n", replaces(manifest, "shaders/block.properties"));
            check(blocks.contains("block.10113 = glass glass_pane"), id + ": clear glass and panes are not at block id 113");
            String vox = String.join("\n", replaces(manifest, "shaders/include/lighting/lpv/voxelization.glsl"));
            check(vox.contains("void luminary_glass_voxel(vec3 voxel_pos, bool voxelized)") && vox.contains("luminary_glassShare")
                            && vox.contains("block_id == 113u"),
                    id + ": the voxelization does not store each glass voxel's measured share");
            check(vox.contains("if (!(share.a < -0.5)) {"),
                    id + ": the voxelization takes a cell as measured without alpha -1, so an unbound table or the atlas reads as glass");
            check(vox.contains("1u << uint(24 + face)"), id + ": a glass word does not record which of its own faces were drawn");
            check(vox.contains("if (!voxelized && max_of(n) > 0.99 && plane > 0.47) luminary_glass_mark(cell);")
                            && vox.contains("luminary_glass_voxel(voxel_pos, is_voxelized);"),
                    id + ": a block Photon's voxel map leaves out (a carpet, snow) is not marked, so glass under it takes light uncoloured");
            String shadow = String.join("\n", replaces(manifest, "shaders/program/shadow.vsh"));
            check(shadow.contains("uniform uimage3D luminary_glass_img;") && shadow.contains("uniform sampler2D luminary_glassShare;"),
                    id + ": shadow.vsh does not declare the share image and table");
            String flood = String.join("\n", replaces(manifest, "shaders/include/lighting/lpv/floodfill.glsl"));
            check(flood.contains("vec3 luminary_gather_glass(") && flood.contains("luminary_holds_glass(luminary_word) ? vec3(1.0) : sqr(get_tint(block_id, transparent))"),
                    id + ": the floodfill does not tint light by the measured share");
            check(flood.contains("(word & (1u << uint(24 + i))) == 0u") && flood.contains("texelFetch(voxel_sampler, n, 0).x == 0u"),
                    id + ": the floodfill colours light again in the middle of a run of glass three or more deep");
            check(flood.contains("(word & 0x40800000u) == 0u"),
                    id + ": the floodfill takes the open side of glass that isn't a whole block for the middle of a run");
            check(flood.contains("float luminary_uncoloured(sampler3D light_sampler, ivec3 previous_pos, ivec3 pos, uint word) {")
                            && flood.contains("imageStore(light_img, pos, vec4(light, luminary_alpha));")
                            && flood.contains("hidden ? mix(vec3(1.0), pass, clamp(neighbour.a, 0.0, 1.0)) : pass")
                            && flood.contains("max_of(get_tint(b, id >= 128u)) > 0.0"),
                    id + ": glass two deep under a carpet, round glowstone or behind wool lets light through its hidden first layer uncoloured");
            check(flood.contains("share = share * luminary_lpv_keep + 7.35 * open;")
                            && flood.contains("emitted_light -= luminary_seed_open * (1.0 - sqr(luminary_glass_share(luminary_word)));"),
                    id + ": a light inside glass leaves it uncoloured");
            String csh = String.join("\n", replaces(manifest, "shaders/program/lpv/floodfill.csh"));
            check(csh.contains("uniform usampler3D luminary_glass_sampler;"), id + ": floodfill.csh does not read the share image");
            // Clear glass stays out of the voxel map, so the seed reads the glass words to put a light snapped onto
            // glass or a pane into the air on its own side, and a light inside glass into the glass.
            check(csh.contains("#define LUMINARY_GLASS_WORDS") && csh.indexOf("#define LUMINARY_GLASS_WORDS") < csh.indexOf("lpv/luminary.glsl"),
                    id + ": a light on clear glass or a clear pane is seeded in the glass and coloured on its own side");
        }
        String adapter = jarText(PATCH_FILES + "shaders/include/lighting/lpv/luminary.glsl");
        int composite = adapter.indexOf("#ifdef PROGRAM_COMPOSITE0");
        int noLpv = adapter.indexOf("#ifndef LUMINARY_LPV", composite);
        check(composite >= 0 && noLpv > composite && adapter.indexOf("#define LUMINARY_VOL_SHADOWS", noLpv) > noLpv
                        && adapter.indexOf("#define LUMINARY_MAPS", noLpv) > noLpv,
                "with no light volume, Photon's fog pass does not read the shadow and glass maps");
        check(adapter.contains("vec3 luminary_seed_open = vec3(0.0);")
                        && adapter.contains("open = light.glassTint > 0.0 && all(equal(through_glass, vec3(1.0)));")
                        && adapter.split("const vec3 luminary_seed_open = vec3\\(0\\.0\\);", -1).length == 3,
                "Photon's seed does not say which of its light never crossed glass, in every build of luminary.glsl");
        // Each read of the glass words sits whole inside its #ifdef: only floodfill declares the sampler, and the
        // deferred, fog and translucent programs that also include this file would not compile without it.
        check(adapter.contains("#ifdef LUMINARY_GLASS_WORDS\n"
                        + "    if (raw == 0u && (texelFetch(luminary_glass_sampler, cell, 0).x & 0x7F000000u) != 0u) return false;\n"
                        + "#endif\n"),
                "Photon's seed takes a clear glass voxel for empty");
        check(adapter.contains("#ifdef LUMINARY_GLASS_WORDS\n"
                        + "    bool  pane   = false;\n"
                        + "    // A light on the volume's far edge has its voxel one past the last: no word there.\n"
                        + "    uint  word   = clamp(cell, ivec3(0), voxel_volume_size - 1) == cell\n"
                        + "                 ? texelFetch(luminary_glass_sampler, cell, 0).x : 0u;\n"
                        + "    if ((word & 0x7F000000u) != 0u) {\n"
                        + "        bool inner = (word & 0x40000000u) != 0u;\n"
                        + "        pane    = inner && (word & 0x3F000000u) == 0u;   // slime and honey draw the block's faces too\n"
                        + "        reach   = pane ? 0.4375 : 0.0625;\n"
                        + "        reach_y = inner ? 0.078125 : 0.0625;\n"
                        + "    }\n"
                        + "#endif\n")
                        && adapter.contains("if (dist[k] < min(best_d, k < 2 ? reach_y : reach) && luminary_voxel_empty(voxels, cell + faces[k])) {")
                        && adapter.contains("if (best_d < 2.0 || reach < 2.0 || luminary_voxel_open(voxels, cell)) return best;"),
                "Photon's seed moves a light inside glass, or on glass with its own side full, out of the glass uncoloured");
        String core = jarText(PATCH_FILES + PatchCatalog.CORE_FILE);
        int projector = core.indexOf("vec3 luminary_projector(LuminaryLight light, vec3 world_pos) {");
        int projectorEnd = core.indexOf("\n}\n", projector);
        check(projector >= 0 && projectorEnd > projector && !core.substring(projector, projectorEnd).contains("textureSize(luminary_gobo"),
                "the library's projector must leave a light with no picture bound out, as r46 did, not light it white");
        helper.succeed();
    }

    /**
     * The projector's beam in Photon's air (R47-01). The library keeps a tenth of a projector's light in the air
     * unless a pack sets LUMINARY_VOL_GOBO, so Complementary and BSL are as they were, and it puts the picture in
     * that light wherever the program has the picture, in luminary_volume and in the luminary_volume_at that
     * Photon's light volume fog calls at each step. Photon's fog pass (c0_vl.fsh, PROGRAM_COMPOSITE0) gives the
     * projector its whole light and declares the picture in every mode, before the maps it reads only with no
     * light volume, and with the picture declared that way the light in the air stops at the picture's frame,
     * as on surfaces, so a cone set wider than the frame puts no plain light beside it. Without LUMINARY_GOBO,
     * as in Complementary and BSL, that air keeps its plain light as before. The projector still seeds nothing
     * into the light volume, and both Photon manifests still
     * draw Luminary's light in the air from the fog march with the volume on and from luminary_volume without
     * its fog, so the shaft is drawn in every mode.
     */
    public static void photonGoboBeam(GameTestHelper helper) {
        String core = jarText(PATCH_FILES + PatchCatalog.CORE_FILE);
        check(core.contains("#ifndef LUMINARY_VOL_GOBO\n#define LUMINARY_VOL_GOBO 0.1\n#endif\n")
                        && core.split("#define LUMINARY_VOL_GOBO", -1).length == 2,
                "the library's projector share in the air is not a tenth unless a pack sets it");
        check(core.contains("if (i == luminary_goboOwner) energy *= LUMINARY_VOL_GOBO;"),
                "the library no longer scales the projector's light in the air by LUMINARY_VOL_GOBO");
        check(core.contains("#ifdef LUMINARY_PICTURE\n"
                        + "            if (i == luminary_goboOwner && light.type == 2) v *= luminary_projector_air(light, p);\n"),
                "luminary_volume puts the projector's picture in its beam only with LUMINARY_VOL_SHADOWS");
        check(core.contains("vec3 luminary_volume_light_at(int i, vec3 shift, vec3 world_pos) {\n"
                        + "    LuminaryLight light = luminary_light(i, shift);\n"
                        + "    vec3 v = luminary_volume_light(light, i, world_pos, vec3(1.0));\n"
                        + "#ifdef LUMINARY_PICTURE\n"
                        + "    if (i == luminary_goboOwner && light.type == 2 && any(greaterThan(v, vec3(0.0)))) v *= luminary_projector_air(light, world_pos);\n"
                        + "#endif\n"
                        + "    return v;\n"
                        + "}\n"),
                "luminary_volume_at's light has no projector picture");
        int at = core.indexOf("vec3 luminary_volume_at(vec3 world_pos) {");
        int atEnd = core.indexOf("\n}\n", at);
        check(at >= 0 && atEnd > at, "the library has no luminary_volume_at");
        String atBody = core.substring(at, atEnd);
        check(atBody.split("luminary_volume_light_at\\(i, shift, world_pos\\)", -1).length == 4
                        && !atBody.contains("luminary_volume_light("),
                "a loop of luminary_volume_at leaves the projector's picture out");
        check(core.contains("vec3 luminary_projector_air(LuminaryLight light, vec3 world_pos) {\n"
                        + "#ifdef LUMINARY_GOBO\n"
                        + "    vec2  frame_xy;\n"
                        + "    float depth;\n"
                        + "    if (!luminary_spotProject(luminary_spotFrame(light), world_pos, LUMINARY_SHADOW_NEAR, frame_xy, depth)) return vec3(0.0);\n"
                        + "#endif\n"
                        + "    return luminary_projector(light, world_pos);\n"
                        + "}\n"),
                "with LUMINARY_GOBO, the projector's light in the air doesn't stop at the picture's frame");
        int projector = core.indexOf("vec3 luminary_projector(LuminaryLight light, vec3 world_pos) {");
        int projectorAir = core.indexOf("vec3 luminary_projector_air(LuminaryLight light, vec3 world_pos) {");
        int lightAt = core.indexOf("vec3 luminary_volume_light_at(");
        check(projector >= 0 && projectorAir > projector && lightAt > projectorAir,
                "luminary_volume_light_at comes before luminary_projector or luminary_projector_air");

        String adapter = jarText(PATCH_FILES + "shaders/include/lighting/lpv/luminary.glsl");
        int composite = adapter.indexOf("#ifdef PROGRAM_COMPOSITE0");
        int noLpv = adapter.indexOf("#ifndef LUMINARY_LPV", composite);
        int include = adapter.indexOf("#include \"/luminary/luminary_core.glsl\"");
        int share = adapter.indexOf("#define LUMINARY_VOL_GOBO 1.0\n", composite);
        int gobo = adapter.indexOf("#define LUMINARY_GOBO\n", composite);
        check(composite >= 0 && noLpv > composite && include > noLpv,
                "Photon's adapter has no fog pass section before the library");
        check(share > composite && share < noLpv && gobo > composite && gobo < noLpv,
                "Photon's fog pass does not give the projector its whole light with its picture in every mode");
        check(adapter.split("#define LUMINARY_VOL_GOBO", -1).length == 2 && adapter.split("#define LUMINARY_GOBO\n", -1).length == 2,
                "Photon's adapter sets the projector's share or picture outside its fog pass");
        check(adapter.contains("if (light.type == 2 && i == luminary_goboOwner) continue;")
                        && adapter.contains("if (!is_inside_voxel_volume(voxel_center) || i == luminary_goboOwner) continue;"),
                "the projector seeds Photon's light volume, which would light surfaces with a plain glow");
        check(adapter.contains("vec3 get_luminary_vol_emission(vec3 world_pos) {")
                        && adapter.contains("    return luminary_volume_at(world_pos);\n")
                        && adapter.contains("    return luminary_volume(ray_origin_world, ray_end_world, cameraPosition, dither)\n"),
                "Photon's adapter no longer draws Luminary's light in the air from the library");

        for (String id : List.of("photon_v1.4", "photon_v1.2")) {
            JsonObject manifest = photonManifest(id);
            String fog = String.join("\n", replaces(manifest, "shaders/include/fog/lpv_fog.glsl"));
            check(fog.contains("light += get_luminary_vol_emission(dithered_position_world);")
                            && fog.contains("luminary_vol_begin(ray_origin_world, ray_direction_world, ray_length);"),
                    id + ": Photon's light volume fog no longer adds Luminary's light at each step");
            String vl = String.join("\n", replaces(manifest, "shaders/program/c0_vl.fsh"));
            check(vl.contains("fog_scattering += get_luminary_fog(world_start_pos, world_end_pos, dither);")
                            && vl.contains("#define LUMINARY_BUFFERS"),
                    id + ": Photon's fog pass draws no Luminary light in the air without the light volume's fog");
        }
        helper.succeed();
    }

    /**
     * Where Photon's light volume seeds a Soft Block Dimming light beside a pane or inside slime or honey (r49,
     * glass cases A and B). B: slime and honey carry the inner bit as a pane does, but they also draw the faces of
     * the whole block, which a pane never does, so only an inner word with no face bits takes a pane's 7/16 on
     * the sides; slime and honey take a whole block's sixteenth, so a light inside one off its middle keeps its
     * seed in the block and is coloured once as it leaves, as at the middle. A: a light at your feet on soul
     * sand or mud pressed against a pane railing, within 9/64 of the top, either in the pane's block with no
     * air within reach, a block that isn't glass on its own side and air or a pane above it, or in the soul
     * sand under the railing with the pane above, seeds the voxel above the nearest side within 7/16 that holds
     * a block that isn't glass, where you stand, so only light that crosses the pane is coloured. Under the
     * railing the side must be nearer than any air the face neighbours found, which at a floor's edge or under a
     * floor one block thick is beyond the railing or under the floor. The step sits inside the glass words'
     * #ifdef, after the face neighbours and before the light's own voxel is chosen, and only the voxel holding
     * the light or one of the 26 round it can be the seed. Where these seeds land on the GPU is proven offline
     * (work/r49/proof/seed, SeedProof).
     */
    public static void photonSeedBesideGlass(GameTestHelper helper) {
        String adapter = jarText(PATCH_FILES + "shaders/include/lighting/lpv/luminary.glsl");
        int fn = adapter.indexOf("ivec3 luminary_seed_cell(usampler3D voxels, vec3 voxel_center) {");
        int end = adapter.indexOf("\n}\n", fn);
        check(fn >= 0 && end > fn, "Photon's adapter has no luminary_seed_cell");
        String seed = adapter.substring(fn, end);
        check(seed.contains("        pane    = inner && (word & 0x3F000000u) == 0u;")
                        && seed.contains("        reach   = pane ? 0.4375 : 0.0625;\n")
                        && seed.contains("        reach_y = inner ? 0.078125 : 0.0625;\n"),
                "slime and honey take a pane's 7/16 on the sides, so a light inside one off its middle seeds the air uncoloured");
        String step = "#ifdef LUMINARY_GLASS_WORDS\n"
                + "    // A light at your feet on soul sand or mud, whose top is an eighth down, pressed against a pane railing.\n";
        int a = seed.indexOf(step);
        int firstLoop = seed.indexOf("if (dist[k] < min(best_d, k < 2 ? reach_y : reach) && luminary_voxel_empty(voxels, cell + faces[k])) {");
        int fallback = seed.indexOf("if (best_d < 2.0 || reach < 2.0 || luminary_voxel_open(voxels, cell)) return best;");
        check(a > firstLoop && firstLoop >= 0 && fallback > a,
                "Photon's seed has no step for a light beside a pane with the block on its own side full, or it is out of order");
        String body = seed.substring(a, fallback);
        int endif = body.indexOf("#endif\n");
        check(endif > 0, "the seed's step beside a pane is not closed by its #endif");
        body = body.substring(0, endif);
        check(body.contains("ivec3 above = cell + ivec3(0, 1, 0);")
                        && body.contains("bool beside_pane = pane && best_d >= 2.0 && (luminary_voxel_empty(voxels, above) || luminary_pane_voxel(above));")
                        && body.contains("bool under_pane  = reach >= 2.0 && !luminary_voxel_open(voxels, cell) && luminary_pane_voxel(above);")
                        && body.contains("if ((beside_pane || under_pane) && dist[0] < 0.140625) {")
                        && body.contains("for (int k = 2; k < 6; k++) {"),
                "the seed's step beside a pane runs for more than a pane's block with no face neighbour and air or a pane above,"
                        + " or the block under a pane, with a light within 9/64 of its top");
        check(seed.contains("    uint  word   = clamp(cell, ivec3(0), voxel_volume_size - 1) == cell\n"
                        + "                 ? texelFetch(luminary_glass_sampler, cell, 0).x : 0u;\n"),
                "Photon's seed reads the glass word of a light's voxel past the light volume's edge");
        int pv = adapter.indexOf("bool luminary_pane_voxel(ivec3 cell) {");
        check(pv >= 0 && pv < fn && adapter.indexOf("return (word & 0x40000000u) != 0u && (word & 0x3F000000u) == 0u;", pv) > pv,
                "Photon's adapter has no test for a voxel holding a pane before the seed, or it takes slime and honey");
        check(body.contains("if (dist[k] >= min(best_d, 0.4375) || clamp(side, ivec3(0), voxel_volume_size - 1) != side) continue;")
                        && body.contains("if (luminary_voxel_empty(voxels, side)) continue;")
                        && body.contains("if ((texelFetch(luminary_glass_sampler, side, 0).x & 0x7F000000u) != 0u) continue;")
                        && body.contains("if (!luminary_voxel_empty(voxels, side + ivec3(0, 1, 0))) continue;")
                        && body.contains("best   = side + ivec3(0, 1, 0);\n            best_d = dist[k];\n"),
                "the seed beside a pane does not go above the nearest full block on the light's own side, or only when that block isn't glass and the voxel above is empty");
        check(adapter.split(java.util.regex.Pattern.quote("(beside_pane || under_pane) && dist[0] < 0.140625"), -1).length == 2,
                "Photon's adapter has the step beside a pane twice, or not at all");
        int emit = adapter.indexOf("if (voxel_pos == luminary_seed_cell(voxels, voxel_center)) {");
        int guard = adapter.indexOf("if (any(greaterThan(abs(vec3(voxel_pos) - floor(voxel_center)), vec3(1.0)))) continue;");
        check(guard > end && emit > guard && adapter.indexOf("if (light.blockShadows > 0.5) {") < guard
                        && adapter.indexOf("if (!is_inside_voxel_volume(voxel_center) || i == luminary_goboOwner) continue;") < guard,
                "Photon's light volume does not try the 26 voxels round a Soft Block Dimming light as its seed, so a light at your feet"
                        + " against a pane railing has no seed where you stand");
        helper.succeed();
    }

    /**
     * Fancy has 12 shadow slots for spot and panel lights and 4 for point lights. Fourteen directional and
     * five point lights casting shadows leave 3 without one; the light selected in the editor gets its slot
     * first, the rest go in list order, and the editor's line counts the 3. One directional projector, the
     * one whose picture shows, comes before the selected light; with one slot that leaves the selected light
     * out, and the line says so. When the maps have room for fewer casters than were picked (GL's layer
     * limit or its memory), the last picked are left out and counted the same way. clear() forgets it all.
     */
    public static void shadowSlotsFull(GameTestHelper helper) {
        int maxSpot = ShadowQuality.FANCY.maxSpotCasters, maxPoint = ShadowQuality.FANCY.maxPointCasters;
        check(maxSpot == 12 && maxPoint == 4, "Fancy's slots are " + maxSpot + " and " + maxPoint + ", not 12 and 4");
        List<LuminaryLight> lights = new ArrayList<>();
        for (int i = 0; i < 14; i++) lights.add(caster("gt_slot_spot_" + i, LuminaryLight.Type.DIRECTIONAL, LuminaryLight.ShadowMode.BOTH));
        for (int i = 0; i < 5; i++) lights.add(caster("gt_slot_point_" + i, LuminaryLight.Type.POINT, LuminaryLight.ShadowMode.BOTH));
        // Two that want no slot: one with no shadows, and one that is off.
        lights.add(caster("gt_slot_no_shadow", LuminaryLight.Type.DIRECTIONAL, LuminaryLight.ShadowMode.NONE));
        LuminaryLight dark = caster("gt_slot_dark", LuminaryLight.Type.POINT, LuminaryLight.ShadowMode.BOTH);
        dark.setBrightness(0f);
        lights.add(dark);
        // The last directional light, which list order alone would leave out.
        LuminaryLight selected = lights.get(13);
        try {
            List<LuminaryLight> spot = new ArrayList<>(), point = new ArrayList<>();
            int left = ShadowManager.pickCasters(lights, selected.getId(), maxSpot, maxPoint, spot, point);
            check(left == 3, left + " lights were left out, not 3");
            List<LuminaryLight> wantSpot = new ArrayList<>();
            wantSpot.add(selected);
            wantSpot.addAll(lights.subList(0, 11));
            check(spot.equals(wantSpot),
                    "the spot slots went to " + lightNames(spot) + ", not the selected light first and then list order");
            check(point.equals(lights.subList(14, 18)), "the point slots went to " + lightNames(point));
            check(ShadowManager.spotLeftOut() == 2 && ShadowManager.pointLeftOut() == 1,
                    "left out: " + ShadowManager.spotLeftOut() + " spot and " + ShadowManager.pointLeftOut() + " point, not 2 and 1");
            check(ShadowManager.spotCap() == 12 && ShadowManager.pointCap() == 4,
                    "the pick's caps are " + ShadowManager.spotCap() + " and " + ShadowManager.pointCap());
            check(ShadowManager.selectedLeftOut() == null, "the selected light was left out");
            String hint = ShadowManager.slotHint(false, false, false, ShadowManager.spotLeftOut(), ShadowManager.pointLeftOut(),
                    ShadowManager.spotCap(), ShadowManager.pointCap());
            check("Slots full: 3 lights cast no shadow".equals(hint), "the editor's line reads '" + hint + "'");
            check("Slots full: 1 light casts no shadow".equals(ShadowManager.slotHint(false, false, false, 0, 1, 12, 4)),
                    "for one light the line reads '" + ShadowManager.slotHint(false, false, false, 0, 1, 12, 4) + "'");
            check(ShadowManager.slotHint(false, false, false, 0, 0, 12, 4).isEmpty(), "with nothing left out there is still a line");

            // Room for only 10 spot maps and 3 point lights: the last picked of each go without, are counted
            // with the rest, and the caps the line names are the room there was.
            ShadowManager.trimToRoom(spot, point, 10, 3, selected.getId());
            check(spot.equals(wantSpot.subList(0, 10)) && point.equals(lights.subList(14, 17)),
                    "with less room the slots went to " + lightNames(spot) + " and " + lightNames(point));
            check(ShadowManager.spotLeftOut() == 4 && ShadowManager.pointLeftOut() == 2
                            && ShadowManager.spotCap() == 10 && ShadowManager.pointCap() == 3,
                    "with less room: left out " + ShadowManager.spotLeftOut() + " and " + ShadowManager.pointLeftOut()
                            + ", caps " + ShadowManager.spotCap() + " and " + ShadowManager.pointCap());
            check(ShadowManager.selectedLeftOut() == null, "the selected light, picked first, was trimmed");

            // Only one projector's picture shows at a time, so one directional projector comes before the
            // selected light, for its picture. The other three, with no shadow of their own, want no slot,
            // so at Fancy the selected light still gets one. With one spot slot it is left out, and the line
            // says so.
            List<LuminaryLight> withProjectors = new ArrayList<>(lights);
            for (int i = 0; i < 4; i++) {
                LuminaryLight projector = caster("gt_slot_projector_" + i, LuminaryLight.Type.DIRECTIONAL, LuminaryLight.ShadowMode.NONE);
                projector.setGoboIndex(1);
                withProjectors.add(projector);
            }
            LuminaryLight firstProjector = withProjectors.get(lights.size());
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(withProjectors, selected.getId(), maxSpot, maxPoint, spot, point);
            check(spot.size() == 12 && spot.get(0) == firstProjector && spot.get(1) == selected
                            && spot.stream().filter(LuminaryLight::isProjector).count() == 1,
                    "the spot slots went to " + lightNames(spot) + ", not one projector and then the selected light");
            check(firstProjector.getId().equals(ShadowManager.pickedImageOwner()),
                    "the picture went to " + ShadowManager.pickedImageOwner() + ", not the first projector in the list");
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(withProjectors, selected.getId(), 1, maxPoint, spot, point);
            check(spot.equals(List.of(firstProjector)), "with one spot slot it went to " + lightNames(spot));
            check(selected.getId().equals(ShadowManager.selectedLeftOut()), "the selected light left out is not reported");
            String selectedHint = ShadowManager.slotHint(true, false, false, ShadowManager.spotLeftOut(), ShadowManager.pointLeftOut(),
                    ShadowManager.spotCap(), ShadowManager.pointCap());
            check("No shadow slot left (1 of 1 in use)".equals(selectedHint), "for the selected light the line reads '" + selectedHint + "'");

            ShadowManager.clear();
            check(ShadowManager.spotLeftOut() == 0 && ShadowManager.pointLeftOut() == 0 && ShadowManager.selectedLeftOut() == null,
                    "clear() kept what the last pick left out");
        } finally {
            ShadowManager.clear();
        }
        helper.succeed();
    }

    /**
     * A patch list saved by an earlier build, or an online list older than the jar, doesn't replace the
     * patch the jar carries. The saved list here is one as earlier builds wrote it (bridge 3, each
     * release's patch version under its old name, "generation") with a photon_v1.4 lacking the pane
     * hunk, a made-up photon_v1.5 and a makeup_9.6, written at patch version 32, this build's, none, one
     * higher, and two values that read as none. Read as the game reads
     * config/luminary/shaderpack-patches.json and merged with the jar's packs as the patcher does, the
     * jar's photon_v1.4 (with the pane hunk, which declares luminary_is_pane) stays unless the list's
     * patch version is higher than this build's. MakeUp, which the jar no longer carries, is offered from
     * the list whatever its patch
     * version, as is any release the jar lacks; the list's order is kept with each release once, and the
     * log's set-aside lines name what the jar kept.
     */
    public static void savedListOlderThanJar(GameTestHelper helper) {
        int gen = ShaderPackPatcher.PATCH_GEN;
        List<PatchCatalog.Pack> builtIn = PatchCatalog.builtIn();
        ShaderPackPatcher.Manifest jarPhoton = release(builtIn, "photon", "photon_v1.4");
        check(jarPhoton.generation() == gen && "built-in".equals(jarPhoton.origin()), "the jar's " + describe(jarPhoton) + " is not this build's");
        check(builtIn.stream().noneMatch(p -> p.id().equals("makeup-ultra-fast-shaders")), "setup: the jar still carries MakeUp");
        check(hunkText(jarPhoton).contains(PANE_HUNK), "the jar's photon_v1.4 has no " + PANE_HUNK + ", the pane hunk");

        Path dir = tempFolder("saved_list");
        try {
            Path saved = dir.resolve("shaderpack-patches.json");
            check(RemotePatchList.readSaved(saved) == null, "a saved list that isn't there was read");
            check(RemotePatchList.readSaved(dir) == null, "a folder was read as a saved list");
            // Past the 4 MB the game reads of a saved list.
            Files.write(saved, new byte[4 * 1024 * 1024 + 1]);
            check(RemotePatchList.readSaved(saved) == null, "a saved list over 4 MB was read");

            // Each list's patch version as written, and what it reads as: a string or a fraction is none.
            JsonElement[] written = {new JsonPrimitive(gen - 1), new JsonPrimitive(gen), null, new JsonPrimitive(gen + 1),
                    new JsonPrimitive(String.valueOf(gen + 1)), new JsonPrimitive(gen + 0.5)};
            int[] reads = {gen - 1, gen, 0, gen + 1, 0, 0};
            for (int i = 0; i < written.length; i++) {
                String what = written[i] == null ? "no patch version" : "patch version " + written[i];
                boolean newer = reads[i] > gen;
                Files.writeString(saved, new Gson().toJson(olderList(written[i])), StandardCharsets.UTF_8);
                PatchListParser.Parsed parsed = RemotePatchList.readSaved(saved);
                check(parsed != null && parsed.packs().size() == 2, "the saved list with " + what + " was not read whole: "
                        + (parsed == null ? "null" : parsed.packs().size() + " packs, left out " + parsed.skipped()));
                ShaderPackPatcher.Manifest listPhoton = release(parsed.packs(), "photon", "photon_v1.4");
                ShaderPackPatcher.Manifest listMakeUp = release(parsed.packs(), "makeup-ultra-fast-shaders", "makeup_9.6");
                check(listPhoton.generation() == reads[i] && listMakeUp.generation() == reads[i],
                        "the saved list's " + what + " reads as " + listPhoton.generation() + ", not " + reads[i]);
                check("saved".equals(listPhoton.origin()) && !hunkText(listPhoton).contains(PANE_HUNK),
                        "setup: the saved photon_v1.4 is " + describe(listPhoton) + (hunkText(listPhoton).contains(PANE_HUNK) ? ", with the pane hunk" : ""));

                List<PatchCatalog.Pack> merged = PatchCatalog.merge(builtIn, parsed.packs());
                ShaderPackPatcher.Manifest usedPhoton = release(merged, "photon", "photon_v1.4");
                ShaderPackPatcher.Manifest usedMakeUp = release(merged, "makeup-ultra-fast-shaders", "makeup_9.6");
                if (newer) {
                    check(usedPhoton == listPhoton && usedMakeUp == listMakeUp, "a saved list at " + what + ", newer than this build's "
                            + gen + ", should replace the built-in patches, but " + describe(usedPhoton) + " and " + describe(usedMakeUp) + " are used");
                } else {
                    check(usedPhoton == jarPhoton && hunkText(usedPhoton).contains(PANE_HUNK), "a saved list at " + what
                            + ", not newer than this build's " + gen + ", replaced the built-in photon_v1.4: " + describe(usedPhoton) + " is used");
                }
                check(usedMakeUp == listMakeUp, "the list's makeup_9.6 at " + what + ", which the jar doesn't carry, is not offered: "
                        + describe(usedMakeUp) + " is used");
                check(ids(pack(merged, "photon").versions()).equals(List.of("photon_v1.5_gametest", "photon_v1.4", "photon_v1.2")),
                        "with " + what + " Photon's releases are " + ids(pack(merged, "photon").versions())
                                + ", not the list's order with each release once and the jar's v1.2 last");
                check("saved".equals(release(merged, "photon", "photon_v1.5_gametest").origin()),
                        "a list release the jar doesn't have is not offered at " + what);
                List<String> packIds = new ArrayList<>();
                for (PatchCatalog.Pack p : merged) packIds.add(p.id());
                check(packIds.equals(List.of("photon", "makeup-ultra-fast-shaders")), "the merged packs are " + packIds);

                List<String> aside = PatchCatalog.setAside(builtIn, parsed.packs());
                if (newer) {
                    check(aside.isEmpty(), "a newer list should set nothing aside, but the log would say " + aside);
                } else {
                    String why = (reads[i] == 0 ? " has no patch version" : " is patch version " + reads[i]) + ", not newer than this build's " + gen;
                    check(aside.equals(List.of("photon/photon_v1.4" + why)),
                            "with " + what + " the log would set aside " + aside);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not write a saved patch list in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /**
     * A release signed with a key Luminary knows may carry its own Luminary GLSL as text, live and with
     * the testing property off, which an unsigned release may not. The key is made for the test with
     * KeyPairGenerator and the list read with it as the only key, as the game reads the online list with
     * the two keys in the jar. The same release unsigned is left out, and so is the signed one when read
     * with the jar's keys. A release signed twice, by a key this Luminary doesn't know and by one it
     * knows, is taken, as while one key replaces another.
     */
    public static void signedPatchRelease(GameTestHelper helper) {
        check(PatchSigning.available(), "this Java runtime has no Ed25519, which every Java Minecraft runs on has");
        KeyPair key = ed25519(), other = ed25519();
        PatchSigning.Keys keys = PatchSigning.of(Map.of(SIGNING_TEST_KEY, key.getPublic()));
        int gen = ShaderPackPatcher.PATCH_GEN;
        String glsl = signingTestGlsl(gen, ShaderPackPatcher.LIGHTS_BINDING);

        JsonObject pack = signingTestPack();
        JsonObject signed = signRelease(pack, inlineRelease("signed_1", "live", glsl), SIGNING_TEST_KEY, key.getPrivate());
        pack.getAsJsonArray("versions").add(signed);
        PatchListParser.Parsed parsed = PatchListParser.parse(signingTestList(pack), false, null, rel -> false, "test", keys);
        check(parsed.skipped().isEmpty(), "the signed release was left out: " + parsed.skipped());
        check(parsed.packs().size() == 1 && ids(parsed.packs().get(0).versions()).equals(List.of("signed_1")),
                "the signed list reads as " + parsed.packs().size() + " packs");
        ShaderPackPatcher.Manifest m = parsed.packs().get(0).versions().get(0);
        check(m.newFiles().size() == 1 && m.newFiles().get(0).bundled() == null && glsl.equals(m.newFiles().get(0).text()),
                "the signed release's new file is not its own text: " + m.newFiles());
        check(m.generation() == gen && "test".equals(m.origin()), "the signed release reads as " + describe(m));

        JsonObject plainPack = signingTestPack();
        plainPack.getAsJsonArray("versions").add(inlineRelease("signed_1", "live", glsl));
        PatchListParser.Parsed plain = PatchListParser.parse(signingTestList(plainPack), false, null, rel -> false, "test", keys);
        check(plain.packs().get(0).versions().isEmpty() && plain.skipped().size() == 1
                        && plain.skipped().get(0).contains("carries its own text"),
                "the same release unsigned was not left out for its own text: " + plain.skipped());

        PatchListParser.Parsed jar = PatchListParser.parse(signingTestList(pack), false, null, rel -> false, "test", PatchSigning.jarKeys());
        check(jar.packs().get(0).versions().isEmpty() && jar.skipped().equals(List.of(SIGNING_TEST_PACK + "/signed_1: it is signed with key \""
                        + SIGNING_TEST_KEY + "\", which this Luminary doesn't know")),
                "read with the jar's keys the test key's release gave " + jar.skipped());
        check(PatchSigning.jarKeys().get(PatchSigning.PRIMARY_KEY_ID) != null && PatchSigning.jarKeys().get(PatchSigning.BACKUP_KEY_ID) != null,
                "the jar's keys " + PatchSigning.jarKeyText().keySet() + " don't both read");

        // Two signatures: the first by a key this Luminary doesn't know, the second by its own.
        JsonObject twicePack = signingTestPack();
        JsonObject twice = inlineRelease("signed_1", "live", glsl);
        JsonArray both = new JsonArray();
        both.add(signRelease(twicePack, twice.deepCopy(), "gametest-retired", other.getPrivate()).get("signature"));
        both.add(signRelease(twicePack, twice.deepCopy(), SIGNING_TEST_KEY, key.getPrivate()).get("signature"));
        twice.add("signature", both);
        twicePack.getAsJsonArray("versions").add(twice);
        PatchListParser.Parsed two = PatchListParser.parse(signingTestList(twicePack), false, null, rel -> false, "test", keys);
        check(two.skipped().isEmpty() && two.packs().get(0).versions().size() == 1,
                "a release signed by an unknown key and a known one was left out: " + two.skipped());
        helper.succeed();
    }

    /**
     * A signed release changed after it was signed is left out, with the reason, and only that release:
     * an unsigned release beside it in the same pack is still read. The changes: a hunk line, the pack's
     * name, a signature made by another key under the same id, a signature cut short, a signed text of
     * another format, and, signed as they are, Luminary GLSL of another patch version and GLSL that reads
     * Luminary's light buffer at another binding. Two more changes that comparing as Gson does would let
     * through: a signed whole number given a fraction too small for a double to hold (34 becomes
     * 34.00000000000000001), and a signed '?' swapped for a lone surrogate in both copies, which
     * String.getBytes would write as the same '?'.
     */
    public static void tamperedPatchRelease(GameTestHelper helper) {
        check(PatchSigning.available(), "this Java runtime has no Ed25519, which every Java Minecraft runs on has");
        KeyPair key = ed25519(), other = ed25519();
        PatchSigning.Keys keys = PatchSigning.of(Map.of(SIGNING_TEST_KEY, key.getPublic()));
        int gen = ShaderPackPatcher.PATCH_GEN, binding = ShaderPackPatcher.LIGHTS_BINDING;
        String glsl = signingTestGlsl(gen, binding);
        String quoted = "\"" + SIGNING_TEST_KEY + "\"";
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("hunk", "the signed copy of the release is not the list's");
        cases.put("pack name", "the signed copy of the pack is not the list's");
        cases.put("other key", "its signature by " + quoted + " doesn't match");
        cases.put("short signature", "its signature by " + quoted + " isn't 64 bytes");
        cases.put("format", "its signed text is not format 1");
        cases.put("old GLSL", "carries Luminary GLSL of patch version " + (gen - 1) + ", this Luminary writes " + gen);
        cases.put("other binding", "declares Luminary's light buffer somewhere other than binding " + binding);
        cases.put("patch version as a fraction", "the signed copy of the release is not the list's");
        cases.put("lone surrogate", PatchSigning.BROKEN_TEXT);
        String asked = "// a ? b", broken = "// a " + (char) 0xD800 + " b";
        for (Map.Entry<String, String> c : cases.entrySet()) {
            String what = c.getKey();
            JsonObject pack = signingTestPack();
            String text = switch (what) {
                case "old GLSL" -> signingTestGlsl(gen - 1, binding);
                case "other binding" -> signingTestGlsl(gen, ShaderPackPatcher.OLD_LIGHTS_BINDING);
                default -> glsl;
            };
            JsonObject unsigned = inlineRelease("signed_1", "live", text);
            if (what.equals("lone surrogate")) {
                unsigned.getAsJsonArray("hunks").get(0).getAsJsonObject().getAsJsonArray("replace").add(asked);
            }
            JsonObject release = signRelease(pack, unsigned, SIGNING_TEST_KEY,
                    what.equals("other key") ? other.getPrivate() : key.getPrivate());
            JsonObject signature = release.getAsJsonObject("signature");
            switch (what) {
                case "hunk" -> release.getAsJsonArray("hunks").get(0).getAsJsonObject().getAsJsonArray("replace").add("// changed");
                case "pack name" -> pack.addProperty("name", "Signing Game Test Pack (changed)");
                case "short signature" -> signature.addProperty("sig", signature.get("sig").getAsString().substring(0, 44));
                case "format" -> {
                    String payload = signature.get("payload").getAsString().replace("{\"v\":1,", "{\"v\":2,");
                    signature.addProperty("payload", payload);
                    signature.addProperty("sig", PatchSigning.sign(key.getPrivate(), payload));
                }
                case "patch version as a fraction" -> {
                    check(release.get("patchVersion").getAsInt() == gen, "setup: the signed release is not patch version " + gen);
                    release.add("patchVersion", new JsonPrimitive(new java.math.BigDecimal(gen + ".00000000000000001")));
                }
                case "lone surrogate" -> {
                    JsonArray replace = release.getAsJsonArray("hunks").get(0).getAsJsonObject().getAsJsonArray("replace");
                    check(replace.get(replace.size() - 1).getAsString().equals(asked), "setup: the signed hunk does not end with " + asked);
                    replace.set(replace.size() - 1, new JsonPrimitive(broken));
                    String payload = signature.get("payload").getAsString();
                    check(payload.contains(asked), "setup: the signed text does not hold " + asked);
                    signature.addProperty("payload", payload.replace(asked, broken));
                    check(PatchSigning.sign(key.getPrivate(), payload.replace(asked, broken)) == null,
                            "a signed text with a lone surrogate was signed");
                }
                default -> { }
            }
            pack.getAsJsonArray("versions").add(release);
            pack.getAsJsonArray("versions").add(listRelease("plain_1", "Unsigned beside it", null,
                    listHunk("shaders/final.fsh", "void main() {", "// unsigned game test")));
            PatchListParser.Parsed parsed = PatchListParser.parse(signingTestList(pack), false, null, rel -> false, "test", keys);
            check(parsed.packs().size() == 1 && ids(parsed.packs().get(0).versions()).equals(List.of("plain_1")),
                    "with the " + what + " changed the releases read are " + ids(parsed.packs().get(0).versions()) + ", not the unsigned one alone");
            check(parsed.skipped().size() == 1 && parsed.skipped().get(0).startsWith(SIGNING_TEST_PACK + "/signed_1: ")
                            && parsed.skipped().get(0).contains(c.getValue()),
                    "with the " + what + " changed the skip line is " + parsed.skipped() + ", not one saying " + c.getValue());
        }
        helper.succeed();
    }

    /**
     * A release says which level of Luminary's shader library it calls with "library", 1 when it says
     * none. One for a level above this jar's is left out with "needs a newer Luminary", and so is one
     * whose level or bridge isn't a whole number. Each release's patch version is read from
     * "patchVersion", or from "generation" in lists written before that name, "patchVersion" winning
     * when both are there.
     */
    public static void patchListLibraryAndVersion(GameTestHelper helper) {
        int library = PatchCatalog.LIBRARY;
        check(library >= 1, "PatchCatalog.LIBRARY is " + library);
        JsonObject pack = signingTestPack();
        JsonArray versions = pack.getAsJsonArray("versions");
        JsonObject hunk = listHunk("shaders/final.fsh", "void main() {", "// library game test");
        JsonObject none = listRelease("lib_none", "No library", null, hunk);
        JsonObject same = listRelease("lib_same", "This library", null, hunk);
        same.addProperty("library", library);
        JsonObject next = listRelease("lib_next", "Next library", null, hunk);
        next.addProperty("library", library + 1);
        JsonObject text = listRelease("lib_text", "Library as text", null, hunk);
        text.addProperty("library", String.valueOf(library));
        JsonObject fraction = listRelease("lib_fraction", "Library as a fraction", null, hunk);
        fraction.addProperty("library", library + 0.5);
        // A bridge a hair above this build's reads as a double equal to it; it must still be refused.
        JsonObject bridgeFraction = listRelease("bridge_fraction", "Bridge as a fraction", null, hunk);
        bridgeFraction.add("bridge", new JsonPrimitive(new java.math.BigDecimal(PatchCatalog.BRIDGE + ".00000000000000001")));
        JsonObject newName = listRelease("pv_new", "patchVersion", null, hunk);
        newName.addProperty("patchVersion", 40);
        JsonObject oldName = listRelease("pv_old", "generation", new JsonPrimitive(39), hunk);
        JsonObject bothNames = listRelease("pv_both", "patchVersion and generation", new JsonPrimitive(7), hunk);
        bothNames.addProperty("patchVersion", 41);
        for (JsonObject r : List.of(none, same, next, text, fraction, bridgeFraction, newName, oldName, bothNames)) versions.add(r.deepCopy());

        PatchListParser.Parsed parsed = PatchListParser.parse(signingTestList(pack), false, null, rel -> false, "test", PatchSigning.Keys.NONE);
        List<ShaderPackPatcher.Manifest> read = parsed.packs().get(0).versions();
        check(ids(read).equals(List.of("lib_none", "lib_same", "pv_new", "pv_old", "pv_both")), "the releases read are " + ids(read));
        String p = SIGNING_TEST_PACK + "/";
        check(parsed.skipped().equals(List.of(
                        p + "lib_next: needs a newer Luminary (library " + (library + 1) + ", this one has " + library + ")",
                        p + "lib_text: its library isn't a whole number",
                        p + "lib_fraction: its library isn't a whole number",
                        p + "bridge_fraction: its bridge isn't a whole number")),
                "the skip lines are " + parsed.skipped());
        check(release(parsed.packs(), SIGNING_TEST_PACK, "lib_none").generation() == 0, "a release with no patch version reads as "
                + describe(release(parsed.packs(), SIGNING_TEST_PACK, "lib_none")));
        check(release(parsed.packs(), SIGNING_TEST_PACK, "pv_new").generation() == 40, "\"patchVersion\": 40 reads as "
                + describe(release(parsed.packs(), SIGNING_TEST_PACK, "pv_new")));
        check(release(parsed.packs(), SIGNING_TEST_PACK, "pv_old").generation() == 39, "\"generation\": 39 reads as "
                + describe(release(parsed.packs(), SIGNING_TEST_PACK, "pv_old")));
        check(release(parsed.packs(), SIGNING_TEST_PACK, "pv_both").generation() == 41, "\"patchVersion\": 41 beside \"generation\": 7 reads as "
                + describe(release(parsed.packs(), SIGNING_TEST_PACK, "pv_both")));
        Map<String, Integer> listed = PatchListParser.generations(signingTestList(pack));
        check(listed.get(p + "pv_new") == 40 && listed.get(p + "pv_old") == 39 && listed.get(p + "pv_both") == 41,
                "the patch versions as listed are " + listed);
        helper.succeed();
    }

    /**
     * Releases in lists written before Luminary's shader library existed (patch version 33 or older, no
     * "library") add shaders/lib/luminary_lights.glsl alone, and the jar's copy of that file now includes
     * /luminary/luminary_core.glsl. Luminary adds the library to each such release, first, as the jar's
     * file, so the patched pack has the file it includes, and the pack's patched files name it. It does
     * the same for a release whose hunk includes the library, keeps one copy for a release that lists it,
     * and adds nothing to a release that never includes it. Each of the jar's own releases adds it once
     * too, listed in its manifest or not.
     */
    public static void oldListReleasesGetLibrary(GameTestHelper helper) {
        String lights = "shaders/lib/luminary_lights.glsl";
        String core = PatchCatalog.CORE_FILE;
        check(jarText(PATCH_FILES + lights).contains("#include \"/luminary/luminary_core.glsl\""),
                "setup: the jar's luminary_lights.glsl no longer includes the shader library");
        JsonObject pack = signingTestPack();
        JsonArray versions = pack.getAsJsonArray("versions");
        JsonObject hunk = listHunk("shaders/final.fsh", "void main() {", "// old list game test");
        JsonObject asName = listRelease("old_name", "Old list, file by name", new JsonPrimitive(33), hunk);
        JsonArray names = new JsonArray();
        names.add(lights);
        asName.add("newFiles", names);
        JsonObject asBundled = listRelease("old_bundled", "Old list, file as bundled", new JsonPrimitive(33), hunk);
        JsonObject bundledFile = new JsonObject();
        bundledFile.addProperty("path", lights);
        bundledFile.addProperty("bundled", lights);
        JsonArray objects = new JsonArray();
        objects.add(bundledFile);
        asBundled.add("newFiles", objects);
        JsonObject inHunk = listRelease("core_in_hunk", "Includes the library in a hunk", null,
                listHunk("shaders/final.fsh", "void main() {", "#include \"/luminary/luminary_core.glsl\""));
        JsonObject listed = listRelease("core_listed", "Lists the library", null, hunk);
        JsonArray both = new JsonArray();
        both.add(core);
        both.add(lights);
        listed.add("newFiles", both);
        JsonObject plain = listRelease("no_library", "Never includes the library", new JsonPrimitive(33), hunk);
        for (JsonObject r : List.of(asName, asBundled, inHunk, listed, plain)) versions.add(r.deepCopy());

        Set<String> jarFiles = Set.of(lights, core);
        PatchListParser.Parsed parsed = PatchListParser.parse(signingTestList(pack), false, null, jarFiles::contains, "test",
                PatchSigning.Keys.NONE);
        check(parsed.skipped().isEmpty(), "releases were left out: " + parsed.skipped());
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("old_name", List.of(core, lights));
        expected.put("old_bundled", List.of(core, lights));
        expected.put("core_in_hunk", List.of(core));
        expected.put("core_listed", List.of(core, lights));
        expected.put("no_library", List.of());
        for (Map.Entry<String, List<String>> e : expected.entrySet()) {
            ShaderPackPatcher.Manifest m = release(parsed.packs(), SIGNING_TEST_PACK, e.getKey());
            check(newFilePaths(m).equals(e.getValue()), e.getKey() + " adds " + newFilePaths(m) + ", not " + e.getValue());
            if (!m.newFiles().isEmpty() && core.equals(m.newFiles().get(0).path())) {
                check(core.equals(m.newFiles().get(0).bundled()), e.getKey() + ": the shader library is not the jar's copy");
            }
        }
        check(parsed.packs().get(0).patchedFiles().contains(core),
                "the pack's patched files don't name the shader library: " + parsed.packs().get(0).patchedFiles());
        // A manifest tools/generate_photon_patch.py wrote with the library lists it in its own place, so
        // only that it is there once is checked.
        for (PatchCatalog.Pack p : PatchCatalog.builtIn()) {
            for (ShaderPackPatcher.Manifest m : p.versions()) {
                List<String> paths = newFilePaths(m);
                check(Collections.frequency(paths, core) == 1,
                        p.id() + "/" + m.id() + ": the jar's release doesn't add the shader library once: " + paths);
            }
        }
        helper.succeed();
    }

    /** The paths a release adds, in order. */
    static List<String> newFilePaths(ShaderPackPatcher.Manifest m) {
        List<String> out = new ArrayList<>();
        for (ShaderPackPatcher.NewFile f : m.newFiles()) out.add(f.path());
        return out;
    }

    /** The made-up pack the signing tests list, and the id of the key they sign with. */
    static final String SIGNING_TEST_PACK = "gametest-signed";
    static final String SIGNING_TEST_KEY = "gametest-1";

    /** A key pair made for one test, never kept. */
    static KeyPair ed25519() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("this Java runtime can't make an Ed25519 key", e);
        }
    }

    /** The made-up pack, as a list carries it, with no releases yet. */
    static JsonObject signingTestPack() {
        return listPack(SIGNING_TEST_PACK, "Signing Game Test Pack", "shaders/final.fsh", "LUMINARY SIGNING GAME TEST");
    }

    /** Luminary GLSL as a list release might carry it: the patch version and the light buffer at a binding. */
    static String signingTestGlsl(int patchVersion, int binding) {
        return "#define LUMINARY_PATCH_GEN " + patchVersion + "\n"
                + "layout(std430, binding = " + binding + ") readonly buffer LuminaryLightBuffer {\n"
                + "    vec4 luminary_data[];\n"
                + "};\n";
    }

    /** A release at this build's library and patch version with one hunk and one new file whose text
     *  it carries as lines. */
    static JsonObject inlineRelease(String id, String status, String glsl) {
        JsonObject r = listRelease(id, "Signed game test " + id, null,
                listHunk("shaders/final.fsh", "void main() {", "// signed game test"));
        r.addProperty("status", status);
        r.addProperty("library", PatchCatalog.LIBRARY);
        r.addProperty("patchVersion", ShaderPackPatcher.PATCH_GEN);
        JsonArray lines = new JsonArray();
        for (String line : glsl.split("\n", -1)) lines.add(line);
        JsonObject file = new JsonObject();
        file.addProperty("path", "shaders/lib/luminary_signed_test.glsl");
        file.add("lines", lines);
        JsonArray newFiles = new JsonArray();
        newFiles.add(file);
        r.add("newFiles", newFiles);
        return r;
    }

    /** {@code release} with a "signature" over its pack and itself as they stand, by {@code keyId}. */
    static JsonObject signRelease(JsonObject pack, JsonObject release, String keyId, PrivateKey key) {
        String payload = PatchListParser.payloadFor(pack, release);
        String sig = PatchSigning.sign(key, payload);
        check(sig != null, "the test release could not be signed");
        JsonObject signature = new JsonObject();
        signature.addProperty("key", keyId);
        signature.addProperty("payload", payload);
        signature.addProperty("sig", sig);
        release.add("signature", signature);
        return release;
    }

    /** A patch list holding {@code pack} alone. */
    static String signingTestList(JsonObject pack) {
        JsonArray packs = new JsonArray();
        packs.add(pack);
        JsonObject root = new JsonObject();
        root.addProperty("format", 1);
        root.addProperty("updated", "2026-12-09");
        root.add("files", new JsonObject());
        root.add("packs", packs);
        return new Gson().toJson(root);
    }

    /**
     * {@code /luminarypack patch "pack file" [replace]} and the Patch Shader Pack key decide through
     * ShaderPackPatcher.planNamed and planSelected, which write nothing, so their chat lines are checked
     * here with the made-up pack in a folder of its own. A pack the list doesn't include gets the line
     * ending "request it in the patcher." from the key and both forms alike; a name that isn't in the
     * folder, and one that can't be a file name, are refused. The pack plans, patches and is this build's
     * whole patch. Patched once, it is left alone without replace, with a line naming replace, and patched
     * over with it. A half-patched folder is patched from its download beside it, or names the download it
     * needs.
     */
    public static void namedPackPatch(GameTestHelper helper) {
        Path dir = tempFolder("named_pack");
        try {
            ShaderPackPatcher.Manifest release = testRelease();
            List<PatchCatalog.Pack> catalog = List.of(testPack(release));
            Path packs = Files.createDirectories(dir.resolve("shaderpacks"));
            Path download = writeTestPack(packs.resolve(TEST_PACK_NAME));
            Path mystery = packs.resolve("Mystery Pack");
            Files.createDirectories(mystery.resolve("shaders"));
            Files.writeString(mystery.resolve("shaders/final.fsh"), "// a pack no patch list knows\nvoid main() {\n}\n");
            // The made-up pack's marker, but not the line the first hunk needs: a release with no patch.
            Path odd = packs.resolve("Odd Pack");
            Files.createDirectories(odd.resolve("shaders"));
            Files.writeString(odd.resolve("shaders/final.fsh"), "// LUMINARY GAME TEST PACK\nvoid main() {\n}\n");
            List<String> untouched = tree(packs);

            // A pack no list includes, against the made-up list and the jar's, from the command and the key.
            String unlisted = "Can't patch 'Mystery Pack'. Luminary's patch list doesn't include this pack yet. "
                    + "Refresh the list or request it in the patcher.";
            for (List<PatchCatalog.Pack> c : List.of(catalog, PatchCatalog.builtIn())) {
                for (boolean replace : new boolean[] {false, true}) {
                    ShaderPackPatcher.PackPlan p = ShaderPackPatcher.planNamed("Mystery Pack", replace, packs, c);
                    check(p.verdict() == ShaderPackPatcher.Verdict.CANT_PATCH && unlisted.equals(p.refusal()),
                            "an unlisted pack" + (replace ? " with replace" : "") + " gives " + p.verdict() + ": '" + p.refusal() + "'");
                    check(p.found() != null && p.found().kind() == ShaderPackPatcher.Kind.NOT_RECOGNISED && p.source() == null
                            && p.out() == null && !p.ok(), "an unlisted pack's plan has something to patch: " + p);
                }
                ShaderPackPatcher.PackPlan key = ShaderPackPatcher.planSelected("Mystery Pack", packs, c);
                check(unlisted.equals(key.refusal()), "the key says '" + key.refusal() + "' where the command says '" + unlisted + "'");
            }
            ShaderPackPatcher.Detection unknown = ShaderPackPatcher.detect(mystery, catalog);
            check(ShaderPackPatcher.whyNot(unknown, true, null).endsWith("Refresh the list or request it below."),
                    "the patcher window's own line changed: " + ShaderPackPatcher.whyNot(unknown, true, null));

            // A known pack with no release Luminary can patch: the releases it can, and where to ask.
            ShaderPackPatcher.PackPlan unsupported = ShaderPackPatcher.planNamed("Odd Pack", false, packs, catalog);
            check(unsupported.verdict() == ShaderPackPatcher.Verdict.CANT_PATCH && unsupported.refusal().startsWith(
                            "Can't patch 'Odd Pack'. Game Test Pack: this release can't be patched yet. Supported, unedited: Game Test Pack 1.")
                            && unsupported.refusal().endsWith(" You can request it in the patcher."),
                    "a release with no patch gives " + unsupported.verdict() + ": '" + unsupported.refusal() + "'");

            // No such pack in the folder.
            ShaderPackPatcher.PackPlan missing = ShaderPackPatcher.planNamed("Not There.zip", false, packs, catalog);
            check(missing.verdict() == ShaderPackPatcher.Verdict.NOT_FOUND && missing.found() == null
                            && "No shader pack called 'Not There.zip' in your shaderpacks folder.".equals(missing.refusal()),
                    "a missing pack gives " + missing.verdict() + ": '" + missing.refusal() + "'");
            String keyMissing = ShaderPackPatcher.planSelected("Not There.zip", packs, catalog).refusal();
            check("Can't patch 'Not There.zip': its download isn't in the shaderpacks folder.".equals(keyMissing),
                    "for a missing pack the key says '" + keyMissing + "'");
            check(ShaderPackPatcher.planNamed("..", false, packs, catalog).verdict() == ShaderPackPatcher.Verdict.NOT_FOUND,
                    "'..' was taken as a pack");

            // Names that can't be a pack's file name, and some that can.
            String longest = "p".repeat(255);
            List<String> bad = new ArrayList<>(List.of("", "   ", "a/b.zip", "a\\b.zip", "a\tb.zip", "a\nb.zip", "pack\u0000.zip",
                    "pack\u007f.zip", longest + "p"));
            bad.add(null);
            for (String name : bad) {
                check(!ShaderPackPatcher.validPackFile(name), "'" + visible(name) + "' was taken as a pack's file name");
                ShaderPackPatcher.PackPlan p = ShaderPackPatcher.planNamed(name, false, packs, catalog);
                check(p.verdict() == ShaderPackPatcher.Verdict.BAD_NAME && ShaderPackPatcher.PACK_NAME_HINT.equals(p.refusal())
                        && p.found() == null, "'" + visible(name) + "' gives " + p.verdict() + ": '" + p.refusal() + "'");
            }
            for (String name : new String[] {"Photon v1.4.zip", "Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip", "Café Pack", longest}) {
                check(ShaderPackPatcher.validPackFile(name), "'" + name + "' was refused as a pack's file name");
            }
            check(ShaderPackPatcher.PACK_NAME_HINT.contains("/luminarypack patch Photon v1.4.zip")
                    && ShaderPackPatcher.PACK_NAME_HINT.contains("add replace after it"),
                    "the hint for a bad name reads '" + ShaderPackPatcher.PACK_NAME_HINT + "'");
            check(tree(packs).equals(untouched), "planning wrote to the shaderpacks folder: " + tree(packs));

            // The pack itself, by its name in any case: planned, then patched, and this build's whole patch.
            Path out = packs.resolve(TEST_PACK_NAME + " + Luminary");
            for (String name : new String[] {TEST_PACK_NAME, "gametestpack", "GAMETESTPACK"}) {
                ShaderPackPatcher.PackPlan p = ShaderPackPatcher.planNamed(name, false, packs, catalog);
                check(p.ok() && p.source() != null && p.source().path().equals(download) && p.source().manifest() == release
                                && out.equals(p.out()) && !p.replaces() && p.note() == null && p.refusal() == null,
                        "'" + name + "' plans as " + p);
            }
            ShaderPackPatcher.PackPlan go = ShaderPackPatcher.planNamed(TEST_PACK_NAME, false, packs, catalog);
            ShaderPackPatcher.Result first = ShaderPackPatcher.patch(go.source().path(), go.source().manifest(), packs);
            check(first.ok() && out.getFileName().toString().equals(first.packName()), "patching the planned pack failed: " + first.messages());
            check(first.messages().equals(List.of("patched 2 points for Game Test Pack 1 with the test list's patch (patch version 0), added 1 file")),
                    "the patch's summary reads " + first.messages());
            check(ShaderPackPatcher.checkPatch(out, catalog).state() == ShaderPackPatcher.PatchState.CURRENT,
                    "the patched pack is " + ShaderPackPatcher.checkPatch(out, catalog).state());

            // Patched already: left alone without replace, with the line naming replace.
            Path marker = Files.writeString(out.resolve("marker.txt"), "from the first patch");
            List<String> patched = tree(packs);
            ShaderPackPatcher.PackPlan exists = ShaderPackPatcher.planNamed(TEST_PACK_NAME, false, packs, catalog);
            check(exists.verdict() == ShaderPackPatcher.Verdict.EXISTS && exists.replaces() && out.equals(exists.out())
                            && ("Not patched: 'GameTestPack + Luminary' is already in your shaderpacks folder. "
                                    + "To patch over it, type /luminarypack patch GameTestPack replace.").equals(exists.refusal()),
                    "a pack patched already gives " + exists.verdict() + ": '" + exists.refusal() + "'");
            ShaderPackPatcher.PackPlan byOutput = ShaderPackPatcher.planNamed(TEST_PACK_NAME + " + Luminary", false, packs, catalog);
            check(byOutput.verdict() == ShaderPackPatcher.Verdict.EXISTS && byOutput.source() != null && byOutput.source().path().equals(download)
                            && byOutput.refusal().endsWith("type /luminarypack patch \"GameTestPack + Luminary\" replace."),
                    "the patched pack's own name gives " + byOutput.verdict() + ": '" + byOutput.refusal() + "'");
            Path spaced = writeTestPack(packs.resolve("Game Test (2)"));
            Files.createDirectories(packs.resolve("Game Test (2) + Luminary"));
            ShaderPackPatcher.PackPlan quoted = ShaderPackPatcher.planNamed("Game Test (2)", false, packs, catalog);
            check(quoted.verdict() == ShaderPackPatcher.Verdict.EXISTS && quoted.source().path().equals(spaced)
                            && quoted.refusal().endsWith("type /luminarypack patch \"Game Test (2)\" replace."),
                    "a name with spaces is not quoted in the line: '" + quoted.refusal() + "'");
            deleteTree(packs.resolve("Game Test (2) + Luminary"));
            deleteTree(spaced);
            check(tree(packs).equals(patched) && Files.exists(marker), "planning without replace changed the patched pack");

            // With replace it is patched over; the key always replaces, as there is nowhere to ask.
            ShaderPackPatcher.PackPlan again = ShaderPackPatcher.planNamed(TEST_PACK_NAME, true, packs, catalog);
            check(again.ok() && again.replaces() && out.equals(again.out()) && again.refusal() == null, "with replace it plans as " + again);
            ShaderPackPatcher.PackPlan key = ShaderPackPatcher.planSelected(TEST_PACK_NAME, packs, catalog);
            check(key.ok() && key.replaces() && out.equals(key.out()), "the key plans as " + key);
            ShaderPackPatcher.Result second = ShaderPackPatcher.patch(again.source().path(), again.source().manifest(), packs);
            check(second.ok() && !Files.exists(marker), "with replace the earlier patch was not replaced: " + second.messages());
            check(ShaderPackPatcher.checkPatch(out, catalog).state() == ShaderPackPatcher.PatchState.CURRENT,
                    "the pack patched over is " + ShaderPackPatcher.checkPatch(out, catalog).state());

            // A folder named like the download that holds only part of the patch: it needs its download,
            // and with the download beside it, that is what gets patched.
            Path work = Files.createDirectories(dir.resolve("work"));
            Path packs2 = Files.createDirectories(dir.resolve("shaderpacks2"));
            Path clean = writeTestPack(work.resolve(TEST_PACK_NAME));
            check(ShaderPackPatcher.patch(clean, release, work).ok(), "setup: patching the clean pack failed");
            Path half = packs2.resolve(TEST_PACK_NAME);
            copyTree(work.resolve(TEST_PACK_NAME + " + Luminary"), half);
            ShaderPackPatcher.Hunk secondHunk = release.hunks().get(1);
            Path fsh = half.resolve("shaders/final.fsh");
            Files.writeString(fsh, Files.readString(fsh).replace(String.join("\n", secondHunk.replace()), String.join("\n", secondHunk.find())));
            ShaderPackPatcher.PackPlan needs = ShaderPackPatcher.planNamed(TEST_PACK_NAME, false, packs2, catalog);
            check(needs.verdict() == ShaderPackPatcher.Verdict.NEEDS_DOWNLOAD && needs.found() != null
                            && needs.found().kind() == ShaderPackPatcher.Kind.OLD_PATCH && needs.source() == null,
                    "a half-patched folder with no download gives " + needs.verdict());
            check(("Can't patch 'GameTestPack'. This pack holds Luminary's patch from another build, or only part of it, and patching "
                            + "it again needs the pack's own download. Put the unedited download of Game Test Pack 1 in your shaderpacks "
                            + "folder, then patch that.").equals(needs.refusal()),
                    "a half-patched folder with no download says '" + needs.refusal() + "'");
            Path zip = zip(clean, packs2.resolve(TEST_PACK_NAME + ".zip"));
            ShaderPackPatcher.PackPlan fromZip = ShaderPackPatcher.planNamed(TEST_PACK_NAME, false, packs2, catalog);
            check(fromZip.ok() && fromZip.found().kind() == ShaderPackPatcher.Kind.OLD_PATCH && fromZip.source().path().equals(zip)
                            && packs2.resolve(TEST_PACK_NAME + " + Luminary").equals(fromZip.out()) && !fromZip.replaces(),
                    "a half-patched folder with its download beside it plans as " + fromZip);
            check(("'GameTestPack' holds Luminary's patch from another build, or only part of it, so its download "
                    + "'GameTestPack.zip' is patched instead.").equals(fromZip.note()), "the line before the patch reads '" + fromZip.note() + "'");
            ShaderPackPatcher.Result fixed = ShaderPackPatcher.patch(fromZip.source().path(), fromZip.source().manifest(), packs2);
            check(fixed.ok() && ShaderPackPatcher.checkPatch(fromZip.out(), catalog).state() == ShaderPackPatcher.PatchState.CURRENT,
                    "patching the download in the half patch's place failed: " + fixed.messages());

            // The same half patch renamed: no download pairs with its name, so the named form finds its
            // own by pack and release among the others, as the patcher window does.
            copyTree(half, packs2.resolve("RenamedPack"));
            ShaderPackPatcher.PackPlan renamed = ShaderPackPatcher.planNamed("RenamedPack", true, packs2, catalog);
            check(renamed.ok() && renamed.found().kind() == ShaderPackPatcher.Kind.OLD_PATCH && renamed.source().path().equals(zip)
                            && packs2.resolve(TEST_PACK_NAME + " + Luminary").equals(renamed.out()) && renamed.replaces(),
                    "a renamed half-patched folder plans as " + renamed);
            check(("'RenamedPack' holds Luminary's patch from another build, or only part of it, so its download "
                    + "'GameTestPack.zip' is patched instead.").equals(renamed.note()), "the renamed folder's line reads '" + renamed.note() + "'");

            // A "+ Luminary" pack whose download is gone: it is there, so the line says the download is missing.
            Path packs3 = Files.createDirectories(dir.resolve("shaderpacks3"));
            copyTree(packs2.resolve(TEST_PACK_NAME + " + Luminary"), packs3.resolve(TEST_PACK_NAME + " + Luminary"));
            ShaderPackPatcher.PackPlan orphan = ShaderPackPatcher.planNamed(TEST_PACK_NAME + " + Luminary", false, packs3, catalog);
            check(orphan.verdict() == ShaderPackPatcher.Verdict.NOT_FOUND
                            && ("Can't patch '" + TEST_PACK_NAME + " + Luminary': its download isn't in the shaderpacks folder.").equals(orphan.refusal()),
                    "a + Luminary pack with no download gives " + orphan.verdict() + ": '" + orphan.refusal() + "'");

            // A "+ Luminary" pack holding an old patch, its download saved under another name: the key and
            // [Patch again] find the download by pack and release; the automatic repatch, which opens only
            // what the name points to, doesn't.
            Path packs4 = Files.createDirectories(dir.resolve("shaderpacks4"));
            copyTree(half, packs4.resolve(TEST_PACK_NAME + " + Luminary"));
            Path renamedZip = zip(clean, packs4.resolve(TEST_PACK_NAME + " (1).zip"));
            ShaderPackPatcher.PackPlan selected = ShaderPackPatcher.planSelected(TEST_PACK_NAME + " + Luminary", packs4, catalog);
            check(selected.ok() && selected.found().kind() == ShaderPackPatcher.Kind.OLD_PATCH
                            && selected.source().path().equals(renamedZip),
                    "a + Luminary pack with a renamed download plans as " + selected);
            ShaderPackPatcher.PackPlan byItself = ShaderPackPatcher.planRepatch(TEST_PACK_NAME + " + Luminary", packs4, catalog);
            check(!byItself.ok() && byItself.verdict() == ShaderPackPatcher.Verdict.NOT_FOUND,
                    "the automatic repatch with a renamed download plans as " + byItself);
        } catch (IOException e) {
            throw new IllegalStateException("could not build the test packs in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /** {@code /luminary patcher patch <pack> [replace]} from a matched player. Typed by the player it
     *  forwards patcher/patch:pack, for their patcher window. Run for the player by anything else it
     *  forwards patcher/ask:patch:pack (ask:replace:pack with replace), so their game asks in chat first,
     *  with a [Patch] that runs {@code /luminarypack patch}, which patches with no window. The name may be
     *  quoted or not, with spaces and brackets, and a last word replace in any case is read off its end.
     *  A name that can't be a file name, and a word other than replace after a quoted name, are refused. */
    public static void patcherPatchForwardsToTheClient(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = joinMockPlayer(helper);
        try {
            hello(player);
            CommandSourceStack own = op(player.createCommandSourceStack());
            check(run(own, "luminary patcher patch \"GameTestPack.zip\"") == 1, "patcher patch typed by the player failed");
            check(clientWasAsked(player, "patcher", "patch:GameTestPack.zip"), "the client action patcher/patch:GameTestPack.zip was not sent");
            Feedback out = new Feedback();
            CommandSourceStack other = op(player.createCommandSourceStack()).withSource(out);
            check(run(other, "luminary patcher patch \"GameTestPack.zip\"") == 1, "patcher patch run for the player failed: " + out);
            check(out.contains("confirm it in chat"), "unexpected reply: " + out);
            check(clientWasAsked(player, "patcher", "ask:patch:GameTestPack.zip"), "the client action patcher/ask:patch:GameTestPack.zip was not sent");
            check(run(other, "luminary patcher patch \"Game Test (2).zip\" replace") == 1, "patcher patch ... replace run for the player failed: " + out);
            check(clientWasAsked(player, "patcher", "ask:replace:Game Test (2).zip"),
                    "the client action patcher/ask:replace:Game Test (2).zip was not sent");
            // The same kind of names with no quotes: spaces and brackets are part of the name, and replace
            // comes off its end.
            check(run(other, "luminary patcher patch Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip") == 1,
                    "patcher patch with an unquoted name in brackets failed: " + out);
            check(clientWasAsked(player, "patcher", "ask:patch:Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip"),
                    "the client action patcher/ask:patch:Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip was not sent");
            check(run(other, "luminary patcher patch Solas Shader V3.9.zip REPLACE") == 1,
                    "patcher patch with an unquoted name and replace failed: " + out);
            check(clientWasAsked(player, "patcher", "ask:replace:Solas Shader V3.9.zip"),
                    "the client action patcher/ask:replace:Solas Shader V3.9.zip was not sent");
            out.clear();
            check(run(other, "luminary patcher patch \"a/b.zip\"") == 0, "a name with a slash was sent: " + out);
            check(out.contains("Give the pack's file name"), "a name with a slash was refused without saying why: " + out);
            out.clear();
            check(run(other, "luminary patcher patch \"Photon v1.4.zip\" now") == 0, "a word after a quoted name was taken: " + out);
            check(out.contains("/luminary patcher patch \"Photon v1.4.zip\" replace"),
                    "a word after a quoted name was refused without an example: " + out);
        } finally {
            leave(server, player);
        }
        helper.succeed();
    }

    /**
     * What follows {@code /luminarypack patch} and {@code /luminary patcher patch}, as
     * ShaderPackPatcher.parsePackArg reads it, and what Tab offers there (ShaderPackPatcher.packSuggestions).
     * A name with spaces, brackets or an apostrophe needs no quotes, and a last word replace in any case is
     * read off its end. Quoted names still work, with or without replace after them. A pack whose own name
     * ends in " replace" is that pack when the player's folder has it (ShaderPackPatcher.inFolder); the
     * server, which can't see the folder, needs quotes for it. A quote that never closes is dropped, but a
     * pack whose own name starts with an apostrophe ("'90s Retro.zip") is that pack when the player's
     * folder has it, with or without replace after it. A name that can't be a file name, and a word other
     * than replace after a quoted name, are refused with an example in the command's own words. Every
     * suggestion reads back as the pack it names, and the name after {@code /luminarypack repatch}, as
     * [Patch again] writes it (StringArgumentType.escapeIfRequired), reads back as the pack too
     * (ShaderPackPatcher.repatchName).
     */
    public static void packArgument(GameTestHelper helper) {
        String client = "/luminarypack patch";
        String server = "/luminary patcher patch";
        String apostrophe = "'90s Retro.zip";
        java.util.function.Predicate<String> none = name -> false;
        Path dir = tempFolder("pack_argument");
        try {
            Path packs = Files.createDirectories(dir.resolve("shaderpacks"));
            Files.createDirectories(packs.resolve("Odd replace"));
            Files.createDirectories(packs.resolve(apostrophe));
            writeTestPack(packs.resolve(TEST_PACK_NAME));
            java.util.function.Predicate<String> folder = name -> ShaderPackPatcher.inFolder(name, packs);

            // The same text reads the same on both commands when no whole name is a pack in the folder.
            for (String command : List.of(server, client)) {
                java.util.function.Predicate<String> exists = command.equals(server) ? none : folder;
                expectPackArg("Solas Shader V3.9.zip", exists, command, "Solas Shader V3.9.zip", false);
                expectPackArg("Solas Shader V3.9.zip replace", exists, command, "Solas Shader V3.9.zip", true);
                expectPackArg("  Mellow v3.5.zip   REPLACE  ", exists, command, "Mellow v3.5.zip", true);
                expectPackArg("Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip", exists, command,
                        "Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip", false);
                expectPackArg("Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip Replace", exists, command,
                        "Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip", true);
                expectPackArg("Café Pack's [Edit].zip", exists, command, "Café Pack's [Edit].zip", false);
                expectPackArg("Solas replaced.zip", exists, command, "Solas replaced.zip", false);
                expectPackArg("replace", exists, command, "replace", false);
                // Quoted names, as the [Patch] button and the old forms write them.
                expectPackArg("\"Photon v1.4.zip\"", exists, command, "Photon v1.4.zip", false);
                expectPackArg("\"Photon v1.4.zip\" replace", exists, command, "Photon v1.4.zip", true);
                expectPackArg("'Game Test (2)' REPLACE", exists, command, "Game Test (2)", true);
                expectPackArg("\"A \\\"quoted\\\" pack\"", exists, command, "A \"quoted\" pack", false);
                // A quote that never closes is left out.
                expectPackArg("\"Photon v1.4.zip", exists, command, "Photon v1.4.zip", false);
                expectPackArg("\"Photon v1.4.zip replace", exists, command, "Photon v1.4.zip", true);
                // Refused, with an example in the command's own words.
                ShaderPackPatcher.PackArg after = ShaderPackPatcher.parsePackArg("\"Photon v1.4.zip\" now", exists, command);
                check(!after.ok() && after.error().contains(command + " \"Photon v1.4.zip\" replace"),
                        "a word after a quoted name for " + command + " reads as " + after);
                for (String bad : new String[] {"", "   ", "\"\"", "a/b.zip", "a/b.zip replace", "\"a\\\\b.zip\"", "pack\u0000.zip"}) {
                    ShaderPackPatcher.PackArg p = ShaderPackPatcher.parsePackArg(bad, exists, command);
                    check(!p.ok() && ShaderPackPatcher.packNameHint(command).equals(p.error())
                                    && p.error().contains(command + " Photon v1.4.zip"),
                            "'" + visible(bad) + "' for " + command + " reads as " + p);
                }
            }
            ShaderPackPatcher.PackArg nothing = ShaderPackPatcher.parsePackArg(null, none, client);
            check(!nothing.ok() && ShaderPackPatcher.PACK_NAME_HINT.equals(nothing.error()), "no text reads as " + nothing);

            // A pack whose own name ends in " replace": the player's folder has it, so it is that pack. The
            // server can't see the folder, so there it needs quotes.
            expectPackArg("Odd replace", folder, client, "Odd replace", false);
            expectPackArg("odd REPLACE", folder, client, "odd REPLACE", false);
            expectPackArg("Odd replace replace", folder, client, "Odd replace", true);
            expectPackArg("Odd replace", none, server, "Odd", true);
            expectPackArg("\"Odd replace\"", none, server, "Odd replace", false);
            // A pack whose own name starts with an apostrophe keeps it, in the folder or not: an
            // apostrophe that doesn't read as a clean quote is part of the name.
            expectPackArg(apostrophe, folder, client, apostrophe, false);
            expectPackArg(apostrophe, none, server, apostrophe, false);
            expectPackArg(apostrophe + " replace", none, server, apostrophe, true);
            expectPackArg("'90s Rock 'n' Roll.zip", none, server, "'90s Rock 'n' Roll.zip", false);
            expectPackArg("'Quoted.zip'", none, server, "Quoted.zip", false);
            expectPackArg(apostrophe + " replace", folder, client, apostrophe, true);
            expectPackArg("'90S RETRO.zip REPLACE", folder, client, "'90S RETRO.zip", true);
            expectPackArg("\"" + apostrophe + "\"", none, server, apostrophe, false);
            expectPackArg("\"" + apostrophe + "\" replace", none, server, apostrophe, true);
            check(ShaderPackPatcher.inFolder(TEST_PACK_NAME + " + Luminary", packs) && ShaderPackPatcher.inFolder("gametestpack", packs)
                            && !ShaderPackPatcher.inFolder("Mystery", packs) && !ShaderPackPatcher.inFolder("", packs)
                            && !ShaderPackPatcher.inFolder(null, packs) && !ShaderPackPatcher.inFolder("Odd", dir.resolve("missing")),
                    "inFolder knows the wrong packs");

            // Tab: names as they are, replace after a whole name, and quoted names after an opening quote.
            List<String> names = List.of("Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip", "Photon v1.4.zip", "Photon v1.2.zip",
                    "Solas Shader V3.9.zip", apostrophe);
            expectSuggestions("", names, names);
            expectSuggestions("photon", names, List.of("Photon v1.4.zip", "Photon v1.2.zip"));
            expectSuggestions("Solas Shader V3.9.zip ", names, List.of("Solas Shader V3.9.zip replace"));
            expectSuggestions("solas shader v3.9.zip REP", names, List.of("Solas Shader V3.9.zip replace"));
            expectSuggestions("Solas Shader V3.9.zip x", names, List.of());
            expectSuggestions("\"pho", names, List.of("\"Photon v1.4.zip\"", "\"Photon v1.2.zip\""));
            expectSuggestions("\"Photon v1.4.zip\" ", names, List.of("\"Photon v1.4.zip\" replace"));
            expectSuggestions("\"Photon v1.4.zip\"", names, List.of());
            // A name that starts with an apostrophe is offered as it is typed, quote and all.
            expectSuggestions("'9", names, List.of(apostrophe));
            expectSuggestions(apostrophe + " ", names, List.of(apostrophe + " replace"));
            // Read back as the player's command reads them, with the folder holding exactly these names.
            java.util.function.Predicate<String> listed = n -> names.stream().anyMatch(n::equalsIgnoreCase);
            for (String typed : List.of("", "\"", "bliss", "Solas Shader V3.9.zip ", "\"Photon v1.4.zip\" r", "'9", apostrophe + " r")) {
                for (String s : ShaderPackPatcher.packSuggestions(typed, names)) {
                    ShaderPackPatcher.PackArg back = ShaderPackPatcher.parsePackArg(s, listed, client);
                    check(back.ok() && names.contains(back.name())
                                    && back.replace() == s.toLowerCase(Locale.ROOT).endsWith(" " + ShaderPackPatcher.REPLACE),
                            "the suggestion '" + s + "' for '" + typed + "' reads back as " + back);
                }
            }

            // /luminarypack repatch <pack>: a name in quotes when the whole text is one, else the text as it is.
            Map<String, String> repatch = new LinkedHashMap<>();
            repatch.put("Photon v1.4.zip", "Photon v1.4.zip");
            repatch.put("  Photon v1.4.zip  ", "Photon v1.4.zip");
            repatch.put("\"Photon v1.4.zip\"", "Photon v1.4.zip");
            repatch.put("'Game Test (2)'", "Game Test (2)");
            repatch.put(apostrophe, apostrophe);
            repatch.put("\"" + apostrophe + "\"", apostrophe);
            repatch.put("\"A \\\"quoted\\\" pack\"", "A \"quoted\" pack");
            repatch.put("\"Photon v1.4.zip\" now", "\"Photon v1.4.zip\" now");
            for (Map.Entry<String, String> e : repatch.entrySet()) {
                String read = ShaderPackPatcher.repatchName(e.getKey());
                check(e.getValue().equals(read), "repatch '" + e.getKey() + "' names '" + read + "', not '" + e.getValue() + "'");
            }
            for (String bad : new String[] {null, "", "   ", "\"\"", "a/b.zip", "\"a\\\\b.zip\"", "pack\u0000.zip"}) {
                check(ShaderPackPatcher.repatchName(bad) == null, "repatch '" + visible(bad) + "' names "
                        + ShaderPackPatcher.repatchName(bad));
            }
            List<String> written = new ArrayList<>(names);
            written.addAll(List.of("A \"quoted\" pack", "Café Pack's [Edit].zip", "Odd replace", "plain"));
            for (String name : written) {
                String button = com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(name);
                check(name.equals(ShaderPackPatcher.repatchName(button)),
                        "[Patch again] writes '" + name + "' as '" + button + "', which names '" + ShaderPackPatcher.repatchName(button) + "'");
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not build the test folder in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /** Fails the test unless {@code raw} reads as the pack {@code name}, with or without replace. */
    private static void expectPackArg(String raw, java.util.function.Predicate<String> exists, String command,
                                      String name, boolean replace) {
        ShaderPackPatcher.PackArg a = ShaderPackPatcher.parsePackArg(raw, exists, command);
        check(a.ok() && name.equals(a.name()) && a.replace() == replace, "'" + visible(raw) + "' for " + command
                + " reads as " + a + ", not '" + name + "'" + (replace ? " with replace" : " without replace"));
    }

    /** Fails the test unless Tab offers exactly {@code want}, in that order, for {@code typed}. */
    private static void expectSuggestions(String typed, List<String> names, List<String> want) {
        List<String> got = ShaderPackPatcher.packSuggestions(typed, names);
        check(got.equals(want), "for '" + typed + "' Tab offers " + got + ", not " + want);
    }

    /**
     * A pack in use that an older Luminary patched is patched again by itself only as
     * ShaderPackPatcher.planRepatch allows, which writes nothing: a pack called "X + Luminary", in any
     * case, whose download X beside it the patches can patch, written again under the same name. Any
     * other pack (no " + Luminary" in its name, no download, a download no patch fits, a download that
     * holds a patch itself) gets a few words for the chat line that offers [Patch again] instead. With a
     * clean zip beside a download that holds a patch, the zip is patched. When the pack itself is why, the
     * line also gets the patcher's own words: which download to put beside it when there is none to patch,
     * and for a download no patch fits the line ending "request it in the patcher.", with no [Patch again].
     * For a release no patch fits that line is followed by the one saying the patcher checks online first;
     * for a pack the list doesn't include it ends "Refresh the list or request it in the patcher." alone.
     */
    public static void autoRepatchPlan(GameTestHelper helper) {
        Path dir = tempFolder("auto_repatch");
        try {
            ShaderPackPatcher.Manifest release = testRelease();
            List<PatchCatalog.Pack> catalog = List.of(testPack(release));
            Path packs = Files.createDirectories(dir.resolve("shaderpacks"));
            Path download = writeTestPack(packs.resolve(TEST_PACK_NAME));
            check(ShaderPackPatcher.patch(download, release, packs).ok(), "setup: patching the made-up pack failed");
            String patched = TEST_PACK_NAME + " + Luminary";
            Path out = packs.resolve(patched);
            List<String> before = tree(packs);

            for (String name : new String[] {patched, patched.toLowerCase(Locale.ROOT), patched.toUpperCase(Locale.ROOT)}) {
                ShaderPackPatcher.PackPlan p = ShaderPackPatcher.planRepatch(name, packs, catalog);
                check(p.ok() && p.source() != null && p.source().path().equals(download) && p.source().manifest() == release
                                && out.equals(p.out()) && p.replaces() && p.refusal() == null,
                        "'" + name + "' plans as " + p);
            }
            for (String name : new String[] {TEST_PACK_NAME, " + Luminary", "+ Luminary", ""}) {
                ShaderPackPatcher.PackPlan p = ShaderPackPatcher.planRepatch(name, packs, catalog);
                check(!p.ok() && p.source() == null && p.refusal().contains("+ Luminary"), "'" + name + "' plans as " + p);
            }
            check(!ShaderPackPatcher.planRepatch(null, packs, catalog).ok(), "no name plans to patch");

            // Patches the jar doesn't know can't patch the download, so nothing happens by itself.
            ShaderPackPatcher.PackPlan unknown = ShaderPackPatcher.planRepatch(patched, packs, PatchCatalog.builtIn());
            check(!unknown.ok() && ("the patches Luminary has can't patch its download '" + TEST_PACK_NAME + "'").equals(unknown.refusal()),
                    "with the jar's patches only it plans as " + unknown);
            // Chat then gives the patcher's own line for a pack it can't patch, and no [Patch again], which
            // would only fail the same way.
            check("Luminary's patch list doesn't include this pack yet. Refresh the list or request it in the patcher.".equals(unknown.note())
                            && !ShaderPackPatcher.patchAgainCanWork(unknown),
                    "a pack the jar's patches don't list gets '" + unknown.note() + "' and [Patch again] " + ShaderPackPatcher.patchAgainCanWork(unknown));
            check(tree(packs).equals(before), "planning wrote to the shaderpacks folder: " + tree(packs));

            // The patched pack with no download beside it.
            Path packs2 = Files.createDirectories(dir.resolve("shaderpacks2"));
            copyTree(out, packs2.resolve(patched));
            ShaderPackPatcher.PackPlan alone = ShaderPackPatcher.planRepatch(patched, packs2, catalog);
            check(!alone.ok() && alone.verdict() == ShaderPackPatcher.Verdict.NOT_FOUND
                            && ("no download called '" + TEST_PACK_NAME + "' or '" + TEST_PACK_NAME + ".zip' is in the shaderpacks "
                                + "folder; [Patch again] also finds one saved under another name").equals(alone.refusal()),
                    "a patched pack with no download plans as " + alone);
            check("Put the unedited download of Game Test Pack in your shaderpacks folder, then patch that.".equals(alone.note())
                            && ShaderPackPatcher.patchAgainCanWork(alone),
                    "a patched pack with no download gets '" + alone.note() + "' and [Patch again] " + ShaderPackPatcher.patchAgainCanWork(alone));

            // A download that holds part of a patch itself, then a clean zip of it beside it.
            Path packs3 = Files.createDirectories(dir.resolve("shaderpacks3"));
            copyTree(out, packs3.resolve(patched));
            Path half = packs3.resolve(TEST_PACK_NAME);
            copyTree(out, half);
            ShaderPackPatcher.Hunk secondHunk = release.hunks().get(1);
            Path fsh = half.resolve("shaders/final.fsh");
            Files.writeString(fsh, Files.readString(fsh).replace(String.join("\n", secondHunk.replace()), String.join("\n", secondHunk.find())));
            ShaderPackPatcher.PackPlan held = ShaderPackPatcher.planRepatch(patched, packs3, catalog);
            check(!held.ok() && ("its download '" + TEST_PACK_NAME + "' holds a Luminary patch itself").equals(held.refusal()),
                    "a download holding part of a patch plans as " + held);
            check("Put the unedited download of Game Test Pack 1 in your shaderpacks folder, then patch that.".equals(held.note())
                            && ShaderPackPatcher.patchAgainCanWork(held),
                    "a download holding part of a patch gets '" + held.note() + "' and [Patch again] " + ShaderPackPatcher.patchAgainCanWork(held));
            Path zip = zip(download, packs3.resolve(TEST_PACK_NAME + ".zip"));
            ShaderPackPatcher.PackPlan fromZip = ShaderPackPatcher.planRepatch(patched, packs3, catalog);
            check(fromZip.ok() && fromZip.source().path().equals(zip) && packs3.resolve(patched).equals(fromZip.out()) && fromZip.replaces(),
                    "with a clean zip beside it it plans as " + fromZip);

            // A download of a release no patch fits: the pack's marker is there but its code isn't the
            // release's. Chat gets the patcher's own line for it, which ends "request it in the patcher.", and
            // that the patcher and /luminarypack patch check online first, as this only used the patches it has.
            Path packs4 = Files.createDirectories(dir.resolve("shaderpacks4"));
            copyTree(out, packs4.resolve(patched));
            Path edited = writeTestPack(packs4.resolve(TEST_PACK_NAME));
            Path editedFsh = edited.resolve("shaders/final.fsh");
            Files.writeString(editedFsh, Files.readString(editedFsh).replace("uniform float frameTime;", "uniform float frameTimeCounter;"));
            ShaderPackPatcher.PackPlan release2 = ShaderPackPatcher.planRepatch(patched, packs4, catalog);
            check(!release2.ok() && release2.verdict() == ShaderPackPatcher.Verdict.CANT_PATCH
                            && ("the patches Luminary has can't patch its download '" + TEST_PACK_NAME + "'").equals(release2.refusal())
                            && release2.note() != null && release2.note().startsWith("Game Test Pack: this release can't be patched yet. Supported, unedited: ")
                            && release2.note().endsWith(" You can request it in the patcher. " + ShaderPackPatcher.ONLINE_CHECK)
                            && !ShaderPackPatcher.patchAgainCanWork(release2),
                    "a download of a release no patch fits plans as " + release2);
        } catch (IOException e) {
            throw new IllegalStateException("could not build the test packs in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /**
     * Releases of one pack that share a patch, as Complementary r5.10.1, r5.10 and r5.9.3 do: every hunk
     * fits each of them, so only their required lines tell them apart. With three made-up ones, newest first
     * in the list, a fresh patch of each is CURRENT under its own release. Once it is out of date,
     * [Patch again] finds that release's download under another name, with the other two releases'
     * downloads beside it, and with that download gone the player is asked for that release, not the
     * newest. How much of a patch is there still counts first: a release the pack holds whole, or holds more
     * of, isn't passed over for one that lacks no required line.
     */
    public static void olderReleasePatchAgain(GameTestHelper helper) {
        Path dir = tempFolder("older_release");
        try {
            List<ShaderPackPatcher.Manifest> releases = sharedReleases();
            List<PatchCatalog.Pack> catalog = List.of(testPack(releases.toArray(new ShaderPackPatcher.Manifest[0])));
            for (ShaderPackPatcher.Manifest release : releases) {
                String name = release.name();
                Path packs = Files.createDirectories(dir.resolve(release.id()));
                Path download = writeSharedPack(packs.resolve(name), release);
                ShaderPackPatcher.Detection clean = ShaderPackPatcher.detect(download, catalog);
                check(clean.supported() && clean.manifest() == release, "the download of " + name + " is " + clean.kind() + ": " + clean.detail());
                check(ShaderPackPatcher.patch(download, release, packs).ok(), "setup: patching " + name + " failed");
                String patched = name + " + Luminary";
                ShaderPackPatcher.PatchCheck fresh = ShaderPackPatcher.checkPatch(packs.resolve(patched), catalog);
                check(fresh.state() == ShaderPackPatcher.PatchState.CURRENT && fresh.release() == release,
                        "a fresh patch of " + name + " is " + fresh.state() + " as " + releaseName(fresh.release()));

                // Out of date: every hunk is there, but the file the patch adds is another build's.
                Files.writeString(packs.resolve(patched).resolve("shaders/lib/luminary_gametest.glsl"), "// another build's copy\n");
                ShaderPackPatcher.PatchCheck old = ShaderPackPatcher.checkPatch(packs.resolve(patched), catalog);
                check(old.state() == ShaderPackPatcher.PatchState.STALE && old.release() == release,
                        "an old patch of " + name + " is " + old.state() + " as " + releaseName(old.release()));

                // Its download renamed, so only its contents can pair the two.
                for (ShaderPackPatcher.Manifest other : releases) {
                    if (other != release) writeSharedPack(packs.resolve("Another pack " + other.id()), other);
                }
                Path renamed = Files.move(download, packs.resolve("Renamed download"));
                ShaderPackPatcher.PackPlan again = ShaderPackPatcher.planSelected(patched, packs, catalog);
                check(again.ok() && again.source().path().equals(renamed) && again.source().manifest() == release,
                        "with the download of " + name + " renamed, [Patch again] plans as " + again);

                // Its download gone, and only the other releases' there.
                deleteTree(renamed);
                String ask = "Put the unedited download of " + name + " in your shaderpacks folder, then patch that.";
                ShaderPackPatcher.PackPlan gone = ShaderPackPatcher.planSelected(patched, packs, catalog);
                check(gone.verdict() == ShaderPackPatcher.Verdict.NEEDS_DOWNLOAD && gone.refusal().endsWith(" " + ask),
                        "with no download of " + name + ", [Patch again] gives " + gone.verdict() + ": '" + gone.refusal() + "'");
                ShaderPackPatcher.PackPlan auto = ShaderPackPatcher.planRepatch(patched, packs, catalog);
                check(!auto.ok() && ask.equals(auto.note()), "with no download of " + name + " the chat line reads '" + auto.note() + "'");
            }

            // A patch that changes its own required line, as Photon 1.4's does. Two releases with other hunks
            // require no line, so none of theirs is missing: one with more hunks that fit but not all, one with fewer.
            ShaderPackPatcher.Manifest base = testRelease();
            ShaderPackPatcher.Hunk main = base.hunks().get(1);
            ShaderPackPatcher.Hunk lost = new ShaderPackPatcher.Hunk("shaders/final.fsh", List.of("void other() {"), List.of("void changed() {"));
            ShaderPackPatcher.Hunk own = new ShaderPackPatcher.Hunk("shaders/final.fsh", List.of("uniform float frameTime;"),
                    List.of("uniform float frameTimeCounter;", "#include \"/lib/luminary_gametest.glsl\""));
            List<ShaderPackPatcher.Required> gone = List.of(new ShaderPackPatcher.Required("shaders/final.fsh", "uniform float frameTime;"));
            ShaderPackPatcher.Manifest one = new ShaderPackPatcher.Manifest("gametest_one", "One", gone, base.newFiles(), List.of(own), "test");
            ShaderPackPatcher.Manifest two = new ShaderPackPatcher.Manifest("gametest_two", "Two", gone, base.newFiles(), List.of(own, main), "test");
            ShaderPackPatcher.Manifest more = new ShaderPackPatcher.Manifest("gametest_more", "More", List.of(), base.newFiles(), List.of(own, main, lost), "test");
            ShaderPackPatcher.Manifest fewer = new ShaderPackPatcher.Manifest("gametest_fewer", "Fewer", List.of(), base.newFiles(), List.of(own, lost), "test");

            Path whole = Files.createDirectories(dir.resolve("whole"));
            check(ShaderPackPatcher.patch(writeTestPack(whole.resolve(TEST_PACK_NAME)), one, whole).ok(), "setup: patching with One failed");
            ShaderPackPatcher.PatchCheck wholeCheck = ShaderPackPatcher.checkPatch(whole.resolve(TEST_PACK_NAME + " + Luminary"), List.of(testPack(more, one)));
            check(wholeCheck.state() == ShaderPackPatcher.PatchState.CURRENT && wholeCheck.release() == one,
                    "a pack holding the whole of One's patch is " + wholeCheck.state() + " as " + releaseName(wholeCheck.release()));

            Path part = Files.createDirectories(dir.resolve("part"));
            check(ShaderPackPatcher.patch(writeTestPack(part.resolve(TEST_PACK_NAME)), two, part).ok(), "setup: patching with Two failed");
            Path partPack = part.resolve(TEST_PACK_NAME + " + Luminary");
            Files.writeString(partPack.resolve("shaders/lib/luminary_gametest.glsl"), "// another build's copy\n");
            ShaderPackPatcher.PatchCheck partCheck = ShaderPackPatcher.checkPatch(partPack, List.of(testPack(fewer, two)));
            check(partCheck.state() == ShaderPackPatcher.PatchState.STALE && partCheck.release() == two,
                    "a pack holding more of Two's patch is " + partCheck.state() + " as " + releaseName(partCheck.release()));
        } catch (IOException e) {
            throw new IllegalStateException("could not build the test packs in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /**
     * The "Closest:" text for a release no patch fits. Of releases that share a patch it names the one whose
     * required line is there, with the file a hunk doesn't fit in. When every hunk fits and only a required
     * line is missing, it says that, rather than that all points fit and a file differs. The release with the
     * most fitting hunks still comes first.
     */
    public static void closestReleaseWording(GameTestHelper helper) {
        Path dir = tempFolder("closest_release");
        try {
            List<ShaderPackPatcher.Manifest> releases = sharedReleases();
            List<PatchCatalog.Pack> catalog = List.of(testPack(releases.toArray(new ShaderPackPatcher.Manifest[0])));
            for (ShaderPackPatcher.Manifest release : releases) {
                Path pack = writeSharedPack(dir.resolve(release.id()), release);
                Path fsh = pack.resolve("shaders/final.fsh");
                Files.writeString(fsh, Files.readString(fsh).replace("void main() {\n}", "void main() {\n    // edited\n}"));
                ShaderPackPatcher.Detection d = ShaderPackPatcher.detect(pack, catalog);
                String want = release.name() + ", 1 of 2 patch points fit, shaders/final.fsh differs";
                check(d.kind() == ShaderPackPatcher.Kind.UNSUPPORTED && want.equals(d.detail()),
                        "an edited " + release.name() + " is " + d.kind() + ": '" + d.detail() + "'");
            }

            // A release none of the three required lines is in, though both hunks fit it.
            Path newer = writeTestPack(dir.resolve("newer"));
            Files.createDirectories(newer.resolve("shaders/lib"));
            Files.writeString(newer.resolve(RELEASE_FILE), "// release line 4\n");
            ShaderPackPatcher.Detection d = ShaderPackPatcher.detect(newer, catalog);
            String line = "2 of 2 patch points fit, but a line the patch needs in " + RELEASE_FILE + " is missing";
            check(d.kind() == ShaderPackPatcher.Kind.UNSUPPORTED && ("Game Test Pack 3, " + line).equals(d.detail()),
                    "a release with no required line is " + d.kind() + ": '" + d.detail() + "'");
            String shown = ShaderPackPatcher.planSelected("newer", dir, catalog).refusal();
            check(("Can't patch 'newer'. Game Test Pack: this release can't be patched yet. Supported, unedited: Game Test Pack 3, "
                            + "Game Test Pack 2, Game Test Pack 1. Closest: Game Test Pack 3, " + line + ". You can request it in the patcher.").equals(shown),
                    "the player reads '" + shown + "'");

            // One release requires no line, so none of its is missing, but fits less: the one that fits more is still named.
            ShaderPackPatcher.Manifest less = new ShaderPackPatcher.Manifest("gametest_less", "Less", List.of(), List.of(), List.of(
                    testRelease().hunks().get(0), new ShaderPackPatcher.Hunk("shaders/final.fsh", List.of("void other() {"), List.of("void changed() {"))), "test");
            ShaderPackPatcher.Detection most = ShaderPackPatcher.detect(newer, List.of(testPack(less, releases.get(0))));
            check(("Game Test Pack 3, " + line).equals(most.detail()), "beside a release that fits less, the closest is '" + most.detail() + "'");
        } catch (IOException e) {
            throw new IllegalStateException("could not build the test packs in " + dir, e);
        } finally {
            deleteTree(dir);
        }
        helper.succeed();
    }

    /**
     * A pack draws shadows from Luminary's lights only if its patch defines LUMINARY_MAPS. The shadow maps
     * (luminary_spotShadow and the rest) are declared in Luminary's shader library, luminary_core.glsl, behind
     * {@code #if defined LUMINARY_MAPS}, and Photon's luminary.glsl defines LUMINARY_MAPS before it
     * includes the library. The live patches in the online list define it in their hunks.
     * luminary_lights.glsl, which only Rethinking Voxels' patch still uses, includes the library without
     * defining it and declares no map itself, so a light's Shadow Casters setting changes nothing there. Each of
     * Photon's built-in releases adds the library and defines LUMINARY_MAPS. For every built-in release
     * other than Photon's (none today, as Photon is the only pack built in), what its patch adds besides the
     * library (the hunks' replace text and the other files) defines LUMINARY_MAPS exactly when its "covers"
     * list in built_in_packs.json has "shadows".
     */
    public static void nonPhotonPacksHaveNoLightShadows(GameTestHelper helper) {
        String core = jarText(PATCH_FILES + PatchCatalog.CORE_FILE);
        Set<String> samplers = shadowSamplers(core);
        check(samplers.containsAll(List.of("luminary_spotShadow", "luminary_pointShadow", "luminary_spotTransDepth",
                        "luminary_spotTransColor", "luminary_pointTransDepth", "luminary_pointTransColor")),
                "the shader library no longer declares Luminary's shadow maps: " + samplers);
        for (String s : samplers) {
            check(onlyWithMaps(core, s), "the shader library declares " + s + " outside #if defined LUMINARY_MAPS, so "
                    + "every pack would get it");
        }
        String photon = jarText(PATCH_FILES + "shaders/include/lighting/lpv/luminary.glsl");
        check(MAPS_DEFINE.matcher(photon).find() && photon.contains("#include \"/luminary/luminary_core.glsl\""),
                "Photon's luminary.glsl no longer defines LUMINARY_MAPS before it includes the shader library");
        String lights = jarText(PATCH_FILES + "shaders/lib/luminary_lights.glsl");
        check(!MAPS_DEFINE.matcher(lights).find() && shadowSamplers(lights).isEmpty() && !lights.contains("sampler2DArray"),
                "luminary_lights.glsl, which Rethinking Voxels' patch uses, defines LUMINARY_MAPS or declares a shadow map: "
                        + shadowSamplers(lights));
        Map<String, List<String>> covers = builtInCovers();
        for (PatchCatalog.Pack p : PatchCatalog.builtIn()) {
            for (ShaderPackPatcher.Manifest m : p.versions()) {
                String key = p.id() + "/" + m.id();
                boolean library = false;
                StringBuilder own = new StringBuilder(hunkText(m));
                for (ShaderPackPatcher.NewFile f : m.newFiles()) {
                    if (PatchCatalog.CORE_FILE.equals(f.path())) {
                        library = true;
                        continue;
                    }
                    own.append(f.bundled() != null ? jarText(PATCH_FILES + f.bundled()) : f.text()).append('\n');
                }
                boolean maps = MAPS_DEFINE.matcher(own).find();
                if (p.id().equals("photon")) {
                    check(library && maps, key + ": Photon's patch no longer " + (library ? "defines LUMINARY_MAPS" : "adds the shader library")
                            + ", so no pack would draw Luminary's shadow maps");
                    continue;
                }
                List<String> c = covers.get(key);
                check(c != null && !c.isEmpty(), key + " has no covers list in built_in_packs.json");
                check(maps == c.contains("shadows"), key + " covers " + c + ", but its patch "
                        + (maps ? "defines" : "doesn't define") + " LUMINARY_MAPS");
                List<String> named = new ArrayList<>();
                for (String s : samplers) if (own.indexOf(s) >= 0) named.add(s);
                check(maps || named.isEmpty(), key + " doesn't define LUMINARY_MAPS, but its patch names " + named);
            }
        }
        helper.succeed();
    }

    /** A line defining LUMINARY_MAPS, which turns on the shadow maps in the shader library. */
    static final Pattern MAPS_DEFINE = Pattern.compile("(?m)^[ \\t]*#[ \\t]*define[ \\t]+LUMINARY_MAPS\\b");

    /** True when every declaration of the sampler {@code name} in {@code glsl} sits inside an {@code #if}
     *  or {@code #ifdef} that names LUMINARY_MAPS (and not in its {@code #else}), so only a program that
     *  defines LUMINARY_MAPS gets it. False when it isn't declared at all. */
    static boolean onlyWithMaps(String glsl, String name) {
        Pattern declaration = Pattern.compile("^\\s*uniform\\s+sampler2DArray\\s+" + Pattern.quote(name) + "\\s*;");
        java.util.ArrayDeque<String> open = new java.util.ArrayDeque<>();
        boolean seen = false;
        for (String line : glsl.split("\n")) {
            String t = line.strip();
            if (t.matches("#\\s*(if|ifdef|ifndef)\\b.*")) {
                open.push(t);
            } else if (t.matches("#\\s*(else|elif)\\b.*")) {
                if (!open.isEmpty()) open.pop();
                open.push("else");
            } else if (t.matches("#\\s*endif\\b.*")) {
                if (!open.isEmpty()) open.pop();
            } else if (declaration.matcher(t).find()) {
                seen = true;
                boolean guarded = false;
                for (String cond : open) {
                    if (cond.contains("LUMINARY_MAPS") && !cond.matches("#\\s*ifndef\\b.*") && !cond.contains("!")) guarded = true;
                }
                if (!guarded) return false;
            }
        }
        return seen;
    }

    /**
     * The shadow slots go to the lights nearest to the camera, and follow the player. Two point lights
     * 230 blocks away and one at coordinates a Nether build might use (a client only holds the lights
     * of its own dimension, so the pick never sees another dimension's; this one is in the same one)
     * come before a point light 2 blocks away in the list, and still the near
     * one gets a slot from a pool of 2 for point lights. The same for directional lights against a pool of
     * 4. The pools are no bigger than the smallest quality's, so the lights have to compete; the order is
     * what is tested. A player who saw the far lights first and then moves to the near one sees the near
     * one take a slot, as a light that held one only counts {@link ShadowManager#HOLD_MARGIN} blocks nearer.
     * That margin keeps a holder against a light slightly nearer, so the slot doesn't swap every frame,
     * and gives it up to one nearer by more. Projectors still come first and the selected light next,
     * each nearest first, and a camera-relative light counts its offset as its distance. The one projector
     * image goes to the nearest projector that baked by the same margin.
     * <p>
     * It starts with lights loaded from a save against fresh ones, through the real paths, see
     * {@link #loadedAndFreshCasters}.
     */
    public static void shadowSlotsNearestFirst(GameTestHelper helper) {
        int maxSpot = 4, maxPoint = 2;
        check(ShadowQuality.FAST.maxSpotCasters >= maxSpot && ShadowQuality.FAST.maxPointCasters >= maxPoint,
                "the smallest quality has fewer slots than this test's pools of " + maxSpot + " and " + maxPoint);
        loadedAndFreshCasters(maxSpot, maxPoint);
        Vec3 here = new Vec3(0, 64, 0);
        LuminaryLight farA = casterAt("gt_near_far_a", LuminaryLight.Type.POINT, 230, 64, 0);
        LuminaryLight farB = casterAt("gt_near_far_b", LuminaryLight.Type.POINT, 230, 64, 6);
        LuminaryLight nether = casterAt("gt_near_nether", LuminaryLight.Type.POINT, -180, 70, 150);
        LuminaryLight near = casterAt("gt_near_near", LuminaryLight.Type.POINT, 2, 64, 0);
        List<LuminaryLight> points = List.of(farA, farB, nether, near);
        try {
            ShadowManager.clear();
            List<LuminaryLight> spot = new ArrayList<>(), point = new ArrayList<>();
            // Picked in list order alone, the near light is the one left out.
            ShadowManager.pickCasters(points, (UUID) null, maxSpot, maxPoint, spot, point);
            check(!point.contains(near), "list order alone gave the near light a slot: " + lightNames(point));

            spot.clear();
            point.clear();
            ShadowManager.clear();
            int left = ShadowManager.pickCasters(points, null, here, maxSpot, maxPoint, spot, point);
            check(point.contains(near), "the point light 2 blocks away got no slot: " + lightNames(point));
            check(point.equals(List.of(near, farA)), "the point slots went to " + lightNames(point)
                    + ", not the near light and then the nearest far one");
            check(left == 2 && ShadowManager.pointLeftOut() == 2, left + " lights were left out, not the 2 far ones");
            check(Math.abs(ShadowManager.distanceTo(nether, here) - Math.sqrt(180 * 180 + 6 * 6 + 150 * 150)) < 1e-6,
                    "the light with Nether coordinates is " + ShadowManager.distanceTo(nether, here) + " blocks away");

            // The player stood by the two far lights first, so they held both slots, then came to the
            // near one: it takes a slot from them. Then by the light with Nether coordinates, which comes first.
            Vec3 atFar = new Vec3(228, 64, 3);
            spot.clear();
            point.clear();
            ShadowManager.clear();
            ShadowManager.pickCasters(points, null, atFar, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(farA, farB)), "standing by the far lights the slots went to " + lightNames(point));
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(points, null, here, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(near, farA)), "back by the near light the slots went to " + lightNames(point)
                    + ", the far lights that held them kept both");
            Vec3 byNether = new Vec3(-178, 70, 150);
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(points, null, byNether, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(nether, near)), "by the light with Nether coordinates the slots went to " + lightNames(point));

            // The margin: a holder 11 blocks away keeps its slot against a light 10 blocks away, and loses
            // it to one 8.5 blocks away.
            LuminaryLight holder = casterAt("gt_near_holder", LuminaryLight.Type.POINT, 11, 64, 0);
            LuminaryLight slightly = casterAt("gt_near_slightly", LuminaryLight.Type.POINT, 10, 64, 0);
            LuminaryLight clearly = casterAt("gt_near_clearly", LuminaryLight.Type.POINT, 8.5, 64, 0);
            check(ShadowManager.HOLD_MARGIN == 2.0, "the margin is " + ShadowManager.HOLD_MARGIN + " blocks, not 2");
            ShadowManager.clear();
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(holder), null, here, maxSpot, 1, spot, point);
            check(point.equals(List.of(holder)), "the holder got no slot on its own");
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(slightly, holder), null, here, maxSpot, 1, spot, point);
            check(point.equals(List.of(holder)), "a light 1 block nearer took the slot from its holder: " + lightNames(point));
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(clearly, holder), null, here, maxSpot, 1, spot, point);
            check(point.equals(List.of(clearly)), "a light 2.5 blocks nearer did not take the slot: " + lightNames(point));

            // Directional lights against a pool of 4: four far ones listed first, then a near one.
            List<LuminaryLight> spots = new ArrayList<>();
            for (int i = 0; i < 4; i++) spots.add(casterAt("gt_near_far_spot_" + i, LuminaryLight.Type.DIRECTIONAL, 230 + i, 64, 0));
            LuminaryLight nearSpot = casterAt("gt_near_near_spot", LuminaryLight.Type.DIRECTIONAL, 0, 64, 3);
            spots.add(nearSpot);
            ShadowManager.clear();
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(spots, null, here, maxSpot, maxPoint, spot, point);
            check(spot.size() == 4 && spot.get(0) == nearSpot, "the directional slots went to " + lightNames(spot));
            check(!spot.contains(spots.get(3)) && ShadowManager.spotLeftOut() == 1,
                    "the farthest directional light was not the one left out: " + lightNames(spot));

            // The one projector whose picture shows comes first, the nearest; the other projector, with no
            // shadow of its own, wants no slot. Then the selected light, even far away; then the rest.
            LuminaryLight farProjector = casterAt("gt_near_far_projector", LuminaryLight.Type.DIRECTIONAL, 200, 64, 0);
            LuminaryLight nearProjector = casterAt("gt_near_near_projector", LuminaryLight.Type.DIRECTIONAL, 5, 64, 0);
            farProjector.setGoboIndex(1);
            nearProjector.setGoboIndex(1);
            farProjector.setShadowMode(LuminaryLight.ShadowMode.NONE);
            nearProjector.setShadowMode(LuminaryLight.ShadowMode.NONE);
            List<LuminaryLight> mixed = new ArrayList<>(spots);
            mixed.add(farProjector);
            mixed.add(nearProjector);
            ShadowManager.clear();
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(mixed, spots.get(2).getId(), here, maxSpot, maxPoint, spot, point);
            check(spot.equals(List.of(nearProjector, spots.get(2), nearSpot, spots.get(0))),
                    "with projectors and a far selected light the slots went to " + lightNames(spot));
            check(nearProjector.getId().equals(ShadowManager.pickedImageOwner()), "the nearer projector's picture does not show");
            // The selected projector shows its picture, though another is nearer: it is the one being worked on.
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(mixed, farProjector.getId(), here, maxSpot, maxPoint, spot, point);
            check(spot.get(0) == farProjector && farProjector.getId().equals(ShadowManager.pickedImageOwner())
                            && !spot.contains(nearProjector),
                    "with the far projector selected the slots went to " + lightNames(spot));

            // A gobo left on a point or area light projects no picture, so it doesn't jump the queue: two far
            // point lights with gobos don't take the near point light's slot, and an area light with a gobo
            // nearer than a directional projector doesn't get the picture.
            LuminaryLight goboFar1 = casterAt("gt_near_gobo_point_1", LuminaryLight.Type.POINT, 200, 64, 0);
            LuminaryLight goboFar2 = casterAt("gt_near_gobo_point_2", LuminaryLight.Type.POINT, 210, 64, 0);
            goboFar1.setGoboIndex(1);
            goboFar2.setGoboName("blinds");
            ShadowManager.clear();
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(goboFar1, goboFar2, near), null, here, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(near, goboFar1)), "with gobos on two far point lights the point slots went to " + lightNames(point));
            check(ShadowManager.pickedImageOwner() == null, "a point light with a gobo was given the picture");
            LuminaryLight goboArea = casterAt("gt_near_gobo_area", LuminaryLight.Type.AREA, 4, 64, 0);
            goboArea.setGoboIndex(1);
            LuminaryLight spotProjector = casterAt("gt_near_spot_projector", LuminaryLight.Type.DIRECTIONAL, 10, 64, 0);
            spotProjector.setGoboIndex(1);
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(goboArea, spotProjector), null, here, maxSpot, maxPoint, spot, point);
            check(spotProjector.getId().equals(ShadowManager.pickedImageOwner()) && spot.equals(List.of(spotProjector, goboArea)),
                    "with an area light carrying a gobo the slots went to " + lightNames(spot) + " and the picture to "
                            + ShadowManager.pickedImageOwner());

            // Only lights this client draws, at the brightness it draws them, compete. Two near point lights
            // that a scene blend or a player's override makes dark here take no slot from a lit one further
            // off, and a light dark for everyone but lit for this player gets one.
            LuminaryLight darkHere1 = casterAt("gt_near_dark_here_1", LuminaryLight.Type.POINT, 3, 64, 0);
            LuminaryLight darkHere2 = casterAt("gt_near_dark_here_2", LuminaryLight.Type.POINT, 0, 64, 3);
            LuminaryLight litFurther = casterAt("gt_near_lit_further", LuminaryLight.Type.POINT, 9, 64, 0);
            LuminaryLight litOnlyHere = casterAt("gt_near_lit_only_here", LuminaryLight.Type.POINT, 12, 64, 0);
            litOnlyHere.setBrightness(0f);
            java.util.function.ToDoubleFunction<LuminaryLight> shown = l ->
                    l == darkHere1 || l == darkHere2 ? 0.0 : l == litOnlyHere ? 3.0 : l.getBrightness();
            ShadowManager.clear();
            spot.clear();
            point.clear();
            int dropped = ShadowManager.pickCasters(List.of(darkHere1, darkHere2, litFurther, litOnlyHere), null, here, shown,
                    maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(litFurther, litOnlyHere)) && dropped == 0,
                    "with lights dark here the point slots went to " + lightNames(point) + ", " + dropped + " left out");
            // A soloed projector is the only light drawn, so it is the only one picked, and it shows its picture.
            ShadowManager.clear();
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(farProjector), null, here, maxSpot, maxPoint, spot, point);
            check(farProjector.getId().equals(ShadowManager.pickedImageOwner()), "the soloed projector does not show its picture");
            List<LuminaryLight> withSelected = List.of(farA, farB, near);
            spot.clear();
            point.clear();
            ShadowManager.clear();
            ShadowManager.pickCasters(withSelected, farB.getId(), here, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(farB, near)), "with a far light selected the point slots went to " + lightNames(point));

            // A camera-relative light stores its offset from the camera, so 1.5 blocks is its distance anywhere.
            LuminaryLight onCamera = casterAt("gt_near_on_camera", LuminaryLight.Type.POINT, 1.5, 0, 0);
            onCamera.setCameraRelative(true);
            check(Math.abs(ShadowManager.distanceTo(onCamera, atFar) - 1.5) < 1e-9,
                    "a camera-relative light is " + ShadowManager.distanceTo(onCamera, atFar) + " blocks away, not 1.5");
            ShadowManager.clear();
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(List.of(farA, near, onCamera), null, atFar, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(onCamera, farA)), "with a camera-relative light the slots went to " + lightNames(point));

            // The one projector image goes to the nearest projector that baked, but the projector showing
            // it keeps it until another is more than the margin nearer, and loses it when it doesn't bake.
            LuminaryLight gobo10 = casterAt("gt_near_gobo_10", LuminaryLight.Type.DIRECTIONAL, 10, 64, 0);
            LuminaryLight gobo9 = casterAt("gt_near_gobo_9", LuminaryLight.Type.DIRECTIONAL, 9, 64, 0);
            LuminaryLight gobo7 = casterAt("gt_near_gobo_7", LuminaryLight.Type.DIRECTIONAL, 7, 64, 0);
            ShadowManager.clear();
            check(ShadowManager.goboOwnerFor(List.of(gobo9, gobo10), here) == gobo9,
                    "with no projector showing its image the nearest did not get it");
            ShadowManager.publish(Map.of(), Map.of(), gobo10.getId());
            check(ShadowManager.goboOwnerFor(List.of(gobo9, gobo10), here) == gobo10,
                    "a projector 1 block nearer took the image from the one showing it");
            check(ShadowManager.goboOwnerFor(List.of(gobo7, gobo10), here) == gobo7,
                    "a projector 3 blocks nearer did not take the image");
            check(ShadowManager.goboOwnerFor(List.of(gobo9), here) == gobo9,
                    "the image stayed with a projector that did not bake");
            check(ShadowManager.goboOwnerFor(List.of(), here) == null, "with no projector baked one got the image");
            ShadowManager.clear();

            // A selected point light left out is told its own pool's size.
            String hint = ShadowManager.slotHint(true, true, false, 0, 1, maxSpot, maxPoint);
            check("No point slot left (2 of 2 in use)".equals(hint), "for a selected point light the line reads '" + hint + "'");
        } finally {
            ShadowManager.clear();
        }
        helper.succeed();
    }

    /**
     * The slot counts the editor shows are the real ones for each kind of light and each Shadow Quality:
     * point lights 2, 4, 8 and 16 from Fast to Extreme, directional and area lights 4, 12, 24 and 48. The
     * hover text gives each count with its kind of light, so it can't be read as 12 point lights at Fancy,
     * and each quality's video memory budget for the maps: 16, 128, 512 and 1024 MiB.
     */
    public static void shadowSlotCounts(GameTestHelper helper) {
        int[][] want = {{0, 0}, {2, 4}, {4, 12}, {8, 24}, {16, 48}};   // Off, Fast, Fancy, Ultra, Extreme: point, then the rest
        ShadowQuality[] tiers = ShadowQuality.values();
        check(tiers.length == want.length, "there are " + tiers.length + " shadow qualities, not 5");
        for (int i = 0; i < tiers.length; i++) {
            check(tiers[i].maxPointCasters == want[i][0] && tiers[i].maxSpotCasters == want[i][1],
                    tiers[i] + " has " + tiers[i].maxPointCasters + " point and " + tiers[i].maxSpotCasters
                            + " other slots, not " + want[i][0] + " and " + want[i][1]);
        }
        int[] budgets = {0, 16, 128, 512, 1024};
        for (int i = 0; i < tiers.length; i++) {
            check(tiers[i].vramBudgetMiB == budgets[i], tiers[i] + "'s maps may take " + tiers[i].vramBudgetMiB + " MiB, not " + budgets[i]);
        }
        String counts = "Point lights: Fast 2, Fancy 4, Ultra 8, Extreme 16. Directional and area lights: Fast 4, Fancy 12, Ultra 24, Extreme 48.";
        check(counts.equals(ShadowManager.slotCounts()), "the counts read '" + ShadowManager.slotCounts() + "'");
        String fancy = ShadowManager.slotTooltip(ShadowQuality.FANCY);
        check(fancy.startsWith("Shadow slots at Fancy: 4 for point lights, 12 for directional and area lights. ")
                        && fancy.contains("then the lights nearest to you.") && fancy.contains(counts)
                        && fancy.contains("128 MiB"),
                "the slot line's hover text at Fancy reads '" + fancy + "'");
        String ultra = ShadowManager.slotTooltip(ShadowQuality.ULTRA);
        check(ultra.startsWith("Shadow slots at Ultra: 8 for point lights, 24 for directional and area lights. ")
                        && ultra.contains("512 MiB"),
                "the slot line's hover text at Ultra reads '" + ultra + "'");
        String quality = ShadowManager.qualityTooltip();
        check(quality.contains(counts) && quality.contains("nearest to you")
                        && quality.contains("Fast 16, Fancy 128, Ultra 512 and Extreme 1024 MiB"),
                "the Shadow Quality hover text reads '" + quality + "'");

        // The budget sizes the maps: Fancy's 12 spot and 4 point casters at 1024 pixels would take 432 MiB,
        // so the larger array is halved until both fit in 128 MiB, never below 256 pixels.
        ShadowMapBudget.Plan full = ShadowMapBudget.plan(ShadowQuality.FANCY, 12, 4, 2048, 12);
        check(full.bytes() <= 128L << 20 && full.spotRes() >= 256 && full.pointRes() >= 256
                        && full.spotLayers() == 12 && full.pointLights() == 4 && full.pointSmaller(ShadowQuality.FANCY),
                "Fancy's full plan is " + full);
        ShadowMapBudget.Plan one = ShadowMapBudget.plan(ShadowQuality.FANCY, 1, 0, 2048, 12);
        check(one.spotRes() == 1024 && one.spotLayers() == ShadowMapBudget.SPOT_STEP && one.pointLights() == 0,
                "one spot caster at Fancy is planned as " + one);
        for (ShadowQuality q : tiers) {
            if (q == ShadowQuality.OFF) continue;
            ShadowMapBudget.Plan p = ShadowMapBudget.plan(q, q.maxSpotCasters, q.maxPointCasters, 2048, 12);
            check(p.bytes() <= (long) q.vramBudgetMiB << 20 && p.spotLayers() == q.maxSpotCasters
                            && p.pointLights() == q.maxPointCasters, q + " at its caps is planned as " + p);
        }
        // A GL with only 30 array layers: 30 spot maps, and 5 point lights of six faces each.
        ShadowMapBudget.Plan few = ShadowMapBudget.plan(ShadowQuality.EXTREME, 48, 16, 30, 12);
        check(few.spotLayers() == 30 && few.pointLights() == 5, "with 30 GL layers the plan is " + few);
        for (String s : List.of(fancy, ultra, quality)) {
            check(s.indexOf('\u2013') < 0 && s.indexOf('\u2014') < 0, "a long dash in '" + s + "'");
        }
        helper.succeed();
    }

    /**
     * Pane's Toggle Pane overlay key starts on Z, a key that no game bind and no Luminary bind uses on
     * this version. Each class is read as its class file, so the test sees the defaults this version
     * really registers without starting a client: the game's in Options, Luminary's in LuminaryConfig,
     * and Pane's in its Fabric or NeoForge entry point. A reader that found nothing would pass anything,
     * so the test also wants the game's Social Interactions on P and Inventory on E, and every Luminary
     * key it knows of.
     */
    public static void paneToggleKeyIsFree(GameTestHelper helper) {
        Map<String, Integer> game = keyDefaults("net/minecraft/client/Options.class", "key.");
        Map<String, Integer> luminary = keyDefaults("net/luminary/config/LuminaryConfig.class", "key.luminary.");
        Map<String, Integer> pane = new LinkedHashMap<>();
        for (String entry : List.of("net/ethrocky/pane/PaneClient.class", "net/ethrocky/pane/PaneNeoForge.class")) {
            Map<String, Integer> found = keyDefaults(entry, "key.pane.");
            if (found != null) pane.putAll(found);
        }
        check(game != null, "the game's Options class file could not be read");
        check(luminary != null, "LuminaryConfig's class file could not be read");
        check(game.size() >= 25, "only " + game.size() + " game key binds were read: " + game);
//? if >=26.4 {
        /*check(Integer.valueOf(com.mojang.blaze3d.platform.InputConstants.KEY_E).equals(game.get("key.inventory")),
                "the game binds read wrong: Inventory " + game.get("key.inventory"));
*///?} else {
        check(Integer.valueOf(com.mojang.blaze3d.platform.InputConstants.KEY_P).equals(game.get("key.socialInteractions"))
                        && Integer.valueOf(com.mojang.blaze3d.platform.InputConstants.KEY_E).equals(game.get("key.inventory")),
                "the game binds read wrong: Social Interactions " + game.get("key.socialInteractions") + ", Inventory " + game.get("key.inventory"));
//?}
        for (String k : List.of("key.luminary.editor", "key.luminary.visualiser", "key.luminary.gizmo_grab",
                "key.luminary.gizmo_mode", "key.luminary.scene_hud", "key.luminary.animation",
                "key.luminary.free_mouse")) {
            check(luminary.containsKey(k), "Luminary's " + k + " was not read: " + luminary);
        }
        Integer toggle = pane.get("key.pane.toggle");
        check(toggle != null, "Pane's toggle key was not read: " + pane);
        check(toggle == com.mojang.blaze3d.platform.InputConstants.KEY_Z, "Pane's toggle key starts on " + toggle + ", not Z");
        List<String> clashes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : game.entrySet()) if (e.getValue().equals(toggle)) clashes.add(e.getKey());
        for (Map.Entry<String, Integer> e : luminary.entrySet()) if (e.getValue().equals(toggle)) clashes.add(e.getKey());
        check(clashes.isEmpty(), "Pane's toggle key shares its key with " + clashes);
        helper.succeed();
    }

    /**
     * Every key bind a class registers, read from its class file: the bind's name (a string starting
     * with {@code prefix}) and its default key, the first whole number pushed between the name and the
     * call that makes the bind (a KeyMapping constructor, or Luminary's own {@code create}). Mouse
     * binds, and binds with no key (below 1, which is no key in either numbering), are left out. Null
     * when the class file isn't there.
     */
    static Map<String, Integer> keyDefaults(String classFile, String prefix) {
        byte[] bytes;
        try (InputStream in = LuminaryTestBodies.class.getClassLoader().getResourceAsStream(classFile)) {
            if (in == null) return null;
            bytes = in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
        org.objectweb.asm.tree.ClassNode node = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(bytes).accept(node, 0);
        Map<String, Integer> out = new LinkedHashMap<>();
        for (org.objectweb.asm.tree.MethodNode m : node.methods) {
            String name = null;
            Integer key = null;
            boolean mouse = false;
            int steps = 0;
            for (org.objectweb.asm.tree.AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() < 0) continue;   // labels, line numbers and frames
                if (insn instanceof org.objectweb.asm.tree.LdcInsnNode ldc && ldc.cst instanceof String s && s.startsWith(prefix)
                        && !s.startsWith("key.keyboard.") && !s.startsWith("key.mouse.") && !s.startsWith("key.categor")) {
                    name = s;
                    key = null;
                    mouse = false;
                    steps = 0;
                    continue;
                }
                if (name == null) continue;
                if (++steps > 16) {   // too far from the name to be its bind
                    name = null;
                    continue;
                }
                Integer v = pushedInt(insn);
                if (v != null && key == null) key = v;
                if (insn instanceof org.objectweb.asm.tree.FieldInsnNode f && f.name.equals("MOUSE")) mouse = true;
                if (insn instanceof org.objectweb.asm.tree.MethodInsnNode call
                        && (call.name.equals("<init>") && call.owner.endsWith("KeyMapping")
                            || call.name.equals("create") && call.getOpcode() == org.objectweb.asm.Opcodes.INVOKESTATIC)) {
                    if (key != null && key > 0 && !mouse) out.put(name, key);
                    name = null;
                }
            }
        }
        return out;
    }

    /** The whole number an instruction pushes, or null when it pushes none. */
    private static Integer pushedInt(org.objectweb.asm.tree.AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op >= org.objectweb.asm.Opcodes.ICONST_M1 && op <= org.objectweb.asm.Opcodes.ICONST_5) {
            return op - org.objectweb.asm.Opcodes.ICONST_0;
        }
        if ((op == org.objectweb.asm.Opcodes.BIPUSH || op == org.objectweb.asm.Opcodes.SIPUSH)
                && insn instanceof org.objectweb.asm.tree.IntInsnNode i) {
            return i.operand;
        }
        if (insn instanceof org.objectweb.asm.tree.LdcInsnNode ldc && ldc.cst instanceof Integer n) return n;
        return null;
    }

    /**
     * Casters loaded from a save against fresh ones, through the paths the game uses. The server keeps its
     * lights in the order it got them: a world's lights.json in file order when it starts, then each new
     * light at the end. A joining player's game copies that order and adds later lights at the end too.
     * Picked in that order alone, the lights loaded from the save take every slot and a light made this
     * session gets none wherever the player stands; one loaded light takes only one of the two.
     * Here two far point lights are saved to a lights file and read back by LightSerializer into the
     * server's LightManager, as at a server start, beside a near light loaded on its own in a second save,
     * and a near one and a far one are made by createLight, as {@code /luminary light create} and the
     * editor's + Add do. In the order a joining player gets them, the loaded ones come first and the list
     * order leaves the near fresh light out; picked from where the player stands, it gets a slot. A loaded
     * light near the player and fresh ones far away work the same way. Every light is removed again.
     */
    static void loadedAndFreshCasters(int maxSpot, int maxPoint) {
        LightManager mgr = LightManager.get();
        check(mgr != null, "no light manager: Luminary's server start hook did not run");
        List<LuminaryLight> before = new ArrayList<>(mgr.getAllLights());
        List<UUID> ours = new ArrayList<>();
        Path saved = null;
        try {
            saved = Files.createTempFile("luminary-gt-lights", ".json");
            LuminaryLight savedA = casterAt(unique("gt_loaded_far_a"), LuminaryLight.Type.POINT, 230, 64, 0);
            LuminaryLight savedB = casterAt(unique("gt_loaded_far_b"), LuminaryLight.Type.POINT, 230, 64, 6);
            LuminaryLight savedNear = casterAt(unique("gt_loaded_near"), LuminaryLight.Type.POINT, -3, 64, 0);
            for (LuminaryLight l : List.of(savedA, savedB, savedNear)) l.setPersistent(true);
            net.luminary.light.LightSerializer.save(saved, List.of(savedA, savedB));
            List<LuminaryLight> loaded = net.luminary.light.LightSerializer.load(saved);
            check(loaded.size() == 2 && loaded.get(0).getId().equals(savedA.getId())
                            && loaded.get(0).getShadowMode() == LuminaryLight.ShadowMode.BOTH
                            && loaded.get(0).getType() == LuminaryLight.Type.POINT,
                    "the saved casters did not load back as they were saved: " + lightNames(loaded));
            for (LuminaryLight l : loaded) ours.add(l.getId());
            List<LuminaryLight> startup = new ArrayList<>(loaded);
            startup.addAll(before);
            mgr.setLights(startup);   // as a server start does with the world's lights.json

            LuminaryLight fresh = mgr.createLight(unique("gt_fresh_near"), new Vec3(2, 64, 0));
            ours.add(fresh.getId());
            fresh.setType(LuminaryLight.Type.POINT);
            fresh.setShadowMode(LuminaryLight.ShadowMode.BOTH);
            fresh.setBrightness(1f);
            LuminaryLight freshFar = mgr.createLight(unique("gt_fresh_far"), new Vec3(-230, 64, 0));
            ours.add(freshFar.getId());
            freshFar.setType(LuminaryLight.Type.POINT);
            freshFar.setShadowMode(LuminaryLight.ShadowMode.BOTH);
            freshFar.setBrightness(1f);

            // What a joining player's game holds, in the order the server sends it.
            List<LuminaryLight> joined = new ArrayList<>();
            for (LuminaryLight l : mgr.getAllLights()) if (ours.contains(l.getId())) joined.add(l);
            check(joined.size() == 4 && joined.get(0).getId().equals(savedA.getId()) && joined.get(1).getId().equals(savedB.getId())
                            && joined.get(2) == fresh && joined.get(3) == freshFar,
                    "the server's order is not the saved lights first and the new ones after: " + lightNames(joined));
            LuminaryLight loadedA = joined.get(0), loadedB = joined.get(1);
            Vec3 player = new Vec3(0, 64, 0);
            List<LuminaryLight> spot = new ArrayList<>(), point = new ArrayList<>();
            ShadowManager.clear();
            ShadowManager.pickCasters(joined, (UUID) null, maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(loadedA, loadedB)),
                    "picked in the server's order the loaded lights should take both slots, as reported: " + lightNames(point));
            spot.clear();
            point.clear();
            ShadowManager.clear();
            ShadowManager.pickCasters(joined, null, player, maxSpot, maxPoint, spot, point);
            check(point.contains(fresh), "the fresh light 2 blocks away got no slot from the loaded far ones: " + lightNames(point));
            check(point.equals(List.of(fresh, loadedA)), "the point slots went to " + lightNames(point));

            // The loaded lights held both slots while the player stood by them, then the player came back.
            spot.clear();
            point.clear();
            ShadowManager.clear();
            ShadowManager.pickCasters(joined, null, new Vec3(228, 64, 3), maxSpot, maxPoint, spot, point);
            check(point.equals(List.of(loadedA, loadedB)), "by the loaded lights the slots went to " + lightNames(point));
            spot.clear();
            point.clear();
            ShadowManager.pickCasters(joined, null, player, maxSpot, maxPoint, spot, point);
            check(point.contains(fresh), "back by the fresh light it got no slot from the loaded lights that held them: " + lightNames(point));

            // The other way round: a light loaded on its own near the player, the fresh one moved far.
            Path second = Files.createTempFile("luminary-gt-lights", ".json");
            try {
                net.luminary.light.LightSerializer.save(second, List.of(savedNear));
                List<LuminaryLight> loadedNear = net.luminary.light.LightSerializer.load(second);
                check(loadedNear.size() == 1, "the second save loaded " + loadedNear.size() + " lights");
                LuminaryLight oldNear = loadedNear.get(0);
                fresh.setPosition(new Vec3(0, 64, 240));
                spot.clear();
                point.clear();
                ShadowManager.clear();
                ShadowManager.pickCasters(List.of(loadedA, fresh, freshFar, oldNear), null, player, maxSpot, maxPoint, spot, point);
                check(point.get(0) == oldNear, "the loaded light 3 blocks away is not first: " + lightNames(point));
            } finally {
                Files.deleteIfExists(second);
            }
        } catch (IOException e) {
            throw new IllegalStateException("could not write the test's lights file", e);
        } finally {
            ShadowManager.clear();
            for (UUID id : ours) mgr.removeLight(id);
            if (saved != null) {
                try {
                    Files.deleteIfExists(saved);
                } catch (IOException ignored) {
                    // a temp file left behind does no harm
                }
            }
        }
        List<LuminaryLight> after = new ArrayList<>(mgr.getAllLights());
        check(after.equals(before), "the test's lights were not all removed: " + lightNames(after));
    }

    /** A caster as {@link #caster} makes it, at the given position. */
    static LuminaryLight casterAt(String name, LuminaryLight.Type type, double x, double y, double z) {
        LuminaryLight light = caster(name, type, LuminaryLight.ShadowMode.BOTH);
        light.setPosition(new Vec3(x, y, z));
        return light;
    }

    /**
     * light setgroup with "none" (any case) or "-" and light cleargroup take a light out of its group and
     * say so; cleargroup refuses a light that does not exist. A group can't be renamed "none" or given a
     * parent called "none" or "-", LightNames says why, and a light or group setting an earlier build saved
     * under "none" or "-" loads without it, and an exclusive set that held only such groups is dropped.
     * The log gives each such group one line for its lights, counted by id, also when a scene's stored
     * looks of them are read with them, as a world and an import are, and one line for its entries in
     * groups.json.
     * Also the Plural helper every count goes through, and the words a
     * finished patch uses for where its patch came from.
     */
    public static void lightClearGroupAndWording(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_cg_light"), group = unique("gt_cg_group");
        String child = unique("gt_cg_child"), set = unique("gt_cg_set");
        String keptSet = unique("gt_cg_kept"), emptySet = unique("gt_cg_empty");
        String imported = unique("gt_cg_imp"), importedScene = unique("gt_cg_impscene");
        Path saved = null, groupsFile = null, oldLights = null, oldScenes = null;
        // Every line the mod logs while this test runs, to count the lines about dropped groups.
        List<String> logged = new java.util.concurrent.CopyOnWriteArrayList<>();
        org.apache.logging.log4j.core.Logger modLog = (org.apache.logging.log4j.core.Logger)
                org.apache.logging.log4j.LogManager.getLogger(net.luminary.LuminaryMod.LOGGER.getName());
        org.apache.logging.log4j.core.appender.AbstractAppender catcher = new org.apache.logging.log4j.core.appender.AbstractAppender(
                "luminary-gametest-" + UUID.randomUUID(), null, null, true, org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
            @Override
            public void append(org.apache.logging.log4j.core.LogEvent event) {
                logged.add(event.getMessage().getFormattedMessage());
            }
        };
        // Adding the appender also makes a logging config of the logger's own when it had none; both
        // are taken out again at the end.
        org.apache.logging.log4j.core.config.Configuration logConfig = modLog.getContext().getConfiguration();
        boolean ownLogConfig = !logConfig.getLoggers().containsKey(modLog.getName());
        catcher.start();
        modLog.addAppender(catcher);
        try {
            must(source, out, "luminary light create " + a);
            must(source, out, "luminary light setgroup " + a + " " + group);
            check(group.equals(light(a).getGroup()), "setgroup did not set the group: " + light(a).getGroup());
            out.clear();
            must(source, out, "luminary light setgroup " + a + " none");
            check(light(a).getGroup() == null, "setgroup none made a group called " + light(a).getGroup());
            check(out.contains("Cleared the group of '" + a + "' (it was '" + group + "')"), "setgroup none said: " + out);
            check(LightGroupManager.get().listGroups().stream().noneMatch(g -> g.equalsIgnoreCase("none")),
                    "a group called none exists: " + LightGroupManager.get().listGroups());
            must(source, out, "luminary light setgroup " + a + " " + group);
            must(source, out, "luminary light setgroup " + a + " NONE");
            check(light(a).getGroup() == null, "setgroup NONE made a group called " + light(a).getGroup());
            must(source, out, "luminary light setgroup " + a + " " + group);
            out.clear();
            must(source, out, "luminary light cleargroup " + a);
            check(light(a).getGroup() == null, "cleargroup left the group " + light(a).getGroup());
            check(out.contains("Cleared the group of '" + a + "' (it was '" + group + "')"), "cleargroup said: " + out);
            out.clear();
            must(source, out, "luminary light cleargroup " + a);
            check(out.contains("(it had none)"), "cleargroup on a light with no group said: " + out);
            expect(source, out, "luminary light cleargroup " + unique("gt_no_light"), 0, "cleargroup found a light that does not exist");

            must(source, out, "luminary light setgroup " + a + " " + group);
            out.clear();
            expect(source, out, "luminary group rename " + group + " none", 0, "a group was renamed none");
            check(out.contains("can't be named 'none'"), "renaming a group to none said: " + out);
            check(group.equals(light(a).getGroup()), "the refused rename changed the group to " + light(a).getGroup());
            check(net.luminary.light.LightNames.groupProblem("None") != null && net.luminary.light.LightNames.groupProblem("-") != null
                            && net.luminary.light.LightNames.groupProblem(group) == null,
                    "LightNames does not keep none and - for no group");
            out.clear();
            expect(source, out, "luminary group setparent " + group + " none", 0, "a group got a parent called none");
            check(out.contains("can't be named 'none' or '-'"), "setparent none said: " + out);
            expect(source, out, "luminary group setparent " + group + " -", 0, "a group got a parent called -");
            check(LightGroupManager.get().getParent(group) == null,
                    "a refused setparent left the parent " + LightGroupManager.get().getParent(group));
            must(source, out, "luminary light setgroup " + a + " -");
            check(light(a).getGroup() == null, "setgroup - made a group called " + light(a).getGroup());

            // A light saved in a group called "none" by an earlier build loads with no group.
            LuminaryLight old = new LuminaryLight(UUID.randomUUID(), unique("gt_cg_saved"), new Vec3(0, 64, 0));
            old.setPersistent(true);
            old.setGroup("none");
            saved = Files.createTempFile("luminary-gt-group", ".json");
            net.luminary.light.LightSerializer.save(saved, List.of(old));
            List<LuminaryLight> loaded = net.luminary.light.LightSerializer.load(saved);
            check(loaded.size() == 1 && loaded.get(0).getGroup() == null,
                    "a light saved in a group called none loaded in " + (loaded.isEmpty() ? "nothing" : loaded.get(0).getGroup()));

            // So does a groups.json with a tint, a parent and exclusive set places under none or -.
            LightGroupManager gm = LightGroupManager.get();
            groupsFile = Files.createTempFile("luminary-gt-groups", ".json");
            Files.writeString(groupsFile, "{\"tints\":{\"none\":[1,0,0],\"-\":[0,1,0]},\"parents\":{\"" + child
                    + "\":\"None\"},\"exclusiveSets\":{\"" + set + "\":[\"NONE\",\"-\"],\"" + keptSet + "\":[\"none\",\""
                    + group + "\"],\"" + emptySet + "\":[]}}");
            net.luminary.group.GroupSerializer.load(groupsFile, gm);
            check(gm.getTint("none") == null && gm.getTint("-") == null, "a saved tint for none or - was loaded");
            check(gm.getParent(child) == null, "a saved parent called None was loaded: " + gm.getParent(child));
            Map<String, Set<String>> sets = gm.getAllExclusiveSets();
            check(!sets.containsKey(set), "an exclusive set that held only none and - loaded with the members " + sets.get(set));
            check(Set.of(group).equals(sets.get(keptSet)), "an exclusive set saved with none and a group loaded as " + sets.get(keptSet));
            check(sets.containsKey(emptySet) && sets.get(emptySet).isEmpty(),
                    "an exclusive set saved empty loaded as " + sets.get(emptySet));
            // none in its tint, None as a parent and NONE and none in two sets: one line, and one for -.
            List<String> groupLines = logged.stream().filter(s -> s.contains("left out saved group data for")).toList();
            check(groupLines.size() == 2 && groupLines.stream().anyMatch(s -> s.contains("for 'none'"))
                            && groupLines.stream().anyMatch(s -> s.contains("for '-'")),
                    "groups.json with none four times and - twice logged " + groupLines);

            // Two lights in none (one saved as None), read as the world is, with a scene's stored looks of
            // them: one line names both. A light read with no gathering still gets its own line.
            LuminaryLight first = new LuminaryLight(UUID.randomUUID(), unique("gt_cg_old"), new Vec3(0, 64, 0));
            LuminaryLight second = new LuminaryLight(UUID.randomUUID(), unique("gt_cg_old"), new Vec3(1, 64, 0));
            first.setGroup("none");
            second.setGroup("None");
            for (LuminaryLight l : List.of(first, second)) l.setPersistent(true);
            oldLights = Files.createTempFile("luminary-gt-oldlights", ".json");
            net.luminary.light.LightSerializer.save(oldLights, List.of(first, second));
            net.luminary.scene.LuminaryScene withLooks = new net.luminary.scene.LuminaryScene(UUID.randomUUID(), unique("gt_cg_scene"));
            for (LuminaryLight l : List.of(first, second)) withLooks.addLight(l.getId());
            // first's stored look has the name it had before a rename; it is still one light.
            LuminaryLight firstBefore = new LuminaryLight(first.getId(), first.getName() + "_before", first.getPosition());
            firstBefore.setGroup("none");
            firstBefore.setPersistent(true);
            withLooks.setLook(first.getId(), firstBefore);
            withLooks.setLook(second.getId(), second);
            oldScenes = Files.createTempFile("luminary-gt-oldscenes", ".json");
            net.luminary.scene.SceneSerializer.save(oldScenes, List.of(withLooks));
            logged.clear();
            net.luminary.light.LightSerializer.beginNoGroupNotes();
            try {
                List<LuminaryLight> both = net.luminary.light.LightSerializer.load(oldLights);
                net.luminary.scene.SceneSerializer.Loaded scenes = net.luminary.scene.SceneSerializer.loadAll(oldScenes);
                check(both.size() == 2 && both.stream().allMatch(l -> l.getGroup() == null),
                        "two lights saved in none loaded in " + both.stream().map(LuminaryLight::getGroup).toList());
                check(scenes.scenes().size() == 1 && scenes.scenes().get(0).getLook(first.getId()) != null
                                && scenes.scenes().get(0).getLook(first.getId()).getGroup() == null,
                        "a stored look in none did not load without its group");
                check(logged.stream().noneMatch(s -> s.contains("in a group named")),
                        "a line about a group named none was logged before the load was done: " + logged);
            } finally {
                net.luminary.light.LightSerializer.endNoGroupNotes();
            }
            List<String> lightLines = logged.stream().filter(s -> s.contains("in a group named")).toList();
            check(lightLines.size() == 1 && lightLines.get(0).contains("2 lights were in a group named 'none'")
                            && lightLines.get(0).contains(first.getName()) && lightLines.get(0).contains(second.getName())
                            && !lightLines.get(0).contains(firstBefore.getName()),
                    "two lights in none, read with their stored looks, logged " + lightLines);

            // An import goes through the same gathering: a light in none and a scene whose stored look of
            // it, also in none, has the light's older name give one line naming the light.
            LuminaryLight toImport = new LuminaryLight(UUID.randomUUID(), imported, new Vec3(2, 64, 0));
            toImport.setGroup("none");
            toImport.setPersistent(true);
            LuminaryLight importedBefore = new LuminaryLight(toImport.getId(), imported + "_before", toImport.getPosition());
            importedBefore.setGroup("none");
            importedBefore.setPersistent(true);
            net.luminary.scene.LuminaryScene importScene = new net.luminary.scene.LuminaryScene(UUID.randomUUID(), importedScene);
            importScene.addLight(toImport.getId());
            importScene.setLook(toImport.getId(), importedBefore);
            com.google.gson.JsonObject sceneJson = new com.google.gson.JsonObject();
            sceneJson.addProperty("id", importScene.getId().toString());
            sceneJson.addProperty("name", importedScene);
            com.google.gson.JsonArray sceneLightIds = new com.google.gson.JsonArray();
            sceneLightIds.add(toImport.getId().toString());
            sceneJson.add("lightIds", sceneLightIds);
            sceneJson.add("looks", net.luminary.scene.SceneSerializer.writeLooks(importScene));
            com.google.gson.JsonObject export = new com.google.gson.JsonObject();
            com.google.gson.JsonArray exportLights = new com.google.gson.JsonArray();
            exportLights.add(net.luminary.light.LightSerializer.serialize(toImport));
            export.add("lights", exportLights);
            com.google.gson.JsonArray exportScenes = new com.google.gson.JsonArray();
            exportScenes.add(sceneJson);
            export.add("scenes", exportScenes);
            logged.clear();
            net.luminary.io.ImportExportManager.ImportResult result = net.luminary.io.ImportExportManager.importFromString(
                    helper.getLevel().getServer(), java.util.Base64.getEncoder().encodeToString(
                            export.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            check(result.success() && result.lights() == 1 && result.scenes() == 1,
                    "the import with a light in none failed: " + result);
            check(light(imported).getGroup() == null, "an imported light in none kept the group " + light(imported).getGroup());
            lightLines = logged.stream().filter(s -> s.contains("in a group named")).toList();
            check(lightLines.size() == 1 && lightLines.get(0).contains("light '" + imported + "' was in a group named 'none'"),
                    "an import with a light in none and its stored look logged " + lightLines);
            logged.clear();
            net.luminary.light.LightSerializer.load(saved);
            lightLines = logged.stream().filter(s -> s.contains("in a group named")).toList();
            check(lightLines.size() == 1 && lightLines.get(0).contains("light '" + old.getName() + "' was in a group named 'none'"),
                    "one light in none read on its own logged " + lightLines);

            check("1 light".equals(net.luminary.util.Plural.of(1, "light")) && "2 lights".equals(net.luminary.util.Plural.of(2, "light"))
                            && "0 entries".equals(net.luminary.util.Plural.of(0, "entry", "entries"))
                            && "was".equals(net.luminary.util.Plural.word(1, "was", "were")),
                    "Plural counts wrongly: " + net.luminary.util.Plural.of(1, "light") + ", " + net.luminary.util.Plural.of(2, "light"));
            check("the built-in patch".equals(ShaderPackPatcher.patchSource("built-in"))
                            && "the online patch".equals(ShaderPackPatcher.patchSource("online"))
                            && "the saved copy of the online patch".equals(ShaderPackPatcher.patchSource("saved"))
                            && "the local test patch".equals(ShaderPackPatcher.patchSource("local test"))
                            && "the test list's patch".equals(ShaderPackPatcher.patchSource("test")),
                    "the patch source words are " + ShaderPackPatcher.patchSource("local test") + " and " + ShaderPackPatcher.patchSource("saved"));
        } catch (IOException e) {
            throw new IllegalStateException("could not write the test's lights file", e);
        } finally {
            modLog.removeAppender(catcher);
            logConfig.getAppenders().remove(catcher.getName());
            if (ownLogConfig && logConfig.getLoggers().containsKey(modLog.getName())) {
                logConfig.removeLogger(modLog.getName());
                modLog.getContext().updateLoggers();
            }
            catcher.stop();
            run(source, "luminary light delete " + a);
            run(source, "luminary scene delete " + importedScene);
            run(source, "luminary light delete " + imported);
            if (LightGroupManager.get() != null) {
                for (String s : List.of(set, keptSet, emptySet)) LightGroupManager.get().deleteExclusiveSet(s);
            }
            for (Path p : new Path[] {saved, groupsFile, oldLights, oldScenes}) {
                if (p == null) continue;
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // a temp file left behind does no harm
                }
            }
        }
        helper.succeed();
    }

    /**
     * The scene sequence, and the scene it last stepped to, are saved with the scenes and come back on
     * load. The steps are made with the commands, in another order than the scenes were made, so the
     * saved places and not the file's own order must give the sequence back. They are saved to a file
     * of the test's own by the code the server saves with, and read back into the scene manager, where
     * {@code scene sequence list},
     * {@code scene info} and the next step find them. Adding a step marks the scenes for saving, and a
     * scenes.json from before the sequence was saved loads with an empty one.
     */
    public static void sceneSequenceSaved(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_seq_a"), b = unique("gt_seq_b"), c = unique("gt_seq_c");
        SceneManager sm = SceneManager.get();
        List<UUID> keptSequence = new ArrayList<>(sm.getSequence());
        int keptIndex = sm.getSequenceIndex();
        Path file = null;
        try {
            must(source, out, "luminary scene create " + a);
            must(source, out, "luminary scene create " + b);
            must(source, out, "luminary scene create " + c);
            must(source, out, "luminary scene sequence clear");
            sm.clearDirty();
            // c, a, b: the file lists the scenes a, b, c, the order they were made in.
            must(source, out, "luminary scene sequence add " + c);
            check(sm.isDirty(), "adding a scene to the sequence did not mark the scenes for saving");
            must(source, out, "luminary scene sequence add " + a);
            must(source, out, "luminary scene sequence add " + b);
            must(source, out, "luminary scene sequence next");
            must(source, out, "luminary scene sequence next");
            List<UUID> steps = new ArrayList<>(sm.getSequence());
            check(steps.equals(List.of(scene(c).getId(), scene(a).getId(), scene(b).getId())) && sm.getSequenceIndex() == 1,
                    "the sequence before saving is " + steps + " at " + sm.getSequenceIndex());

            file = Files.createTempFile("luminary-gt-scenes", ".json");
            net.luminary.scene.SceneSerializer.save(file, sm.getAll(), sm.getSequence(), sm.getSequenceIndex());
            String saved = Files.readString(file);
            check(saved.contains("\"sequencePosition\"") && saved.contains("\"sequenceCurrent\""),
                    "the saved scenes hold no sequence");
            net.luminary.scene.SceneSerializer.Loaded loaded = net.luminary.scene.SceneSerializer.loadAll(file);
            check(steps.equals(loaded.sequence()) && loaded.sequenceIndex() == 1,
                    "the sequence read back as " + loaded.sequence() + " at " + loaded.sequenceIndex() + ", not " + steps + " at 1");

            // As after a restart: the sequence is empty until the saved one is put back.
            must(source, out, "luminary scene sequence clear");
            sm.setSequence(loaded.sequence(), loaded.sequenceIndex());
            out.clear();
            check(run(source, "luminary scene sequence list") == 3, "sequence list after loading did not count 3: " + out);
            check(out.contains("1. " + c) && out.contains("2. " + a + " (current)") && out.contains("3. " + b),
                    "sequence list after loading said: " + out);
            out.clear();
            run(source, "luminary scene info " + a);
            check(out.contains("place 2 of 3 in the sequence, the current one"), "scene info after loading said: " + out);
            out.clear();
            run(source, "luminary scene info " + b);
            check(out.contains("place 3 of 3 in the sequence") && !out.contains("the current one"),
                    "scene info for the next scene said: " + out);
            must(source, out, "luminary scene sequence next");
            check(sm.getSequenceIndex() == 2 && sm.findById(steps.get(2)).map(s -> s.isActive()).orElse(false),
                    "the step after loading went to place " + (sm.getSequenceIndex() + 1) + ", not to " + b);

            // A scenes.json from before the sequence was saved loads with none.
            Files.writeString(file, "[{\"id\":\"" + UUID.randomUUID() + "\",\"name\":\"" + unique("gt_seq_old")
                    + "\",\"active\":false,\"lightIds\":[]}]");
            net.luminary.scene.SceneSerializer.Loaded old = net.luminary.scene.SceneSerializer.loadAll(file);
            check(old.scenes().size() == 1 && old.sequence().isEmpty() && old.sequenceIndex() == -1,
                    "an older scenes.json loaded " + old.scenes().size() + " scenes and the sequence " + old.sequence()
                            + " at " + old.sequenceIndex());
        } catch (IOException e) {
            throw new IllegalStateException("could not write the test's scenes file", e);
        } finally {
            run(source, "luminary scene delete " + a);
            run(source, "luminary scene delete " + b);
            run(source, "luminary scene delete " + c);
            SceneManager live = SceneManager.get();
            if (live != null) {
                live.clearSequence();
                live.setSequence(keptSequence, keptIndex);
            }
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // a temp file left behind does no harm
                }
            }
        }
        helper.succeed();
    }

    /**
     * Every Luminary key starts on a key of its own on this version: no game bind, no other Luminary
     * bind and no Pane bind starts on the same one. The game's F3 debug binds, from 1.21.11, are left
     * out: they only act with F3 held, and Luminary's keys do nothing while it is. Grab starts on N, as
     * the game's Quick Actions is on G from 1.21.6 and Ctrl, which the gizmo snaps with, plus Y is the
     * editor's redo. The free-mouse key starts on Y, with a guard of its own for Ctrl+Y (FreeMouseKey).
     * The classes are read as their class files, as in
     * {@link #paneToggleKeyIsFree}, and a reader that found nothing must not pass, so the test also
     * wants the game's Inventory on E, Quick Actions on G where the game has it, and Pane's toggle key.
     */
    public static void defaultKeysAreFree(GameTestHelper helper) {
        Map<String, Integer> game = keyDefaults("net/minecraft/client/Options.class", "key.");
        Map<String, Integer> luminary = keyDefaults("net/luminary/config/LuminaryConfig.class", "key.luminary.");
        Map<String, Integer> pane = new LinkedHashMap<>();
        for (String entry : List.of("net/ethrocky/pane/PaneClient.class", "net/ethrocky/pane/PaneNeoForge.class")) {
            Map<String, Integer> found = keyDefaults(entry, "key.pane.");
            if (found != null) pane.putAll(found);
        }
        check(game != null, "the game's Options class file could not be read");
        check(luminary != null, "LuminaryConfig's class file could not be read");
        check(game.size() >= 25, "only " + game.size() + " game key binds were read: " + game);
        check(Integer.valueOf(com.mojang.blaze3d.platform.InputConstants.KEY_E).equals(game.get("key.inventory")),
                "the game binds read wrong: Inventory " + game.get("key.inventory"));
        Integer quickActions = game.get("key.quickActions");
        check(quickActions == null || quickActions == com.mojang.blaze3d.platform.InputConstants.KEY_G,
                "the game's Quick Actions starts on " + quickActions + ", not G");
        check(pane.containsKey("key.pane.toggle"), "Pane's toggle key was not read: " + pane);
        for (String k : List.of("key.luminary.editor", "key.luminary.visualiser", "key.luminary.gizmo_grab",
                "key.luminary.gizmo_mode", "key.luminary.scene_hud", "key.luminary.animation",
                "key.luminary.free_mouse")) {
            check(luminary.containsKey(k), "Luminary's " + k + " was not read: " + luminary);
        }
        int grab = luminary.get("key.luminary.gizmo_grab");
        check(grab == com.mojang.blaze3d.platform.InputConstants.KEY_N, "Grab starts on " + grab + ", not N");
        int free = luminary.get("key.luminary.free_mouse");
        check(free == com.mojang.blaze3d.platform.InputConstants.KEY_Y, "the free-mouse key starts on " + free + ", not Y");
        List<String> clashes = new ArrayList<>();
        List<Map.Entry<String, Integer>> ours = new ArrayList<>(luminary.entrySet());
        for (int i = 0; i < ours.size(); i++) {
            Map.Entry<String, Integer> key = ours.get(i);
            for (Map.Entry<String, Integer> g : game.entrySet()) {
                if (!g.getKey().startsWith("key.debug.") && g.getValue().equals(key.getValue())) {
                    clashes.add(key.getKey() + " with " + g.getKey());
                }
            }
            for (int j = i + 1; j < ours.size(); j++) {
                if (ours.get(j).getValue().equals(key.getValue())) clashes.add(key.getKey() + " with " + ours.get(j).getKey());
            }
            for (Map.Entry<String, Integer> p : pane.entrySet()) {
                if (p.getValue().equals(key.getValue())) clashes.add(key.getKey() + " with " + p.getKey());
            }
        }
        check(clashes.isEmpty(), "Luminary keys start on keys already in use: " + clashes);
        helper.succeed();
    }

    /** The version mismatch lines say which side runs the older Luminary and give both protocol numbers:
     *  the client's chat line, the server's and the editor's note. */
    public static void mismatchLinesSayWhichSideIsOlder(GameTestHelper helper) {
        int ours = LuminaryProtocol.ours();
        int magic = LuminaryProtocol.VERSION & ~0xFF;
        String me = "protocol " + ours;
        String what = "Luminary is off for you here";
        List<String> lines = new ArrayList<>();
        // 0.18.6 is protocol 3, and the test jars sat just below this build.
        for (int stamp : new int[]{magic | 3, magic | (ours - 1)}) {
            int theirs = LuminaryProtocol.protocolOf(stamp);
            String client = LuminaryProtocol.clientLine(stamp, "0.19.0");
            check(client.contains("older") && !client.contains("newer") && client.contains("protocol " + theirs)
                    && client.contains(me), "the client's line for an older server: " + client);
            String server = LuminaryProtocol.serverLine(stamp, LuminaryProtocol.C2S_STAMPED_SINCE, "0.19.0", what);
            check(server.contains("older") && !server.contains("newer") && server.contains("protocol " + theirs)
                    && server.contains(me) && server.contains(what), "the server's line for an older client: " + server);
            String note = LuminaryProtocol.shortNote(stamp);
            check(note.contains("older") && note.contains(" " + theirs + " ") && note.endsWith(" " + ours),
                    "the editor's note for an older server: " + note);
            lines.add(client);
            lines.add(server);
            lines.add(note);
        }
        // A build just above this one.
        int newer = magic | (ours + 1);
        String client = LuminaryProtocol.clientLine(newer, "0.19.0");
        check(client.contains("newer") && !client.contains("older") && client.contains("protocol " + (ours + 1))
                && client.contains(me), "the client's line for a newer server: " + client);
        String server = LuminaryProtocol.serverLine(newer, LuminaryProtocol.C2S_STAMPED_SINCE, "0.19.0", what);
        check(server.contains("newer") && !server.contains("older") && server.contains("protocol " + (ours + 1))
                && server.contains(me), "the server's line for a newer client: " + server);
        String note = LuminaryProtocol.shortNote(newer);
        check(note.contains("newer") && note.contains(" " + (ours + 1) + " ") && note.endsWith(" " + ours),
                "the editor's note for a newer server: " + note);
        lines.add(client);
        lines.add(server);
        lines.add(note);
        // -1 carries no stamp: a build from before the stamp, which is older, except for the hello,
        // which every build that sends one stamps.
        client = LuminaryProtocol.clientLine(-1, "0.19.0");
        check(client.contains("older") && client.contains("before protocol numbers") && client.contains(me),
                "the client's line for a server from before the stamp: " + client);
        server = LuminaryProtocol.serverLine(-1, LuminaryProtocol.C2S_STAMPED_SINCE, "0.19.0", what);
        check(server.contains("older") && server.contains("protocol " + (LuminaryProtocol.C2S_STAMPED_SINCE - 1)
                + " or earlier") && server.contains(me), "the server's line for an unstamped payload: " + server);
        server = LuminaryProtocol.serverLine(-1, LuminaryProtocol.PRESETS_STAMPED_SINCE, "0.19.0", "the preset was not saved");
        check(server.contains("protocol " + (LuminaryProtocol.PRESETS_STAMPED_SINCE - 1) + " or earlier"),
                "the server's line for an unstamped preset save: " + server);
        lines.add(server);
        server = LuminaryProtocol.serverLine(-1, LuminaryProtocol.ALWAYS_STAMPED, "0.19.0", what);
        check(server.contains("can't identify") && !server.contains("older") && !server.contains("newer"),
                "the server's line for a hello without a stamp: " + server);
        note = LuminaryProtocol.shortNote(-1);
        check(note.contains("too old"), "the editor's note for a server from before the stamp: " + note);
        lines.add(client);
        lines.add(server);
        lines.add(note);
        // With no version from the loader the lines name the protocol alone.
        client = LuminaryProtocol.clientLine(magic | 3, null);
        check(client.contains("Luminary protocol " + ours) && !client.contains("null"),
                "the client's line with no version: " + client);
        server = LuminaryProtocol.serverLine(magic | 3, LuminaryProtocol.C2S_STAMPED_SINCE, null, what);
        check(server.contains("Luminary protocol " + ours) && !server.contains("null"),
                "the server's line with no version: " + server);
        lines.add(client);
        lines.add(server);
        for (String line : lines) {
            check(line.indexOf('\u2014') < 0 && line.indexOf('\u2013') < 0, "a long dash in: " + line);
        }
        // The note is one line in the editor's left column, which it would widen past this.
        for (int stamp : new int[]{magic | 3, magic | (ours - 1), newer, -1}) {
            String n = LuminaryProtocol.shortNote(stamp);
            check(n.length() <= 48, "the editor's note is too long: " + n);
        }
        helper.succeed();
    }

    // ---- lights per dimension

    static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> OVERWORLD =
            net.minecraft.world.level.Level.OVERWORLD;
    static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> NETHER =
            net.minecraft.world.level.Level.NETHER;

    /**
     * A light is made in the dimension the command runs in: the console's is the overworld, and a
     * source in another level (as execute in gives) puts it there, for light create, light copy and
     * projector create. info gives the full id, list marks each row and counts each dimension in its
     * header, list in and list here show one dimension's lights, and setdimension moves a light to
     * another dimension at the same x, y and z.
     */
    public static void lightDimensionFromSource(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        CommandSourceStack inNether = source.withLevel(netherLevel(helper));
        String home = unique("gt_dim_home"), away = unique("gt_dim_away"), proj = unique("gt_dim_proj");
        LuminaryLight copy = null;
        try {
            must(source, out, "luminary light create " + home);
            check(OVERWORLD.equals(light(home).getDimension()), "a light made from the console is in " + dim(light(home)));
            check(out.contains("in overworld"), "light create does not say the dimension: " + out);
            out.clear();
            must(inNether, out, "luminary light create " + away);
            check(NETHER.equals(light(away).getDimension()), "a light made in the Nether is in " + dim(light(away)));
            check(out.contains("in the_nether"), "light create in the Nether does not say so: " + out);
            must(inNether, out, "luminary projector create " + proj);
            check(NETHER.equals(light(proj).getDimension()), "a projector made in the Nether is in " + dim(light(proj)));

            out.clear();
            must(source, out, "luminary light info " + away);
            check(out.contains("dim=minecraft:the_nether"), "light info does not give the full dimension id: " + out);

            java.util.Set<UUID> before = new java.util.HashSet<>();
            for (LuminaryLight l : LightManager.get().getAllLights()) before.add(l.getId());
            must(source, out, "luminary light copy " + away);
            for (LuminaryLight l : LightManager.get().getAllLights()) if (!before.contains(l.getId())) copy = l;
            check(copy != null, "light copy made no light: " + out);
            check(NETHER.equals(copy.getDimension()), "the copy of a Nether light is in " + dim(copy));

            out.clear();
            int all = run(source, "luminary light list");
            check(all == LightManager.get().getAllLights().size(), "light list returned " + all + ": " + out);
            check(out.hasLineStartingWith(net.luminary.util.Plural.of(all, "light") + " (") && out.contains("the_nether "),
                    "light list's header does not count each dimension: " + out);
            check(out.contains("  dim=the_nether  ") && out.contains("  dim=overworld  "),
                    "light list does not mark each row's dimension: " + out);

            int inTheNether = LightManager.get().lightsIn(NETHER).size();
            out.clear();
            expect(source, out, "luminary light list in minecraft:the_nether", inTheNether, "list in should count the Nether's lights");
            check(out.contains(away) && !out.contains(home), "list in the_nether shows the wrong lights: " + out);
            out.clear();
            expect(inNether, out, "luminary light list here", inTheNether, "list here in the Nether should count the Nether's lights");
            check(out.contains(away) && !out.contains(home), "list here in the Nether shows the wrong lights: " + out);
            out.clear();
            expect(source, out, "luminary light list here", LightManager.get().lightsIn(OVERWORLD).size(),
                    "list here from the console should count the overworld's lights");
            check(out.contains(home) && !out.contains(away), "list here from the console shows the wrong lights: " + out);

            Vec3 at = light(away).getPosition();
            must(source, out, "luminary light setdimension " + away + " minecraft:overworld");
            check(OVERWORLD.equals(light(away).getDimension()), "setdimension left the light in " + dim(light(away)));
            check(near(light(away).getPosition(), at), "setdimension moved the light to " + light(away).getPosition() + " from " + at);
            out.clear();
            must(source, out, "luminary light setdimension " + away + " minecraft:overworld");
            check(out.contains("already in overworld"), "setdimension to the light's own dimension said: " + out);
            check(run(source, "luminary light setdimension " + away + " luminary_gametest:nowhere") != 1
                            && OVERWORLD.equals(light(away).getDimension()),
                    "setdimension took a dimension the server doesn't have");
        } finally {
            if (copy != null) run(source, "luminary light delete " + copy.getId());
            run(source, "luminary light delete " + home);
            run(source, "luminary light delete " + away);
            run(source, "luminary projector remove " + proj);
        }
        helper.succeed();
    }

    /**
     * lights.json and every export keep a light's dimension as its full id. A light saved with none, as
     * builds before this one saved every light, loads into the overworld, and so does one whose id
     * can't be read. One in a dimension this server doesn't have keeps it: info and list mark it, and
     * light tp has nowhere to go. The API makes, reads, finds, moves and duplicates lights in a
     * dimension.
     */
    public static void lightDimensionSaveRoundTrip(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        LuminaryLights api = api(helper);
        String nether = unique("gt_dimsave_nether"), elsewhere = unique("gt_dimsave_elsewhere");
        List<String> made = new ArrayList<>(List.of(nether, elsewhere));
        try {
            check(LuminaryLights.API_VERSION >= 3, "the API version is " + LuminaryLights.API_VERSION + ", not 3 or more");
            LuminaryLights.LightHandle handle = api.point().name(nether).at(5, 70, 5).dimension(NETHER).create();
            check(NETHER.equals(handle.dimension()) && NETHER.equals(light(nether).getDimension()),
                    "the builder's dimension was not kept: " + dim(light(nether)));

            JsonObject json = net.luminary.light.LightSerializer.serialize(light(nether));
            check(json.has("dimension") && "minecraft:the_nether".equals(json.get("dimension").getAsString()),
                    "a Nether light was saved with the dimension " + json.get("dimension"));
            check(NETHER.equals(net.luminary.light.LightSerializer.deserialize(json).getDimension()),
                    "a saved Nether light did not load into the Nether");
            json.remove("dimension");
            check(OVERWORLD.equals(net.luminary.light.LightSerializer.deserialize(json).getDimension()),
                    "a light saved with no dimension did not load into the overworld");
            json.addProperty("dimension", "Not a dimension!");
            check(OVERWORLD.equals(net.luminary.light.LightSerializer.deserialize(json).getDimension()),
                    "a light saved with an unreadable dimension did not load into the overworld");
            json.add("dimension", new JsonArray());
            check(OVERWORLD.equals(net.luminary.light.LightSerializer.deserialize(json).getDimension()),
                    "a light saved with a list for its dimension did not load into the overworld");
            for (com.google.gson.JsonPrimitive odd : List.of(new com.google.gson.JsonPrimitive(""), new com.google.gson.JsonPrimitive("  "),
                    new com.google.gson.JsonPrimitive("minecraft:"), new com.google.gson.JsonPrimitive(0), new com.google.gson.JsonPrimitive(true))) {
                json.add("dimension", odd);
                check(OVERWORLD.equals(net.luminary.light.LightSerializer.deserialize(json).getDimension()),
                        "a light saved with the dimension " + odd + " did not load into the overworld");
            }

            net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> other =
                    net.luminary.util.Dimensions.parse("luminary_gametest:elsewhere");
            check(other != null, "luminary_gametest:elsewhere did not read as a dimension id");
            api.point().name(elsewhere).at(0, 64, 0).dimension(other).create();
            json = net.luminary.light.LightSerializer.serialize(light(elsewhere));
            check("luminary_gametest:elsewhere".equals(json.get("dimension").getAsString()),
                    "a light in a dimension the server doesn't have was saved with " + json.get("dimension"));
            check(other.equals(net.luminary.light.LightSerializer.deserialize(json).getDimension()),
                    "a light in a dimension the server doesn't have lost it on loading");
            out.clear();
            must(source, out, "luminary light info " + elsewhere);
            check(out.contains("dim=luminary_gametest:elsewhere (not on this server)"), "light info said: " + out);
            out.clear();
            run(source, "luminary light list");
            check(out.contains("(not on this server)"), "light list does not mark a dimension the server doesn't have: " + out);
            out.clear();
            expect(source, out, "luminary light tp " + elsewhere, 0, "light tp went to a dimension the server doesn't have");
            check(out.contains("which this server doesn't have"), "light tp to a missing dimension said: " + out);

            check(api.lightsIn(NETHER).stream().anyMatch(h -> h.name().equals(nether))
                            && api.lightsIn(OVERWORLD).stream().noneMatch(h -> h.name().equals(nether)),
                    "lightsIn does not find the Nether light in the Nether alone");
            check(api.lightsIn(null).isEmpty(), "lightsIn(null) is not empty");
            LuminaryLights.LightHandle twin = handle.duplicate();
            made.add(twin.name());
            check(NETHER.equals(twin.dimension()), "duplicate made the copy in " + twin.dimension());
            handle.dimension(OVERWORLD);
            check(OVERWORLD.equals(light(nether).getDimension()) && near(light(nether).getPosition(), new Vec3(5, 70, 5)),
                    "dimension(OVERWORLD) left the light in " + dim(light(nether)) + " at " + light(nether).getPosition());
            try {
                api.point().dimension(null);
                check(false, "the builder took a null dimension");
            } catch (IllegalArgumentException expected) {
                // As the API says.
            }
            try {
                handle.dimension(null);
                check(false, "a handle took a null dimension");
            } catch (IllegalArgumentException expected) {
                // As the API says.
            }
        } finally {
            for (String name : made) run(source, "luminary light delete " + name);
        }
        helper.succeed();
    }

    /**
     * A client is sent the lights of its own dimension only: the list on hello, a new light and an
     * edit. A light moved out of the player's dimension is taken away from their client, and one moved
     * in is sent. What is sent can only be read back on Fabric (see {@link #clientWasAsked}); on
     * NeoForge the commands' results are still checked.
     */
    public static void lightDimensionSync(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        CommandSourceStack inNether = source.withLevel(netherLevel(helper));
        String here = unique("gt_dimsync_here"), there = unique("gt_dimsync_there"), later = unique("gt_dimsync_later");
        ServerPlayer player = joinMockPlayer(helper);
        try {
            check(OVERWORLD.equals(player.level().dimension()), "the mock player joined in " + player.level().dimension());
            must(inNether, out, "luminary light create " + there);
            must(source, out, "luminary light create " + here);
            UUID hereId = light(here).getId(), thereId = light(there).getId();

            int mark = payloadCount(player);
            hello(player);
            List<Object> sent = payloadsSince(player, mark);
            if (sent != null) {
                List<LuminaryLight> listed = listedLights(sent);
                check(listed.stream().anyMatch(l -> l.getId().equals(hereId)),
                        "the list sent on hello leaves out " + here + ", which is in the player's dimension");
                check(listed.stream().allMatch(l -> OVERWORLD.equals(l.getDimension())),
                        "the list sent on hello holds a light of another dimension");
            }

            mark = payloadCount(player);
            must(inNether, out, "luminary light create " + later);
            must(source, out, "luminary light setbrightness " + there + " 2");
            sent = payloadsSince(player, mark);
            if (sent != null) {
                check(!lightSent(sent, light(later).getId()) && !lightSent(sent, thereId),
                        "a player in the overworld was sent a new light or an edit of a light in the Nether");
            }

            mark = payloadCount(player);
            must(source, out, "luminary light setdimension " + there + " minecraft:overworld");
            sent = payloadsSince(player, mark);
            if (sent != null) check(lightSent(sent, thereId), "a light moved into the player's dimension was not sent");

            mark = payloadCount(player);
            must(source, out, "luminary light setdimension " + here + " minecraft:the_nether");
            sent = payloadsSince(player, mark);
            if (sent != null) {
                check(lightRemoved(sent, hereId) && !lightSent(sent, hereId),
                        "a light moved out of the player's dimension was not taken away from their client");
            }

            // The test the server's edit handlers use to refuse a client's edit of a light it should
            // not have.
            check(!LuminaryPackets.sees(player, light(here)) && LuminaryPackets.sees(player, light(there)),
                    "sees does not follow the lights' dimensions");
        } finally {
            leave(server, player);
            run(source, "luminary light delete " + here);
            run(source, "luminary light delete " + there);
            run(source, "luminary light delete " + later);
        }
        helper.succeed();
    }

    /**
     * A player who changes dimension is sent the new dimension's lights, once. LuminaryMod's server
     * tick calls resyncDimensions; the test calls it itself, as a game test runs inside a tick. light
     * tp crosses into the light's dimension and back. What is sent can only be read back on Fabric.
     */
    public static void lightDimensionResync(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        CommandSourceStack inNether = source.withLevel(netherLevel(helper));
        String here = unique("gt_dimresync_here"), there = unique("gt_dimresync_there");
        ServerPlayer player = joinMockPlayer(helper);
        String who = player.getStringUUID();
        try {
            must(inNether.withPosition(new Vec3(4.5, 70, 4.5)), out, "luminary light create " + there);
            must(source, out, "luminary light create " + here);
            UUID hereId = light(here).getId(), thereId = light(there).getId();
            hello(player);

            int mark = payloadCount(player);
            LuminaryPackets.resyncDimensions(server);
            List<Object> sent = payloadsSince(player, mark);
            if (sent != null) check(lightLists(sent) == 0, "a player who stayed in the overworld was sent the light list again");

            out.clear();
            expect(source, out, "luminary light tp " + there + " " + who, 1, "light tp to a light in the Nether");
            check(NETHER.equals(player.level().dimension()), "light tp left the player in " + player.level().dimension() + ": " + out);
            check(out.contains("in the_nether"), "light tp does not say the dimension: " + out);
            check(near(player.position(), new Vec3(4.5, 70, 4.5)), "light tp put the player at " + player.position());

            mark = payloadCount(player);
            LuminaryPackets.resyncDimensions(server);
            sent = payloadsSince(player, mark);
            if (sent != null) {
                List<LuminaryLight> listed = listedLights(sent);
                check(lightLists(sent) == 1, "the player was sent " + lightLists(sent) + " light lists on reaching the Nether, not 1");
                check(listed.stream().anyMatch(l -> l.getId().equals(thereId)) && listed.stream().noneMatch(l -> l.getId().equals(hereId)),
                        "the list sent in the Nether does not hold the Nether's lights alone");
            }
            mark = payloadCount(player);
            LuminaryPackets.resyncDimensions(server);
            sent = payloadsSince(player, mark);
            if (sent != null) check(lightLists(sent) == 0, "the Nether's light list was sent twice");

            expect(source, out, "luminary light tp " + here + " " + who, 1, "light tp back to a light in the overworld");
            check(OVERWORLD.equals(player.level().dimension()), "light tp back left the player in " + player.level().dimension());
            mark = payloadCount(player);
            LuminaryPackets.resyncDimensions(server);
            sent = payloadsSince(player, mark);
            if (sent != null) {
                List<LuminaryLight> listed = listedLights(sent);
                check(listed.stream().anyMatch(l -> l.getId().equals(hereId)) && listed.stream().noneMatch(l -> l.getId().equals(thereId)),
                        "the list sent back in the overworld does not hold the overworld's lights alone");
            }
        } finally {
            leave(server, player);
            run(source, "luminary light delete " + here);
            run(source, "luminary light delete " + there);
        }
        helper.succeed();
    }

    /**
     * An attached light goes wherever its entity goes. When the entity changes dimension the next tick
     * takes the light along; attached to an entity in another dimension, the light moves there at once
     * and sits on the entity. setdimension and the API leave an attached light with its entity. The
     * mock player is the entity, moved with light tp.
     */
    public static void attachedLightFollowsEntity(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        CommandSourceStack inNether = source.withLevel(netherLevel(helper));
        String rider = unique("gt_dimattach_rider"), late = unique("gt_dimattach_late");
        String gate = unique("gt_dimattach_gate"), home = unique("gt_dimattach_home");
        ServerPlayer player = joinMockPlayer(helper);
        String who = player.getStringUUID();
        try {
            must(source.withPosition(player.position().add(0, 2, 0)), out, "luminary light create " + rider);
            must(source, out, "luminary light attach " + rider + " " + who);
            check(OVERWORLD.equals(light(rider).getDimension()), "attaching to an entity in the same dimension moved the light");
            must(inNether.withPosition(new Vec3(8.5, 70, 8.5)), out, "luminary light create " + gate);
            must(source, out, "luminary light tp " + gate + " " + who);
            check(NETHER.equals(player.level().dimension()), "light tp did not take the player into the Nether: " + out);

            net.luminary.light.LightFalloffHandler.tick(server);
            check(NETHER.equals(light(rider).getDimension()), "the attached light stayed in " + dim(light(rider))
                    + " when its entity went to the Nether");
            check(near(light(rider).getPosition(), player.position().add(0, 2, 0)),
                    "the attached light is at " + light(rider).getPosition() + ", its entity at " + player.position());

            out.clear();
            expect(source, out, "luminary light setdimension " + rider + " minecraft:overworld", 0,
                    "setdimension moved a light attached to an entity");
            check(out.contains("Detach it first"), "setdimension on an attached light said: " + out);
            api(helper).light(rider).orElseThrow().dimension(OVERWORLD);
            check(NETHER.equals(light(rider).getDimension()), "the API moved an attached light away from its entity");

            must(source.withPosition(new Vec3(100, 64, 100)), out, "luminary light create " + late);
            out.clear();
            must(source, out, "luminary light attach " + late + " " + who);
            check(NETHER.equals(light(late).getDimension()) && near(light(late).getPosition(), player.position()),
                    "a light attached to an entity in the Nether is in " + dim(light(late)) + " at " + light(late).getPosition());
            check(out.contains("moved with it to the_nether"), "attach across dimensions does not say so: " + out);

            must(source, out, "luminary light create " + home);
            must(source, out, "luminary light tp " + home + " " + who);
            check(OVERWORLD.equals(player.level().dimension()), "light tp did not bring the player back: " + out);
            net.luminary.light.LightFalloffHandler.tick(server);
            check(OVERWORLD.equals(light(rider).getDimension()) && OVERWORLD.equals(light(late).getDimension()),
                    "the attached lights did not come back with their entity");
        } finally {
            leave(server, player);
            for (String name : List.of(rider, late, gate, home)) run(source, "luminary light delete " + name);
        }
        helper.succeed();
    }

    /**
     * Headlamp mode makes the offset turn with the entity, whichever way the mode is set: by command, by the
     * API, or before the light is attached. An offset fixed in the world is turned into the entity's own axes
     * on the spot, so the light stays where it is until the entity turns. attachoffset with world still holds
     * the offset still, and the fixed and relative modes leave that setting alone. The mock player is the
     * entity.
     */
    public static void headlampOffsetTurnsWithFacing(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String lamp = unique("gt_headlamp_cmd"), early = unique("gt_headlamp_early"), coded = unique("gt_headlamp_api");
        String gone = unique("gt_headlamp_gone"), onMob = unique("gt_headlamp_mob");
        net.minecraft.world.entity.Entity mob = null;
        ServerPlayer player = joinMockPlayer(helper);
        String who = player.getStringUUID();
        Vec3 north = new Vec3(0, 1.5, -2), west = new Vec3(-2, 1.5, 0), south = new Vec3(0, 1.5, 2);
        try {
            face(player, 180f);
            must(source.withPosition(player.position().add(north)), out, "luminary light create " + lamp);
            must(source, out, "luminary light attach " + lamp + " " + who);
            check(!light(lamp).isAttachLocalOffset(), "attach without a mode no longer keeps the offset fixed in the world");
            for (String mode : List.of("relative", "fixed")) {
                must(source, out, "luminary light attachmode " + lamp + " " + mode);
                check(!light(lamp).isAttachLocalOffset(), "attachmode " + mode + " made the offset turn with the entity");
            }
            must(source, out, "luminary light attachmode " + lamp + " headlamp");
            check(light(lamp).isAttachLocalOffset(), "attachmode headlamp left the offset fixed in the world");
            checkRidesAt(server, lamp, player, north, "the light jumped when headlamp was set");
            face(player, 90f);
            checkRidesAt(server, lamp, player, west, "facing west");
            face(player, 0f);
            checkRidesAt(server, lamp, player, south, "facing south");
            Vec3 stored = light(lamp).getAttachOffset();
            must(source, out, "luminary light attachmode " + lamp + " headlamp");
            check(stored.equals(light(lamp).getAttachOffset()), "headlamp set twice turned the offset twice");

            // A world offset asked for by hand holds, and setting the mode again takes it back.
            must(source, out, "luminary light attachoffset " + lamp + " 0 1.5 2 world");
            face(player, 90f);
            checkRidesAt(server, lamp, player, south, "with a world offset set by hand");
            check(light(lamp).getAttachRot() == LuminaryLight.AttachRot.HEADLAMP, "a world offset changed the mode");
            must(source, out, "luminary light attachmode " + lamp + " headlamp");
            checkRidesAt(server, lamp, player, south, "the light jumped when headlamp was set again");
            face(player, 180f);
            checkRidesAt(server, lamp, player, west, "turned a quarter after headlamp was set again");

            // The mode first, the entity after.
            must(source.withPosition(player.position().add(north)), out, "luminary light create " + early);
            must(source, out, "luminary light attachmode " + early + " headlamp");
            must(source, out, "luminary light attach " + early + " " + who);
            checkRidesAt(server, early, player, north, "attached in headlamp mode, the light jumped");
            face(player, 0f);
            checkRidesAt(server, early, player, south, "attached in headlamp mode, facing south");

            face(player, 180f);
            must(source.withPosition(player.position().add(north)), out, "luminary light create " + coded);
            LuminaryLights.LightHandle handle = api(helper).light(coded).orElseThrow();
            handle.attachTo(player.getUUID()).attachOffset(north, false).headlamp();
            check(handle.attachLocal(), "headlamp() left the offset fixed in the world");
            checkRidesAt(server, coded, player, north, "the light jumped at headlamp()");
            face(player, 90f);
            checkRidesAt(server, coded, player, west, "after headlamp(), facing west");
            handle.attachOffset(north, false);
            face(player, 0f);
            checkRidesAt(server, coded, player, north, "after headlamp(), with a world offset set");
            // Code can turn a player before their head has followed, which it does on their own tick.
            player.setYRot(90f);
            handle.headlamp();
            face(player, 90f);
            checkRidesAt(server, coded, player, north, "the light jumped at headlamp() in the tick the player was turned");

            // A mob looking round turns its head and not itself. The light goes by the head, as it is drawn.
//? if >=26.2 {
            /*mob = helper.spawn(net.minecraft.world.entity.EntityTypes.VILLAGER, new net.minecraft.core.BlockPos(1, 2, 1));
*///?} else {
            mob = helper.spawn(net.minecraft.world.entity.EntityType.VILLAGER, new net.minecraft.core.BlockPos(1, 2, 1));
//?}
            mob.setYRot(180f);
            mob.setYHeadRot(90f);
            must(source.withPosition(mob.position().add(north)), out, "luminary light create " + onMob);
            must(source, out, "luminary light attach " + onMob + " " + mob.getStringUUID());
            must(source, out, "luminary light attachmode " + onMob + " headlamp");
            checkRidesAt(server, onMob, mob, north, "on a mob looking to its side, the light jumped when headlamp was set");
            Vec3 drawn = net.luminary.light.LightFalloffHandler.attachWorldOffset(light(onMob), mob.getViewYRot(1f));
            check(drawn.distanceTo(north) < 0.002, "on a mob looking to its side, the light is drawn at " + drawn + ", not " + north);
            mob.setYHeadRot(0f);
            checkRidesAt(server, onMob, mob, west, "after the mob's head turned a quarter");

            // An entity that isn't loaded has no facing to go by: the mode is set and the offset is left as it was.
            must(source, out, "luminary light create " + gone);
            handle = api(helper).light(gone).orElseThrow();
            handle.attachTo(java.util.UUID.randomUUID()).attachOffset(north, false);
            out.clear();
            must(source, out, "luminary light attachmode " + gone + " headlamp");
            check(!handle.attachLocal() && near(handle.attachOffset(), north) && out.contains("isn't loaded"),
                    "headlamp on a light whose entity isn't loaded: offset " + handle.attachOffset() + ", local "
                            + handle.attachLocal() + ", said: " + out);
        } finally {
            leave(server, player);
            if (mob != null) mob.discard();
            for (String name : List.of(lamp, early, coded, gone, onMob)) run(source, "luminary light delete " + name);
        }
        helper.succeed();
    }

    /** Turns the mock player to this yaw: 0 faces south, 90 west, 180 north. */
    private static void face(ServerPlayer player, float yaw) {
        player.setYRot(yaw);
        player.setYHeadRot(yaw);   // the player's own tick does this
        player.setXRot(0f);
    }

    /** One tick of the rig, then the light has to be at the entity plus {@code offset}, to a millimetre or so. */
    private static void checkRidesAt(MinecraftServer server, String name, net.minecraft.world.entity.Entity rig, Vec3 offset, String when) {
        net.luminary.light.LightFalloffHandler.tick(server);
        Vec3 at = light(name).getPosition().subtract(rig.position());
        check(at.distanceTo(offset) < 0.002, when + ": the light is at " + at + " from its entity, not " + offset);
    }

    /**
     * export writes each light's dimension and import puts the light back there. A file from an older
     * build names none, and its lights come into the overworld.
     */
    public static void importKeepsDimension(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        CommandSourceStack inNether = source.withLevel(netherLevel(helper));
        String away = unique("gt_dimimport_away"), old = unique("gt_dimimport_old"), file = unique("gt_dimimport_file");
        Path exports = ImportExportManager.exportsDir(server);
        try {
            must(inNether, out, "luminary light create " + away);
            UUID id = light(away).getId();
            must(source, out, "luminary export " + file);
            JsonObject saved = null;
            for (JsonElement e : readJson(exports.resolve(file + ".json")).getAsJsonArray("lights")) {
                if (id.toString().equals(e.getAsJsonObject().get("id").getAsString())) saved = e.getAsJsonObject();
            }
            check(saved != null, "the export does not hold " + away);
            check(saved.has("dimension") && "minecraft:the_nether".equals(saved.get("dimension").getAsString()),
                    "the export gives " + away + " the dimension " + saved.get("dimension"));

            must(source, out, "luminary light setdimension " + away + " minecraft:overworld");
            must(source, out, "luminary import " + file);
            check(NETHER.equals(light(away).getDimension()), "import left the light in " + dim(light(away)));

            JsonObject older = net.luminary.light.LightSerializer.serialize(new LuminaryLight(UUID.randomUUID(), old, new Vec3(1, 65, 1)));
            older.remove("dimension");
            JsonObject export = new JsonObject();
            JsonArray lights = new JsonArray();
            lights.add(older);
            export.add("lights", lights);
            ImportExportManager.ImportResult result = ImportExportManager.importFromString(server,
                    java.util.Base64.getEncoder().encodeToString(export.toString().getBytes(StandardCharsets.UTF_8)));
            check(result.success() && result.lights() == 1, "the import of an older file failed: " + result);
            check(OVERWORLD.equals(light(old).getDimension()), "a light from an older file came into " + dim(light(old)));
        } finally {
            deleteQuietly(exports.resolve(file + ".json"));
            run(source, "luminary light delete " + away);
            run(source, "luminary light delete " + old);
        }
        helper.succeed();
    }

    /**
     * A scene template keeps each light's dimension, in the light and in its stored look, and scene
     * import makes the new lights there. A template from an older build names none, and its lights
     * come into the overworld. Applying a scene's look leaves a light's dimension as it is.
     */
    public static void sceneTemplateKeepsDimension(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        CommandSourceStack inNether = source.withLevel(netherLevel(helper));
        String away = unique("gt_dimtpl_away"), scene = unique("gt_dimtpl_scene");
        String copy = unique("gt_dimtpl_copy"), older = unique("gt_dimtpl_older");
        String file = unique("gt_dimtpl_file"), olderFile = unique("gt_dimtpl_olderfile");
        Path exports = ImportExportManager.exportsDir(server);
        Path template = exports.resolve(file + ".lscene.json"), olderTemplate = exports.resolve(olderFile + ".lscene.json");
        try {
            must(inNether, out, "luminary light create " + away);
            must(source, out, "luminary scene create " + scene);
            must(source, out, "luminary scene addlight " + scene + " " + away);
            check(NETHER.equals(scene(scene).getLook(light(away).getId()).getDimension()),
                    "the scene's stored look does not keep the light's dimension");
            must(source, out, "luminary light setdimension " + away + " minecraft:overworld");
            must(source, out, "luminary scene activate " + scene);
            check(OVERWORLD.equals(light(away).getDimension()), "applying the scene's look moved the light to " + dim(light(away)));
            run(source, "luminary scene deactivate " + scene);
            must(source, out, "luminary light setdimension " + away + " minecraft:the_nether");

            must(source, out, "luminary scene export " + scene + " " + file);
            must(source, out, "luminary scene import " + file + " " + copy);
            List<LuminaryLight> made = lightsOf(copy);
            check(made.size() == 1 && NETHER.equals(made.get(0).getDimension()),
                    "the template's light came in as " + made.size() + " lights in " + (made.isEmpty() ? "none" : dim(made.get(0))));
            LuminaryLight look = scene(copy).getLook(made.get(0).getId());
            check(look != null && NETHER.equals(look.getDimension()), "the imported scene's look lost the Nether");

            JsonObject root = readJson(template);
            for (JsonElement e : root.getAsJsonArray("lights")) e.getAsJsonObject().remove("dimension");
            if (root.has("looks")) {
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("looks").entrySet()) {
                    if (e.getValue().isJsonObject()) e.getValue().getAsJsonObject().remove("dimension");
                }
            }
            try {
                Files.writeString(olderTemplate, root.toString());
            } catch (IOException e) {
                throw new IllegalStateException("could not write " + olderTemplate, e);
            }
            must(source, out, "luminary scene import " + olderFile + " " + older);
            made = lightsOf(older);
            check(made.size() == 1 && OVERWORLD.equals(made.get(0).getDimension()),
                    "a light from an older template came in as " + made.size() + " lights in " + (made.isEmpty() ? "none" : dim(made.get(0))));
        } finally {
            for (String s : List.of(copy, older)) {
                if (SceneManager.get().findByName(s).isPresent()) {
                    for (LuminaryLight l : lightsOf(s)) run(source, "luminary light delete " + l.getId());
                    run(source, "luminary scene delete " + s);
                }
            }
            run(source, "luminary scene delete " + scene);
            run(source, "luminary light delete " + away);
            deleteQuietly(template);
            deleteQuietly(olderTemplate);
        }
        helper.succeed();
    }

    /** The test server's Nether, which the flat preset it uses makes along with the End, or the test fails. */
    static net.minecraft.server.level.ServerLevel netherLevel(GameTestHelper helper) {
        net.minecraft.server.level.ServerLevel level = helper.getLevel().getServer().getLevel(NETHER);
        check(level != null, "the test server has no Nether");
        return level;
    }

    /** The light's dimension as its full id, for failure messages. */
    static String dim(LuminaryLight light) {
        return net.luminary.util.Dimensions.id(light.getDimension());
    }

    /** The lights of the scene with this name. */
    static List<LuminaryLight> lightsOf(String sceneName) {
        List<LuminaryLight> out = new ArrayList<>();
        for (UUID id : scene(sceneName).getLightIds()) LightManager.get().getLight(id).ifPresent(out::add);
        return out;
    }

    static JsonObject readJson(Path file) {
        try {
            return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("could not read " + file, e);
        }
    }

    /** How many payloads the mock player has been sent so far; 0 on NeoForge, see {@link #payloadsSent}. */
    static int payloadCount(ServerPlayer player) {
        List<Object> all = payloadsSent(player);
        return all == null ? 0 : all.size();
    }

    /** The payloads sent to the mock player after the first {@code mark}, or null on NeoForge. */
    static List<Object> payloadsSince(ServerPlayer player, int mark) {
        List<Object> all = payloadsSent(player);
        return all == null ? null : new ArrayList<>(all.subList(Math.min(mark, all.size()), all.size()));
    }

    /** Every light in the light lists among {@code sent}, and in the updates that follow a list too big
     *  for one payload. */
    static List<LuminaryLight> listedLights(List<Object> sent) {
        List<LuminaryLight> out = new ArrayList<>();
        for (Object p : sent) {
            if (p instanceof net.luminary.network.packets.SyncLightsS2CPacket s) out.addAll(s.lights());
            else if (p instanceof net.luminary.network.packets.UpdateLightS2CPacket u) out.add(u.light());
        }
        return out;
    }

    /** How many light lists are among {@code sent}. */
    static int lightLists(List<Object> sent) {
        int n = 0;
        for (Object p : sent) if (p instanceof net.luminary.network.packets.SyncLightsS2CPacket) n++;
        return n;
    }

    /** True when {@code sent} adds or updates the light {@code id}. */
    static boolean lightSent(List<Object> sent, UUID id) {
        for (Object p : sent) {
            if (p instanceof net.luminary.network.packets.AddLightS2CPacket a && a.light().getId().equals(id)) return true;
            if (p instanceof net.luminary.network.packets.UpdateLightS2CPacket u && u.light().getId().equals(id)) return true;
            if (p instanceof net.luminary.network.packets.SyncLightsS2CPacket s
                    && s.lights().stream().anyMatch(l -> l.getId().equals(id))) return true;
        }
        return false;
    }

    /** True when {@code sent} tells the client to drop the light {@code id}. */
    static boolean lightRemoved(List<Object> sent, UUID id) {
        for (Object p : sent) {
            if (p instanceof net.luminary.network.packets.RemoveLightS2CPacket r && r.id().equals(id)) return true;
        }
        return false;
    }

    // ---- commands for the editor's controls

    /**
     * light remove is light delete under another word, and the light goes to the trash as with delete.
     * setposition here moves a light to where the command runs from and into that dimension, and refuses
     * a locked light and a camera-relative light with no player to place it from. addnote adds a line at
     * the end of the notes, on a locked light too, and refuses notes grown past what a light carries.
     */
    public static void lightRemovePositionHereAndAddNote(GameTestHelper helper) {
        Feedback out = new Feedback();
        CommandSourceStack source = console(helper, out);
        String a = unique("gt_remove"), b = unique("gt_here");
        try {
            must(source, out, "luminary light create " + a);
            UUID id = light(a).getId();
            must(source, out, "luminary light remove " + a);
            check(LightManager.get().getLight(id).isEmpty(), "light remove left the light");
            check(LightManager.get().getDeleted().stream().anyMatch(d -> d.id().equals(id)),
                    "the removed light is not in the trash, so it can't be restored");
            expect(source, out, "luminary light remove " + unique("gt_no_such_light"), 0,
                    "remove found a light that isn't there");

            must(source, out, "luminary light create " + b);
            Vec3 spot = new Vec3(10.5, 70, -3.25);
            must(source.withPosition(spot), out, "luminary light setposition " + b + " here");
            check(light(b).getPosition().equals(spot), "setposition here put the light at " + light(b).getPosition());
            check(OVERWORLD.equals(light(b).getDimension()), "setposition here from the overworld put it in " + dim(light(b)));
            Vec3 there = new Vec3(1, 40, 2);
            out.clear();
            must(source.withLevel(netherLevel(helper)).withPosition(there), out, "luminary light setposition " + b + " here");
            check(light(b).getPosition().equals(there) && NETHER.equals(light(b).getDimension()),
                    "setposition here from the Nether left the light at " + light(b).getPosition() + " in " + dim(light(b)));
            check(out.contains("in the_nether"), "setposition here does not say the dimension: " + out);

            must(source, out, "luminary light setcamerarelative " + b + " true");
            expect(source, out, "luminary light setposition " + b + " here", 0,
                    "a camera-relative light was placed with no player to place it from");
            must(source, out, "luminary light setcamerarelative " + b + " false");

            must(source, out, "luminary light lock " + b);
            expect(source.withPosition(spot), out, "luminary light setposition " + b + " here", 0, "a locked light was moved");
            check(light(b).getPosition().equals(there), "a locked light moved to " + light(b).getPosition());

            must(source, out, "luminary light addnote " + b + " first line");
            must(source, out, "luminary light addnote " + b + " second line");
            check("first line\nsecond line".equals(light(b).getNotes()), "addnote made the notes '" + light(b).getNotes() + "'");
            light(b).setNotes("n".repeat(LuminaryProtocol.MAX_TEXT));
            expect(source, out, "luminary light addnote " + b + " one more", 0,
                    "addnote let the notes grow past what a light carries");
        } finally {
            run(source, "luminary light unlock " + b);
            run(source, "luminary light delete " + b);
        }
        helper.succeed();
    }

    /**
     * The commands for the editor's own controls reach a matched client and read its report: editor
     * isopen, timeline isopen, editor layout, editor select (bare, a light, add, all and none, and a
     * light in another dimension refused), gizmo cycle, gobodesigner clear and fill, mouse and
     * shadowslots. setposition here puts a camera-relative light where the command runs from, kept as
     * the offset from the eyes of the player running it.
     */
    public static void editorControlCommands(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = joinMockPlayer(helper);
        Feedback out = new Feedback();
        CommandSourceStack console = console(helper, out);
        String a = unique("gt_select"), away = unique("gt_select_away");
        try {
            hello(player);
            Map<String, String> settings = new LinkedHashMap<>();
            settings.put("shadowquality", "fancy");
            settings.put("layout", "vertical");
            settings.put("visualiser", "off");
            settings.put("editor", "closed");
            settings.put("timeline", "open");
            settings.put("gizmo", "translate");
            settings.put("selected", "");
            settings.put("ticked", "0");
            settings.put("mouse", "locked");
            settings.put("pointslots", "1/4/2");
            settings.put("spotslots", "0/8/0");
            settings.put("slotleftout", "");
            report(player, settings);
            CommandSourceStack source = op(player.createCommandSourceStack()).withSource(out);

            expect(source, out, "luminary editor isopen", 0, "a closed editor read as open");
            expect(source, out, "luminary timeline isopen", 1, "an open timeline read as closed");
            expect(source, out, "luminary editor layout", 0, "the vertical layout should return 0");
            must(source, out, "luminary editor layout horizontal");
            check(clientWasAsked(player, "editor", "layout:horizontal"), "the client was not asked for the horizontal layout");
            expect(source, out, "luminary editor layout", 1, "the horizontal layout should return 1 once set");

            must(source, out, "luminary light create " + a);
            must(console.withLevel(netherLevel(helper)), out, "luminary light create " + away);
            String id = light(a).getId().toString();
            expect(source, out, "luminary editor select", 0, "a selection was read when none was reported");
            must(source, out, "luminary editor select " + a);
            check(clientWasAsked(player, "editor", "select:" + id), "the client was not asked to select the light");
            out.clear();
            expect(source, out, "luminary editor select", 1, "the selected light was not read back");
            check(out.contains(a), "editor select does not name the selected light: " + out);
            must(source, out, "luminary editor select add " + a);
            check(clientWasAsked(player, "editor", "selectadd:" + id), "the client was not asked to tick the light");
            must(source, out, "luminary editor select all");
            check(clientWasAsked(player, "editor", "selectall"), "the client was not asked to tick every light");
            must(source, out, "luminary editor select none");
            check(clientWasAsked(player, "editor", "selectnone"), "the client was not asked to clear the selection");
            expect(source, out, "luminary editor select", 0, "a selection was read after select none");
            expect(source, out, "luminary editor select " + away, 0, "a light in another dimension was selected");

            // Rotate is in the cycle with the visualiser off; a selected point light skips it.
            must(source, out, "luminary gizmo cycle");
            check(clientWasAsked(player, "gizmo", "cycle"), "the client was not asked to cycle the gizmo");
            expect(source, out, "luminary gizmo", 1, "translate should cycle to rotate with the visualiser off");
            must(source, out, "luminary light settype " + a + " point");
            settings.put("visualiser", "on");
            settings.put("selected", id);
            settings.put("gizmo", "translate");
            report(player, settings);
            must(source, out, "luminary gizmo cycle");
            expect(source, out, "luminary gizmo", 2, "a point light's gizmo should cycle from translate to scale");

            must(source, out, "luminary gobodesigner clear");
            check(clientWasAsked(player, "gobodesigner", "clear"), "the client was not asked to clear the canvas");
            must(source, out, "luminary gobodesigner fill #FF8800");
            check(clientWasAsked(player, "gobodesigner", "fill:FF8800"), "the client was not asked to fill with #FF8800");
            must(source, out, "luminary gobodesigner fill 0 0 255");
            check(clientWasAsked(player, "gobodesigner", "fill:0000FF"), "a colour as three numbers was not sent as 0000FF");
            expect(source, out, "luminary gobodesigner fill shiny", 0, "a colour that isn't one was taken");

            expect(source, out, "luminary mouse", 0, "a locked mouse read as free");
            for (String how : List.of("free", "lock", "toggle")) {
                must(source, out, "luminary mouse " + how);
                check(clientWasAsked(player, "mouse", how), "the client was not sent mouse " + how);
            }

            out.clear();
            expect(source, out, "luminary shadowslots", 2, "shadowslots should return how many lights got no slot");
            check(out.contains("1 of 4 in use"), "shadowslots does not give the point lights' slots: " + out);

            // A camera-relative light set here keeps the offset from the player's eyes.
            must(source, out, "luminary light setcamerarelative " + a + " true");
            Vec3 spot = player.getEyePosition().add(2, 1, -3);
            must(source.withPosition(spot), out, "luminary light setposition " + a + " here");
            Vec3 offset = light(a).getPosition();
            check(offset.distanceTo(new Vec3(2, 1, -3)) < 1e-6, "a camera-relative light set here got the offset " + offset);
        } finally {
            run(console, "luminary light delete " + a);
            run(console, "luminary light delete " + away);
            leave(server, player);
        }
        helper.succeed();
    }

    // ---- helpers

    /** What {@link #run} returns when the command did not parse, which is also how a missing permission shows. */
    static final int REFUSED = -1;

    private static final AtomicInteger NAMES = new AtomicInteger();

    /** A light name or tag key no other test uses. */
    static String unique(String base) {
        return base + "_" + NAMES.incrementAndGet();
    }

    /** A name one character over what LightNames allows, made only of characters it allows, so a command
     *  reads it as a word and the command's own check has to refuse it. */
    static String tooLongName() {
        return "n".repeat(LightNames.MAX_LENGTH + 1);
    }

    /** Fails the test with {@code message} unless {@code ok}. An exception fails a game test on every
     *  version, unlike the helper's assert methods, whose message type changed in 1.21.5 and again in
     *  1.21.11. */
    static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    /** Runs {@code command} (no slash) and returns its result, or {@link #REFUSED} when it does not parse. */
    static int run(CommandSourceStack source, String command) {
//? if >=26.4 {
        /*try {
            net.minecraft.commands.ParseBox.Result parsed = source.getServer().getCommands().parseBox().parse(command, net.minecraft.commands.ParseContext.of(source));
            com.mojang.brigadier.context.ContextChain<CommandSourceStack> chain = parsed.unpack();
            int[] result = { 0 };
            CommandSourceStack tracked = source.withCallback((ok, val) -> result[0] = val);
            net.minecraft.commands.Commands.executeCommandInContext(tracked, ec ->
                    net.minecraft.commands.execution.ExecutionContext.queueInitialCommandExecution(
                            ec, command, chain, tracked, (ok, val) -> result[0] = val));
            return result[0];
        } catch (CommandSyntaxException e) {
            return REFUSED;
        }
*///?} else {
        try {
            return source.getServer().getCommands().getDispatcher().execute(command, source);
        } catch (CommandSyntaxException e) {
            return REFUSED;
        }
//?}
    }

    /** Runs a step the test needs and fails the test unless it returns 1. */
    static void must(CommandSourceStack source, Feedback out, String command) {
        int result = run(source, command);
        check(result == 1, "'" + command + "' returned " + result + ": " + out);
    }

    /** Runs {@code command} and fails the test, saying what it returned and what it said, unless it
     *  returns {@code expected}. */
    static void expect(CommandSourceStack source, Feedback out, String command, int expected, String why) {
        int result = run(source, command);
        check(result == expected, why + ": '" + command + "' returned " + result + ", not " + expected + ". It said: " + out);
    }

    /** True when {@code command} parses to the end for {@code source} and ends on a node that runs. Nothing
     *  is run. */
    static boolean parses(CommandSourceStack source, String command) {
//? if >=26.4 {
        /*try {
            return source.getServer().getCommands().parseBox().parse(command, net.minecraft.commands.ParseContext.of(source)).unpack() != null;
        } catch (CommandSyntaxException e) {
            return false;
        }
*///?} else {
        ParseResults<CommandSourceStack> parse = source.getServer().getCommands().getDispatcher().parse(command, source);
        return !parse.getReader().canRead() && parse.getExceptions().isEmpty() && parse.getContext().getCommand() != null;
//?}
    }

    /** The server's own command source (permission 4) at world spawn, telling {@code out} what it hears. */
    static CommandSourceStack console(GameTestHelper helper, Feedback out) {
        return helper.getLevel().getServer().createCommandSourceStack().withSource(out);
    }

    /** {@code source} with permission level 2, as the /luminary tree needs. */
    static CommandSourceStack op(CommandSourceStack source) {
//? if <1.21.11 {
        return source.withPermission(2);
//?} else {

        /*return source.withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.GAMEMASTER);
*///?}
    }

    /** {@code source} with no permissions. */
    static CommandSourceStack notOp(CommandSourceStack source) {
//? if <1.21.11 {
        return source.withPermission(0);
//?} else {

        /*return source.withPermission(net.minecraft.server.permissions.PermissionSet.NO_PERMISSIONS);
*///?}
    }

    /** Luminary's public API for this server. */
    static LuminaryLights api(GameTestHelper helper) {
        LuminaryLights api = LuminaryLights.get(helper.getLevel().getServer());
        check(api != null, "the API is not available: Luminary's server start hook did not run");
        return api;
    }

    /** The mock player's client says hello with this build's protocol, as a real one does on joining, so the
     *  server treats it as matched. Goes through the handler LuminaryPackets registered for the hello. */
    static void hello(ServerPlayer player) {
        handle(HelloC2SPacket.ID, new HelloC2SPacket(), player);
        check(LuminaryPackets.isMatched(player), "the hello did not match");
    }

    /** The mock player's client reports its own settings, as a real one does after the hello. */
    static void report(ServerPlayer player, Map<String, String> settings) {
        handle(ClientSettingsC2SPacket.ID, new ClientSettingsC2SPacket(settings), player);
        check(LuminaryPackets.clientSettings(player) != null, "the settings report was not taken");
    }

    @SuppressWarnings("unchecked")
    private static <T extends net.minecraft.network.protocol.common.custom.CustomPacketPayload> void handle(
            net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<T> id, T packet, ServerPlayer player) {
        for (LuminaryPackets.C2SEntry<?> entry : LuminaryPackets.C2S) {
            if (entry.id().equals(id)) {
                ((LuminaryPackets.ServerHandler<T>) entry.handler()).handle(packet, player);
                return;
            }
        }
        throw new IllegalStateException("no handler registered for " + id);
    }

    /** A mock player placed in the player list on a connection of its own (an EmbeddedChannel), which the
     *  hello and the client actions need. Marked for removal on every target, still there in 26.3; the
     *  makeMockServerPlayer(GameType) that 26.2 added makes a player with no connection, which can't be
     *  matched. Should it go, the body becomes vanilla's: CommonListenerCookie.createInitial, a ServerPlayer,
     *  a Connection(PacketFlow.SERVERBOUND) inside a new EmbeddedChannel, and PlayerList.placeNewPlayer.
     *
     *  <p>From 1.21.6 to 1.21.8 the join runs as a server task. There placeNewPlayer waits in
     *  ServerLevel.waitForChunkAndEntities until the entities of the 3 by 3 chunks round the player are
     *  loaded. While it waits the server only polls the chunk source when the tick still has time, or when
     *  it is running a task. A game test runs in the tick itself, so once the tests starting in that tick
     *  have used up its 50 ms, a join run straight from the test never gets the chunk updates that ask
     *  for those entities, and the test server hangs there for good. Queued with schedule and run from
     *  managedBlock, the join is a task, so the chunk source is polled and the wait ends. (execute or
     *  submitAsync would run it on the spot, as the server thread is not running a task.) */
    @SuppressWarnings("removal")
    static ServerPlayer joinMockPlayer(GameTestHelper helper) {
//? if >=1.21.6 && <1.21.9 {
        /*MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer[] player = new ServerPlayer[1];
        RuntimeException[] failed = new RuntimeException[1];
        boolean[] done = new boolean[1];
        server.schedule(server.wrapRunnable(() -> {
            try {
                player[0] = helper.makeMockServerPlayerInLevel();
            } catch (RuntimeException e) {
                failed[0] = e;
            } finally {
                done[0] = true;
            }
        }));
        server.managedBlock(() -> done[0]);
        if (failed[0] != null) throw failed[0];
        return player[0];
*///?} else {
        return helper.makeMockServerPlayerInLevel();
//?}
    }

    /** Takes a mock player out of the player list, so later tests and the light syncs don't see it. */
    static void leave(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().remove(player);
    }

    static String tag(String light, String key) {
        Optional<LuminaryLight> l = LightManager.get().getLightByName(light);
        return l.map(x -> x.getTag(key)).orElse(null);
    }

    static int tags(String light) {
        return LightManager.get().getLightByName(light).map(x -> x.getTags().size()).orElse(-1);
    }

    /** The light with this name, or the test fails. */
    static LuminaryLight light(String name) {
        return LightManager.get().getLightByName(name)
                .orElseThrow(() -> new IllegalStateException("there is no light named " + name));
    }

    /** The scene with this name, or the test fails. */
    static LuminaryScene scene(String name) {
        return SceneManager.get().findByName(name)
                .orElseThrow(() -> new IllegalStateException("there is no scene named " + name));
    }

    static LuminaryScene sceneById(UUID id) {
        return SceneManager.get().findById(id)
                .orElseThrow(() -> new IllegalStateException("the scene " + id + " is gone"));
    }

    /** The palette with this name, or the test fails. */
    static ColourPalette palette(String name) {
        return PaletteManager.get().find(name)
                .orElseThrow(() -> new IllegalStateException("there is no palette named " + name));
    }

    static List<String> entryNames(ColourPalette palette) {
        List<String> names = new ArrayList<>();
        for (ColourPalette.Entry e : palette.getEntries()) names.add(e.getName());
        return names;
    }

    static boolean near(float a, float b) {
        return Math.abs(a - b) < 1e-4f;
    }

    static boolean near(Vec3 a, Vec3 b) {
        return a != null && b != null && a.distanceToSqr(b) < 1e-8;
    }

    static boolean sameColour(LuminaryLight light, float r, float g, float b) {
        return near(light.getR(), r) && near(light.getG(), g) && near(light.getB(), b);
    }

    static String colour(LuminaryLight light) {
        return light.getR() + ", " + light.getG() + ", " + light.getB();
    }

    /** How many files sit directly in {@code dir}; 0 when it doesn't exist. */
    static int filesIn(Path dir) {
        if (!Files.isDirectory(dir)) return 0;
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            return (int) files.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            throw new IllegalStateException("could not list " + dir, e);
        }
    }

    static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Clean-up only: the test has already passed or failed.
        }
    }

    /** True when {@code player}'s client was sent the client action {@code action} with {@code value}. Fabric
     *  hands a mock player's payloads to its connection's EmbeddedChannel, unencoded, where they can be read
     *  back. NeoForge sends nothing to a connection that never agreed its channels (LuminaryPackets.sendRaw
     *  checks hasChannel), so there the send can't be seen and this is true; the command's result and reply
     *  are still checked. */
    static boolean clientWasAsked(ServerPlayer player, String action, String value) {
//? if fabric {
        for (Object sent : outbound(player)) {
            if (sent instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket packet
                    && packet.payload() instanceof ClientActionS2CPacket a
                    && a.action().equals(action) && a.value().equals(value)) {
                return true;
            }
        }
        return false;
//?} else {
        /*return true;
*///?}
    }

    /** Every payload sent to the mock player's connection so far, oldest first. Null on NeoForge, where
     *  the sends can't be seen, as {@link #clientWasAsked} says. */
    static List<Object> payloadsSent(ServerPlayer player) {
//? if fabric {
        List<Object> payloads = new ArrayList<>();
        for (Object sent : outbound(player)) {
            if (sent instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket packet) {
                payloads.add(packet.payload());
            }
        }
        return payloads;
//?} else {
        /*return null;
*///?}
    }

//? if fabric {
    /** Everything sent to the mock player's connection so far. The connection and its channel are private,
     *  so they are found by type, which holds on every version. */
    private static java.util.Collection<Object> outbound(ServerPlayer player) {
        try {
            Object connection = null;
            for (Class<?> c = player.connection.getClass(); c != null && connection == null; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType() == net.minecraft.network.Connection.class) {
                        f.setAccessible(true);
                        connection = f.get(player.connection);
                        break;
                    }
                }
            }
            for (java.lang.reflect.Field f : net.minecraft.network.Connection.class.getDeclaredFields()) {
                if (f.getType() == io.netty.channel.Channel.class) {
                    f.setAccessible(true);
                    io.netty.channel.embedded.EmbeddedChannel channel = (io.netty.channel.embedded.EmbeddedChannel) f.get(connection);
                    channel.flushOutbound();
                    return new ArrayList<>(channel.outboundMessages());
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not read the mock player's connection", e);
        }
        throw new IllegalStateException("the mock player's connection has no channel");
    }
//?}

    /** {@code text} with each control character written as an escape, so a failure message shows it. */
    static String visible(String text) {
        if (text == null) return "null";
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c < ' ') out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else out.append(c);
        }
        return out.toString();
    }

    /** A new empty folder in the game folder for one test's files. The test deletes it in its finally. */
    static Path tempFolder(String name) {
        try {
            return Files.createTempDirectory(Env.gameDir(), "luminary_gametest_" + name + "_");
        } catch (IOException e) {
            throw new IllegalStateException("could not make a folder for " + name, e);
        }
    }

    /** Deletes a folder and everything in it, quietly, as clean-up only. */
    static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> all = new ArrayList<>(walk.toList());
            Collections.reverse(all);   // a folder comes before what it holds, so it goes after it
            for (Path p : all) deleteQuietly(p);
        } catch (IOException ignored) {
            // Clean-up only: the test has already passed or failed.
        }
    }

    /** Copies a folder and everything in it to {@code to}, which must not exist yet. */
    static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : walk.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target);
            }
        }
    }

    /** Zips a pack folder's files into {@code zip}, the pack root at the top, as packs are downloaded. */
    static Path zip(Path folder, Path zip) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip)); Stream<Path> walk = Files.walk(folder)) {
            for (Path p : walk.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry(folder.relativize(p).toString().replace('\\', '/')));
                Files.copy(p, out);
                out.closeEntry();
            }
        }
        return zip;
    }

    /** The folders and zips in {@code dir} that aren't a "+ Luminary" pack, in name order, as the patcher
     *  lists the downloads in the shaderpacks folder. */
    static List<Path> downloadsIn(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> Files.isDirectory(p) || p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                    .filter(p -> !p.getFileName().toString().contains(" + Luminary"))
                    .sorted()
                    .toList();
        }
    }

    /** The made-up pack's folder name. */
    static final String TEST_PACK_NAME = "GameTestPack";

    /** The made-up pack's release, for tests that need only one: two hunks in shaders/final.fsh and one added file whose text the
     *  patch carries, so nothing is read from the jar. */
    static ShaderPackPatcher.Manifest testRelease() {
        return new ShaderPackPatcher.Manifest("gametest_1", "Game Test Pack 1", List.of(),
                List.of(new ShaderPackPatcher.NewFile("shaders/lib/luminary_gametest.glsl", null,
                        "// Luminary game test\nvoid luminary_gametest() {}\n")),
                List.of(new ShaderPackPatcher.Hunk("shaders/final.fsh", List.of("uniform float frameTime;"),
                                List.of("uniform float frameTime;", "#include \"/lib/luminary_gametest.glsl\"")),
                        new ShaderPackPatcher.Hunk("shaders/final.fsh", List.of("void main() {", "}"),
                                List.of("void main() {", "    luminary_gametest();", "}"))),
                "test");
    }

    /** The made-up pack's patch list entry, recognised by a marker in shaders/final.fsh. */
    static PatchCatalog.Pack testPack(ShaderPackPatcher.Manifest... releases) {
        return new PatchCatalog.Pack("luminary-gametest", "Game Test Pack", "",
                List.of(new PatchCatalog.Marker("shaders/final.fsh", "LUMINARY GAME TEST PACK")), List.of(),
                List.of("shaders/lib/luminary_gametest.glsl"), List.of(releases));
    }

    /** Writes the clean made-up pack to {@code folder}: a shaders folder with the one file the patch edits. */
    static Path writeTestPack(Path folder) throws IOException {
        Files.createDirectories(folder.resolve("shaders"));
        Files.writeString(folder.resolve("shaders/final.fsh"),
                "// LUMINARY GAME TEST PACK\nuniform float frameTime;\nvoid main() {\n}\n");
        return folder;
    }

    /** The file of the made-up releases' required lines, which no hunk edits. */
    static final String RELEASE_FILE = "shaders/lib/release.glsl";

    /** Three releases of the made-up pack, newest first, with {@link #testRelease}'s hunks and added file and
     *  one required line each. */
    static List<ShaderPackPatcher.Manifest> sharedReleases() {
        ShaderPackPatcher.Manifest base = testRelease();
        List<ShaderPackPatcher.Manifest> out = new ArrayList<>();
        for (int n = 3; n >= 1; n--) {
            out.add(new ShaderPackPatcher.Manifest("gametest_" + n, "Game Test Pack " + n,
                    List.of(new ShaderPackPatcher.Required(RELEASE_FILE, "// release line " + n)), base.newFiles(), base.hunks(), "test"));
        }
        return out;
    }

    /** Writes a clean copy of one of {@link #sharedReleases}. Release 3 has release 2's line as well as its
     *  own, as a newer release keeps most of what the one before it had. */
    static Path writeSharedPack(Path folder, ShaderPackPatcher.Manifest release) throws IOException {
        writeTestPack(folder);
        Files.createDirectories(folder.resolve("shaders/lib"));
        String own = release.requires().get(0).text() + "\n";
        Files.writeString(folder.resolve(RELEASE_FILE), release.id().equals("gametest_3") ? own + "// release line 2\n" : own);
        return folder;
    }

    static String releaseName(ShaderPackPatcher.Manifest release) {
        return release == null ? "no release" : release.name();
    }

    /** A Photon manifest the jar carries, by id, read through a Luminary class's loader: on the test server
     *  the main resources are on the class path. */
    static JsonObject photonManifest(String id) {
        String path = "assets/luminary/photon_patch/" + id + ".json";
        try (InputStream in = ShaderPackPatcher.class.getClassLoader().getResourceAsStream(path)) {
            check(in != null, "the jar has no " + path);
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("could not read " + path, e);
        }
    }

    /** The replace text of each of a manifest's hunks on {@code file}, its lines joined with "\n" as the
     *  patcher joins them. */
    static List<String> replaces(JsonObject manifest, String file) {
        List<String> out = new ArrayList<>();
        for (JsonElement h : manifest.getAsJsonArray("hunks")) {
            JsonObject hunk = h.getAsJsonObject();
            if (!file.equals(hunk.get("file").getAsString())) continue;
            List<String> lines = new ArrayList<>();
            for (JsonElement line : hunk.getAsJsonArray("replace")) lines.add(line.getAsString());
            out.add(String.join("\n", lines));
        }
        return out;
    }

    /** A light casting shadows for the slot tests, at full brightness and surface light, registered nowhere. */
    static LuminaryLight caster(String name, LuminaryLight.Type type, LuminaryLight.ShadowMode mode) {
        LuminaryLight light = new LuminaryLight(UUID.randomUUID(), name, new Vec3(0, 64, 0));
        light.setType(type);
        light.setShadowMode(mode);
        light.setBrightness(1f);
        light.setSurfaceMul(1f);
        return light;
    }

    static List<String> lightNames(List<LuminaryLight> lights) {
        List<String> names = new ArrayList<>();
        for (LuminaryLight l : lights) names.add(l.getName());
        return names;
    }

    /** Where the files the patches add sit in the jar. */
    static final String PATCH_FILES = "assets/luminary/photon_patch/files/";

    /** The three GLSL files the patches add, each carrying {@code #define LUMINARY_PATCH_GEN}. */
    static final List<String> PATCH_GLSL = List.of("shaders/include/lighting/lpv/luminary.glsl",
            "shaders/include/post_processing/luminary_post.glsl", "shaders/lib/luminary_lights.glsl");

    /** The old floor that kept a pane from dimming the light volume below 60%. No patch carries it any more:
     *  photonPaneTint checks that none does. */
    static final String PANE_KEEP = "LUMINARY_PANE_KEEP";

    /** In the pane hunk of a Photon patch only, before and after the floor went: the line declaring the test
     *  for the block ids panes are stored at. A Photon patch without it gives panes no tint in the light
     *  volume. photonPaneTint requires it too. */
    static final String PANE_HUNK = "bool luminary_is_pane(uint block_id)";

    /** A file in the jar as text, read through a Luminary class's loader, as {@link #photonManifest} does, with
     *  its line ends as the patcher reads them (CRLF as LF), so a checkout that writes CRLF fails no check. */
    static String jarText(String path) {
        try (InputStream in = ShaderPackPatcher.class.getClassLoader().getResourceAsStream(path)) {
            check(in != null, "the jar has no " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new IllegalStateException("could not read " + path, e);
        }
    }

    /** The pack with this id, or the test fails. */
    static PatchCatalog.Pack pack(List<PatchCatalog.Pack> packs, String id) {
        for (PatchCatalog.Pack p : packs) if (p.id().equals(id)) return p;
        throw new IllegalStateException("no pack " + id + " among " + packs.size());
    }

    /** The release {@code packId/releaseId}, or the test fails. */
    static ShaderPackPatcher.Manifest release(List<PatchCatalog.Pack> packs, String packId, String releaseId) {
        for (ShaderPackPatcher.Manifest m : pack(packs, packId).versions()) if (m.id().equals(releaseId)) return m;
        throw new IllegalStateException(packId + " has no release " + releaseId + ": " + ids(pack(packs, packId).versions()));
    }

    static List<String> ids(List<ShaderPackPatcher.Manifest> releases) {
        List<String> out = new ArrayList<>();
        for (ShaderPackPatcher.Manifest m : releases) out.add(m.id());
        return out;
    }

    /** A release for a failure message: its id, where it came from and its patch version. */
    static String describe(ShaderPackPatcher.Manifest m) {
        return m.id() + " (" + m.origin() + ", patch version " + m.generation() + ")";
    }

    /** Every hunk's replace text in one string. */
    static String hunkText(ShaderPackPatcher.Manifest m) {
        StringBuilder sb = new StringBuilder();
        for (ShaderPackPatcher.Hunk h : m.hunks()) sb.append(String.join("\n", h.replace())).append('\n');
        return sb.toString();
    }

    /** What a release's patch puts in a pack: its hunks' replace text and the text of each file it adds,
     *  the jar's copy or the list's own. */
    static String addedGlsl(ShaderPackPatcher.Manifest m) {
        StringBuilder sb = new StringBuilder(hunkText(m));
        for (ShaderPackPatcher.NewFile f : m.newFiles()) {
            sb.append(f.bundled() != null ? jarText(PATCH_FILES + f.bundled()) : f.text()).append('\n');
        }
        return sb.toString();
    }

    /** A declaration of the spot light shadow map, the one every Luminary shadow read starts from. */
    static final Pattern SPOT_SHADOW = Pattern.compile("uniform\\s+sampler2DArray\\s+luminary_spotShadow\\s*;");

    /** The names of the sampler arrays {@code glsl} declares, which is how Luminary's shadow maps reach a pack. */
    static Set<String> shadowSamplers(String glsl) {
        Set<String> out = new java.util.TreeSet<>();
        Matcher m = Pattern.compile("uniform\\s+sampler2DArray\\s+(\\w+)\\s*;").matcher(glsl);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** Each release in built_in_packs.json, "packId/releaseId", with the "covers" list it gives. */
    static Map<String, List<String>> builtInCovers() {
        JsonObject list = JsonParser.parseString(jarText("assets/luminary/photon_patch/built_in_packs.json")).getAsJsonObject();
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (JsonElement p : list.getAsJsonArray("packs")) {
            String id = p.getAsJsonObject().get("id").getAsString();
            for (JsonElement v : p.getAsJsonObject().getAsJsonArray("versions")) {
                List<String> covers = new ArrayList<>();
                JsonArray c = v.getAsJsonObject().getAsJsonArray("covers");
                if (c != null) for (JsonElement e : c) covers.add(e.getAsString());
                out.put(id + "/" + v.getAsJsonObject().get("id").getAsString(), covers);
            }
        }
        return out;
    }

    /**
     * A patch list as earlier builds saved it, with each release's patch version under its old name,
     * "generation" (left out when null), and the old top-level "generated" date. Photon: a made-up
     * photon_v1.5_gametest, then photon_v1.4 with the jar's required lines and files but without the
     * pane hunk, as an earlier patch was. MakeUp: a makeup_9.6.
     */
    static JsonObject olderList(JsonElement generation) {
        JsonObject jar = photonManifest("photon_v1.4");
        // A required line no real Photon has, so the made-up release never fits a real pack.
        JsonObject v15 = listRelease("photon_v1.5_gametest", "Photon v1.5 (game test)", generation,
                listHunk("shaders/program/final.fsh", "void main() {", "// older list"));
        JsonObject requiredLine = new JsonObject();
        requiredLine.addProperty("file", "shaders/program/final.fsh");
        requiredLine.addProperty("text", "LUMINARY GAME TEST ONLY");
        JsonArray requires = new JsonArray();
        requires.add(requiredLine);
        v15.add("requires", requires);
        JsonArray hunks = new JsonArray();
        for (JsonElement h : jar.getAsJsonArray("hunks")) if (!h.toString().contains(PANE_HUNK)) hunks.add(h.deepCopy());
        JsonObject v14 = listRelease("photon_v1.4", "Photon v1.4 (older list)", generation, null);
        v14.add("requires", jar.get("requires").deepCopy());
        v14.add("newFiles", jar.get("newFiles").deepCopy());
        v14.add("hunks", hunks);
        JsonObject makeUp96 = listRelease("makeup_9.6", "MakeUp 9.6 (older list)", generation,
                listHunk("shaders/common/solid_blocks_fragment.glsl", "void main() {", "// older list"));

        JsonArray packs = new JsonArray();
        packs.add(listPack("photon", "Photon Shaders", "shaders/lang/en_US.lang", "Photon Shaders", v15, v14));
        packs.add(listPack("makeup-ultra-fast-shaders", "MakeUp - Ultra Fast", "shaders/shaders.properties", "MakeUp game test", makeUp96));
        JsonObject root = new JsonObject();
        root.addProperty("format", 1);
        root.addProperty("generated", "2026-11-30");
        root.add("files", new JsonObject());
        root.add("packs", packs);
        return root;
    }

    static JsonObject listPack(String id, String name, String markerFile, String markerText, JsonObject... releases) {
        JsonObject marker = new JsonObject();
        marker.addProperty("file", markerFile);
        marker.addProperty("text", markerText);
        JsonArray detect = new JsonArray();
        detect.add(marker);
        JsonArray versions = new JsonArray();
        for (JsonObject r : releases) versions.add(r);
        JsonObject p = new JsonObject();
        p.addProperty("id", id);
        p.addProperty("name", name);
        p.add("detect", detect);
        p.add("versions", versions);
        return p;
    }

    /** A live release for this build's bridge, with one hunk when {@code hunk} is given, and its patch
     *  version under the old name, "generation", as earlier lists wrote it. */
    static JsonObject listRelease(String id, String name, JsonElement generation, JsonObject hunk) {
        JsonObject r = new JsonObject();
        r.addProperty("id", id);
        r.addProperty("name", name);
        r.addProperty("status", "live");
        r.addProperty("bridge", PatchCatalog.BRIDGE);
        if (generation != null) r.add("generation", generation.deepCopy());
        if (hunk != null) {
            JsonArray hunks = new JsonArray();
            hunks.add(hunk);
            r.add("hunks", hunks);
        }
        return r;
    }

    /** A hunk that adds {@code line} after {@code find} in {@code file}. */
    static JsonObject listHunk(String file, String find, String line) {
        JsonArray f = new JsonArray();
        f.add(find);
        JsonArray r = new JsonArray();
        r.add(find);
        r.add(line);
        JsonObject h = new JsonObject();
        h.addProperty("file", file);
        h.add("find", f);
        h.add("replace", r);
        return h;
    }

    /** Every file and folder under {@code root} with each file's size, in order, so a test can tell
     *  that nothing was written. */
    static List<String> tree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            List<String> out = new ArrayList<>();
            for (Path p : walk.sorted().toList()) {
                out.add(root.relativize(p) + (Files.isRegularFile(p) ? " " + Files.size(p) : "/"));
            }
            return out;
        }
    }

    /** A command source's output, kept so a test can read what the command said. */
    static final class Feedback implements CommandSource {
        private final List<String> lines = new ArrayList<>();

        @Override public void sendSystemMessage(Component message) { lines.add(message.getString()); }
        @Override public boolean acceptsSuccess() { return true; }
        @Override public boolean acceptsFailure() { return true; }
        @Override public boolean shouldInformAdmins() { return false; }

        boolean contains(String text) {
            return lines.stream().anyMatch(l -> l.contains(text));
        }

        boolean containsIgnoringCase(String text) {
            String lower = text.toLowerCase(Locale.ROOT);
            return lines.stream().anyMatch(l -> l.toLowerCase(Locale.ROOT).contains(lower));
        }

        /** True when one message is exactly {@code text}. */
        boolean hasLine(String text) {
            return lines.contains(text);
        }

        /** True when one message starts with {@code prefix}. */
        boolean hasLineStartingWith(String prefix) {
            return lines.stream().anyMatch(l -> l.startsWith(prefix));
        }

        void clear() {
            lines.clear();
        }

        @Override
        public String toString() {
            return String.join(" | ", lines);
        }
    }
}

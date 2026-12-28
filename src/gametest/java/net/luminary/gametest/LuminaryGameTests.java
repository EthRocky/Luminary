package net.luminary.gametest;

import net.minecraft.gametest.framework.GameTestHelper;
//? if fabric && <1.21.5 {
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;
//?} else if fabric {
/*import net.fabricmc.fabric.api.gametest.v1.GameTest;
*///?} else if <1.21.5 {
/*import net.minecraft.gametest.framework.GameTest;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
*///?}

/**
 * Luminary's game tests as Fabric and NeoForge before 1.21.5 find them: Fabric through the
 * fabric-gametest entrypoint in src/gametest/resources/fabric.mod.json, NeoForge through the
 * GameTestHolder. NeoForge from 1.21.5 registers LuminaryTestBodies.TESTS from LuminaryGameTestMod
 * and has no use for this class. Each method only runs its body in LuminaryTestBodies, in the order of
 * LuminaryTestBodies.TESTS, so a test added there needs its line in each of the three lists below.
 * <p>
 * The structure is an empty one on every target: fabric-gametest-api-v1:empty on Fabric (8x8x8 air),
 * luminary_gametest:empty on NeoForge (src/gametest/resources/data/luminary_gametest/structure/empty.nbt,
 * 1x1x1 air), as no test needs blocks.
 */
//? if neoforge && <1.21.5 {
/*@GameTestHolder(LuminaryTestBodies.NAMESPACE)
@PrefixGameTestTemplate(false)
*///?}
public class LuminaryGameTests
//? if fabric && <1.21.5 {
        implements FabricGameTest
//?}
{
//? if fabric && <1.21.5 {
    @GameTest(template = EMPTY_STRUCTURE) public void fancyTurnsOnGlassTint(GameTestHelper h) { LuminaryTestBodies.fancyTurnsOnGlassTint(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void shadowQualityCommand(GameTestHelper h) { LuminaryTestBodies.shadowQualityCommand(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchSelectedNeedsAPlayer(GameTestHelper h) { LuminaryTestBodies.patchSelectedNeedsAPlayer(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchSelectedNeedsAMatchedClient(GameTestHelper h) { LuminaryTestBodies.patchSelectedNeedsAMatchedClient(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchSelectedForwardsToTheClient(GameTestHelper h) { LuminaryTestBodies.patchSelectedForwardsToTheClient(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchSelectedIsOpOnly(GameTestHelper h) { LuminaryTestBodies.patchSelectedIsOpOnly(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightTags(GameTestHelper h) { LuminaryTestBodies.lightTags(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightTagRules(GameTestHelper h) { LuminaryTestBodies.lightTagRules(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void fancyTierKeepsItsLimits(GameTestHelper h) { LuminaryTestBodies.fancyTierKeepsItsLimits(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void sceneRename(GameTestHelper h) { LuminaryTestBodies.sceneRename(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void sceneInfo(GameTestHelper h) { LuminaryTestBodies.sceneInfo(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void sceneCopy(GameTestHelper h) { LuminaryTestBodies.sceneCopy(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void groupInfo(GameTestHelper h) { LuminaryTestBodies.groupInfo(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void groupOnOff(GameTestHelper h) { LuminaryTestBodies.groupOnOff(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void groupDelete(GameTestHelper h) { LuminaryTestBodies.groupDelete(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void groupSetKelvin(GameTestHelper h) { LuminaryTestBodies.groupSetKelvin(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightInfoAll(GameTestHelper h) { LuminaryTestBodies.lightInfoAll(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightSoloQuery(GameTestHelper h) { LuminaryTestBodies.lightSoloQuery(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightFadeOrigin(GameTestHelper h) { LuminaryTestBodies.lightFadeOrigin(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void paletteSetColor(GameTestHelper h) { LuminaryTestBodies.paletteSetColor(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void paletteRename(GameTestHelper h) { LuminaryTestBodies.paletteRename(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void presetInfo(GameTestHelper h) { LuminaryTestBodies.presetInfo(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void exportList(GameTestHelper h) { LuminaryTestBodies.exportList(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void exportDelete(GameTestHelper h) { LuminaryTestBodies.exportDelete(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void projectorRemoveGobo(GameTestHelper h) { LuminaryTestBodies.projectorRemoveGobo(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void newCommandsNeedAnOperator(GameTestHelper h) { LuminaryTestBodies.newCommandsNeedAnOperator(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchKeyNeedsShadersOn(GameTestHelper h) { LuminaryTestBodies.patchKeyNeedsShadersOn(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchListWindowsPaths(GameTestHelper h) { LuminaryTestBodies.patchListWindowsPaths(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void halfPatchedPacks(GameTestHelper h) { LuminaryTestBodies.halfPatchedPacks(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void unknownPackWording(GameTestHelper h) { LuminaryTestBodies.unknownPackWording(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void builtInPacks(GameTestHelper h) { LuminaryTestBodies.builtInPacks(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void savedPatchListLocation(GameTestHelper h) { LuminaryTestBodies.savedPatchListLocation(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void photonPaneTint(GameTestHelper h) { LuminaryTestBodies.photonPaneTint(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void glassShareRule(GameTestHelper h) { LuminaryTestBodies.glassShareRule(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void photonGlassShare(GameTestHelper h) { LuminaryTestBodies.photonGlassShare(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void photonGoboBeam(GameTestHelper h) { LuminaryTestBodies.photonGoboBeam(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void photonSeedBesideGlass(GameTestHelper h) { LuminaryTestBodies.photonSeedBesideGlass(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void shadowSlotsFull(GameTestHelper h) { LuminaryTestBodies.shadowSlotsFull(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void savedListOlderThanJar(GameTestHelper h) { LuminaryTestBodies.savedListOlderThanJar(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void namedPackPatch(GameTestHelper h) { LuminaryTestBodies.namedPackPatch(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patcherPatchForwardsToTheClient(GameTestHelper h) { LuminaryTestBodies.patcherPatchForwardsToTheClient(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void nonPhotonPacksHaveNoLightShadows(GameTestHelper h) { LuminaryTestBodies.nonPhotonPacksHaveNoLightShadows(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void shadowSlotsNearestFirst(GameTestHelper h) { LuminaryTestBodies.shadowSlotsNearestFirst(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void shadowSlotCounts(GameTestHelper h) { LuminaryTestBodies.shadowSlotCounts(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void paneToggleKeyIsFree(GameTestHelper h) { LuminaryTestBodies.paneToggleKeyIsFree(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightClearGroupAndWording(GameTestHelper h) { LuminaryTestBodies.lightClearGroupAndWording(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void sceneSequenceSaved(GameTestHelper h) { LuminaryTestBodies.sceneSequenceSaved(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void defaultKeysAreFree(GameTestHelper h) { LuminaryTestBodies.defaultKeysAreFree(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void setBrightnessParksTheAnimation(GameTestHelper h) { LuminaryTestBodies.setBrightnessParksTheAnimation(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void presetsAndKeysTakeBaseSettings(GameTestHelper h) { LuminaryTestBodies.presetsAndKeysTakeBaseSettings(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightRestore(GameTestHelper h) { LuminaryTestBodies.lightRestore(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void sceneRestore(GameTestHelper h) { LuminaryTestBodies.sceneRestore(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void listRepliesLineByLine(GameTestHelper h) { LuminaryTestBodies.listRepliesLineByLine(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void projectorCreateAimWording(GameTestHelper h) { LuminaryTestBodies.projectorCreateAimWording(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void mismatchLinesSayWhichSideIsOlder(GameTestHelper h) { LuminaryTestBodies.mismatchLinesSayWhichSideIsOlder(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void signedPatchRelease(GameTestHelper h) { LuminaryTestBodies.signedPatchRelease(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void tamperedPatchRelease(GameTestHelper h) { LuminaryTestBodies.tamperedPatchRelease(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void patchListLibraryAndVersion(GameTestHelper h) { LuminaryTestBodies.patchListLibraryAndVersion(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void oldListReleasesGetLibrary(GameTestHelper h) { LuminaryTestBodies.oldListReleasesGetLibrary(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void packArgument(GameTestHelper h) { LuminaryTestBodies.packArgument(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void autoRepatchPlan(GameTestHelper h) { LuminaryTestBodies.autoRepatchPlan(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void olderReleasePatchAgain(GameTestHelper h) { LuminaryTestBodies.olderReleasePatchAgain(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void closestReleaseWording(GameTestHelper h) { LuminaryTestBodies.closestReleaseWording(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightDimensionFromSource(GameTestHelper h) { LuminaryTestBodies.lightDimensionFromSource(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightDimensionSaveRoundTrip(GameTestHelper h) { LuminaryTestBodies.lightDimensionSaveRoundTrip(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightDimensionSync(GameTestHelper h) { LuminaryTestBodies.lightDimensionSync(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightDimensionResync(GameTestHelper h) { LuminaryTestBodies.lightDimensionResync(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void attachedLightFollowsEntity(GameTestHelper h) { LuminaryTestBodies.attachedLightFollowsEntity(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void headlampOffsetTurnsWithFacing(GameTestHelper h) { LuminaryTestBodies.headlampOffsetTurnsWithFacing(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void importKeepsDimension(GameTestHelper h) { LuminaryTestBodies.importKeepsDimension(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void sceneTemplateKeepsDimension(GameTestHelper h) { LuminaryTestBodies.sceneTemplateKeepsDimension(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void lightRemovePositionHereAndAddNote(GameTestHelper h) { LuminaryTestBodies.lightRemovePositionHereAndAddNote(h); }
    @GameTest(template = EMPTY_STRUCTURE) public void editorControlCommands(GameTestHelper h) { LuminaryTestBodies.editorControlCommands(h); }
//?} else if fabric {
    /*@GameTest public void fancyTurnsOnGlassTint(GameTestHelper h) { LuminaryTestBodies.fancyTurnsOnGlassTint(h); }
    @GameTest public void shadowQualityCommand(GameTestHelper h) { LuminaryTestBodies.shadowQualityCommand(h); }
    @GameTest public void patchSelectedNeedsAPlayer(GameTestHelper h) { LuminaryTestBodies.patchSelectedNeedsAPlayer(h); }
    @GameTest public void patchSelectedNeedsAMatchedClient(GameTestHelper h) { LuminaryTestBodies.patchSelectedNeedsAMatchedClient(h); }
    @GameTest public void patchSelectedForwardsToTheClient(GameTestHelper h) { LuminaryTestBodies.patchSelectedForwardsToTheClient(h); }
    @GameTest public void patchSelectedIsOpOnly(GameTestHelper h) { LuminaryTestBodies.patchSelectedIsOpOnly(h); }
    @GameTest public void lightTags(GameTestHelper h) { LuminaryTestBodies.lightTags(h); }
    @GameTest public void lightTagRules(GameTestHelper h) { LuminaryTestBodies.lightTagRules(h); }
    @GameTest public void fancyTierKeepsItsLimits(GameTestHelper h) { LuminaryTestBodies.fancyTierKeepsItsLimits(h); }
    @GameTest public void sceneRename(GameTestHelper h) { LuminaryTestBodies.sceneRename(h); }
    @GameTest public void sceneInfo(GameTestHelper h) { LuminaryTestBodies.sceneInfo(h); }
    @GameTest public void sceneCopy(GameTestHelper h) { LuminaryTestBodies.sceneCopy(h); }
    @GameTest public void groupInfo(GameTestHelper h) { LuminaryTestBodies.groupInfo(h); }
    @GameTest public void groupOnOff(GameTestHelper h) { LuminaryTestBodies.groupOnOff(h); }
    @GameTest public void groupDelete(GameTestHelper h) { LuminaryTestBodies.groupDelete(h); }
    @GameTest public void groupSetKelvin(GameTestHelper h) { LuminaryTestBodies.groupSetKelvin(h); }
    @GameTest public void lightInfoAll(GameTestHelper h) { LuminaryTestBodies.lightInfoAll(h); }
    @GameTest public void lightSoloQuery(GameTestHelper h) { LuminaryTestBodies.lightSoloQuery(h); }
    @GameTest public void lightFadeOrigin(GameTestHelper h) { LuminaryTestBodies.lightFadeOrigin(h); }
    @GameTest public void paletteSetColor(GameTestHelper h) { LuminaryTestBodies.paletteSetColor(h); }
    @GameTest public void paletteRename(GameTestHelper h) { LuminaryTestBodies.paletteRename(h); }
    @GameTest public void presetInfo(GameTestHelper h) { LuminaryTestBodies.presetInfo(h); }
    @GameTest public void exportList(GameTestHelper h) { LuminaryTestBodies.exportList(h); }
    @GameTest public void exportDelete(GameTestHelper h) { LuminaryTestBodies.exportDelete(h); }
    @GameTest public void projectorRemoveGobo(GameTestHelper h) { LuminaryTestBodies.projectorRemoveGobo(h); }
    @GameTest public void newCommandsNeedAnOperator(GameTestHelper h) { LuminaryTestBodies.newCommandsNeedAnOperator(h); }
    @GameTest public void patchKeyNeedsShadersOn(GameTestHelper h) { LuminaryTestBodies.patchKeyNeedsShadersOn(h); }
    @GameTest public void patchListWindowsPaths(GameTestHelper h) { LuminaryTestBodies.patchListWindowsPaths(h); }
    @GameTest public void halfPatchedPacks(GameTestHelper h) { LuminaryTestBodies.halfPatchedPacks(h); }
    @GameTest public void unknownPackWording(GameTestHelper h) { LuminaryTestBodies.unknownPackWording(h); }
    @GameTest public void builtInPacks(GameTestHelper h) { LuminaryTestBodies.builtInPacks(h); }
    @GameTest public void savedPatchListLocation(GameTestHelper h) { LuminaryTestBodies.savedPatchListLocation(h); }
    @GameTest public void photonPaneTint(GameTestHelper h) { LuminaryTestBodies.photonPaneTint(h); }
    @GameTest public void glassShareRule(GameTestHelper h) { LuminaryTestBodies.glassShareRule(h); }
    @GameTest public void photonGlassShare(GameTestHelper h) { LuminaryTestBodies.photonGlassShare(h); }
    @GameTest public void photonGoboBeam(GameTestHelper h) { LuminaryTestBodies.photonGoboBeam(h); }
    @GameTest public void photonSeedBesideGlass(GameTestHelper h) { LuminaryTestBodies.photonSeedBesideGlass(h); }
    @GameTest public void shadowSlotsFull(GameTestHelper h) { LuminaryTestBodies.shadowSlotsFull(h); }
    @GameTest public void savedListOlderThanJar(GameTestHelper h) { LuminaryTestBodies.savedListOlderThanJar(h); }
    @GameTest public void namedPackPatch(GameTestHelper h) { LuminaryTestBodies.namedPackPatch(h); }
    @GameTest public void patcherPatchForwardsToTheClient(GameTestHelper h) { LuminaryTestBodies.patcherPatchForwardsToTheClient(h); }
    @GameTest public void nonPhotonPacksHaveNoLightShadows(GameTestHelper h) { LuminaryTestBodies.nonPhotonPacksHaveNoLightShadows(h); }
    @GameTest public void shadowSlotsNearestFirst(GameTestHelper h) { LuminaryTestBodies.shadowSlotsNearestFirst(h); }
    @GameTest public void shadowSlotCounts(GameTestHelper h) { LuminaryTestBodies.shadowSlotCounts(h); }
    @GameTest public void paneToggleKeyIsFree(GameTestHelper h) { LuminaryTestBodies.paneToggleKeyIsFree(h); }
    @GameTest public void lightClearGroupAndWording(GameTestHelper h) { LuminaryTestBodies.lightClearGroupAndWording(h); }
    @GameTest public void sceneSequenceSaved(GameTestHelper h) { LuminaryTestBodies.sceneSequenceSaved(h); }
    @GameTest public void defaultKeysAreFree(GameTestHelper h) { LuminaryTestBodies.defaultKeysAreFree(h); }
    @GameTest public void setBrightnessParksTheAnimation(GameTestHelper h) { LuminaryTestBodies.setBrightnessParksTheAnimation(h); }
    @GameTest public void presetsAndKeysTakeBaseSettings(GameTestHelper h) { LuminaryTestBodies.presetsAndKeysTakeBaseSettings(h); }
    @GameTest public void lightRestore(GameTestHelper h) { LuminaryTestBodies.lightRestore(h); }
    @GameTest public void sceneRestore(GameTestHelper h) { LuminaryTestBodies.sceneRestore(h); }
    @GameTest public void listRepliesLineByLine(GameTestHelper h) { LuminaryTestBodies.listRepliesLineByLine(h); }
    @GameTest public void projectorCreateAimWording(GameTestHelper h) { LuminaryTestBodies.projectorCreateAimWording(h); }
    @GameTest public void mismatchLinesSayWhichSideIsOlder(GameTestHelper h) { LuminaryTestBodies.mismatchLinesSayWhichSideIsOlder(h); }
    @GameTest public void signedPatchRelease(GameTestHelper h) { LuminaryTestBodies.signedPatchRelease(h); }
    @GameTest public void tamperedPatchRelease(GameTestHelper h) { LuminaryTestBodies.tamperedPatchRelease(h); }
    @GameTest public void patchListLibraryAndVersion(GameTestHelper h) { LuminaryTestBodies.patchListLibraryAndVersion(h); }
    @GameTest public void oldListReleasesGetLibrary(GameTestHelper h) { LuminaryTestBodies.oldListReleasesGetLibrary(h); }
    @GameTest public void packArgument(GameTestHelper h) { LuminaryTestBodies.packArgument(h); }
    @GameTest public void autoRepatchPlan(GameTestHelper h) { LuminaryTestBodies.autoRepatchPlan(h); }
    @GameTest public void olderReleasePatchAgain(GameTestHelper h) { LuminaryTestBodies.olderReleasePatchAgain(h); }
    @GameTest public void closestReleaseWording(GameTestHelper h) { LuminaryTestBodies.closestReleaseWording(h); }
    @GameTest public void lightDimensionFromSource(GameTestHelper h) { LuminaryTestBodies.lightDimensionFromSource(h); }
    @GameTest public void lightDimensionSaveRoundTrip(GameTestHelper h) { LuminaryTestBodies.lightDimensionSaveRoundTrip(h); }
    @GameTest public void lightDimensionSync(GameTestHelper h) { LuminaryTestBodies.lightDimensionSync(h); }
    @GameTest public void lightDimensionResync(GameTestHelper h) { LuminaryTestBodies.lightDimensionResync(h); }
    @GameTest public void attachedLightFollowsEntity(GameTestHelper h) { LuminaryTestBodies.attachedLightFollowsEntity(h); }
    @GameTest public void headlampOffsetTurnsWithFacing(GameTestHelper h) { LuminaryTestBodies.headlampOffsetTurnsWithFacing(h); }
    @GameTest public void importKeepsDimension(GameTestHelper h) { LuminaryTestBodies.importKeepsDimension(h); }
    @GameTest public void sceneTemplateKeepsDimension(GameTestHelper h) { LuminaryTestBodies.sceneTemplateKeepsDimension(h); }
    @GameTest public void lightRemovePositionHereAndAddNote(GameTestHelper h) { LuminaryTestBodies.lightRemovePositionHereAndAddNote(h); }
    @GameTest public void editorControlCommands(GameTestHelper h) { LuminaryTestBodies.editorControlCommands(h); }
*///?} else if <1.21.5 {
    /*@GameTest(template = "empty") public void fancyTurnsOnGlassTint(GameTestHelper h) { LuminaryTestBodies.fancyTurnsOnGlassTint(h); }
    @GameTest(template = "empty") public void shadowQualityCommand(GameTestHelper h) { LuminaryTestBodies.shadowQualityCommand(h); }
    @GameTest(template = "empty") public void patchSelectedNeedsAPlayer(GameTestHelper h) { LuminaryTestBodies.patchSelectedNeedsAPlayer(h); }
    @GameTest(template = "empty") public void patchSelectedNeedsAMatchedClient(GameTestHelper h) { LuminaryTestBodies.patchSelectedNeedsAMatchedClient(h); }
    @GameTest(template = "empty") public void patchSelectedForwardsToTheClient(GameTestHelper h) { LuminaryTestBodies.patchSelectedForwardsToTheClient(h); }
    @GameTest(template = "empty") public void patchSelectedIsOpOnly(GameTestHelper h) { LuminaryTestBodies.patchSelectedIsOpOnly(h); }
    @GameTest(template = "empty") public void lightTags(GameTestHelper h) { LuminaryTestBodies.lightTags(h); }
    @GameTest(template = "empty") public void lightTagRules(GameTestHelper h) { LuminaryTestBodies.lightTagRules(h); }
    @GameTest(template = "empty") public void fancyTierKeepsItsLimits(GameTestHelper h) { LuminaryTestBodies.fancyTierKeepsItsLimits(h); }
    @GameTest(template = "empty") public void sceneRename(GameTestHelper h) { LuminaryTestBodies.sceneRename(h); }
    @GameTest(template = "empty") public void sceneInfo(GameTestHelper h) { LuminaryTestBodies.sceneInfo(h); }
    @GameTest(template = "empty") public void sceneCopy(GameTestHelper h) { LuminaryTestBodies.sceneCopy(h); }
    @GameTest(template = "empty") public void groupInfo(GameTestHelper h) { LuminaryTestBodies.groupInfo(h); }
    @GameTest(template = "empty") public void groupOnOff(GameTestHelper h) { LuminaryTestBodies.groupOnOff(h); }
    @GameTest(template = "empty") public void groupDelete(GameTestHelper h) { LuminaryTestBodies.groupDelete(h); }
    @GameTest(template = "empty") public void groupSetKelvin(GameTestHelper h) { LuminaryTestBodies.groupSetKelvin(h); }
    @GameTest(template = "empty") public void lightInfoAll(GameTestHelper h) { LuminaryTestBodies.lightInfoAll(h); }
    @GameTest(template = "empty") public void lightSoloQuery(GameTestHelper h) { LuminaryTestBodies.lightSoloQuery(h); }
    @GameTest(template = "empty") public void lightFadeOrigin(GameTestHelper h) { LuminaryTestBodies.lightFadeOrigin(h); }
    @GameTest(template = "empty") public void paletteSetColor(GameTestHelper h) { LuminaryTestBodies.paletteSetColor(h); }
    @GameTest(template = "empty") public void paletteRename(GameTestHelper h) { LuminaryTestBodies.paletteRename(h); }
    @GameTest(template = "empty") public void presetInfo(GameTestHelper h) { LuminaryTestBodies.presetInfo(h); }
    @GameTest(template = "empty") public void exportList(GameTestHelper h) { LuminaryTestBodies.exportList(h); }
    @GameTest(template = "empty") public void exportDelete(GameTestHelper h) { LuminaryTestBodies.exportDelete(h); }
    @GameTest(template = "empty") public void projectorRemoveGobo(GameTestHelper h) { LuminaryTestBodies.projectorRemoveGobo(h); }
    @GameTest(template = "empty") public void newCommandsNeedAnOperator(GameTestHelper h) { LuminaryTestBodies.newCommandsNeedAnOperator(h); }
    @GameTest(template = "empty") public void patchKeyNeedsShadersOn(GameTestHelper h) { LuminaryTestBodies.patchKeyNeedsShadersOn(h); }
    @GameTest(template = "empty") public void patchListWindowsPaths(GameTestHelper h) { LuminaryTestBodies.patchListWindowsPaths(h); }
    @GameTest(template = "empty") public void halfPatchedPacks(GameTestHelper h) { LuminaryTestBodies.halfPatchedPacks(h); }
    @GameTest(template = "empty") public void unknownPackWording(GameTestHelper h) { LuminaryTestBodies.unknownPackWording(h); }
    @GameTest(template = "empty") public void builtInPacks(GameTestHelper h) { LuminaryTestBodies.builtInPacks(h); }
    @GameTest(template = "empty") public void savedPatchListLocation(GameTestHelper h) { LuminaryTestBodies.savedPatchListLocation(h); }
    @GameTest(template = "empty") public void photonPaneTint(GameTestHelper h) { LuminaryTestBodies.photonPaneTint(h); }
    @GameTest(template = "empty") public void glassShareRule(GameTestHelper h) { LuminaryTestBodies.glassShareRule(h); }
    @GameTest(template = "empty") public void photonGlassShare(GameTestHelper h) { LuminaryTestBodies.photonGlassShare(h); }
    @GameTest(template = "empty") public void photonGoboBeam(GameTestHelper h) { LuminaryTestBodies.photonGoboBeam(h); }
    @GameTest(template = "empty") public void photonSeedBesideGlass(GameTestHelper h) { LuminaryTestBodies.photonSeedBesideGlass(h); }
    @GameTest(template = "empty") public void shadowSlotsFull(GameTestHelper h) { LuminaryTestBodies.shadowSlotsFull(h); }
    @GameTest(template = "empty") public void savedListOlderThanJar(GameTestHelper h) { LuminaryTestBodies.savedListOlderThanJar(h); }
    @GameTest(template = "empty") public void namedPackPatch(GameTestHelper h) { LuminaryTestBodies.namedPackPatch(h); }
    @GameTest(template = "empty") public void patcherPatchForwardsToTheClient(GameTestHelper h) { LuminaryTestBodies.patcherPatchForwardsToTheClient(h); }
    @GameTest(template = "empty") public void nonPhotonPacksHaveNoLightShadows(GameTestHelper h) { LuminaryTestBodies.nonPhotonPacksHaveNoLightShadows(h); }
    @GameTest(template = "empty") public void shadowSlotsNearestFirst(GameTestHelper h) { LuminaryTestBodies.shadowSlotsNearestFirst(h); }
    @GameTest(template = "empty") public void shadowSlotCounts(GameTestHelper h) { LuminaryTestBodies.shadowSlotCounts(h); }
    @GameTest(template = "empty") public void paneToggleKeyIsFree(GameTestHelper h) { LuminaryTestBodies.paneToggleKeyIsFree(h); }
    @GameTest(template = "empty") public void lightClearGroupAndWording(GameTestHelper h) { LuminaryTestBodies.lightClearGroupAndWording(h); }
    @GameTest(template = "empty") public void sceneSequenceSaved(GameTestHelper h) { LuminaryTestBodies.sceneSequenceSaved(h); }
    @GameTest(template = "empty") public void defaultKeysAreFree(GameTestHelper h) { LuminaryTestBodies.defaultKeysAreFree(h); }
    @GameTest(template = "empty") public void setBrightnessParksTheAnimation(GameTestHelper h) { LuminaryTestBodies.setBrightnessParksTheAnimation(h); }
    @GameTest(template = "empty") public void presetsAndKeysTakeBaseSettings(GameTestHelper h) { LuminaryTestBodies.presetsAndKeysTakeBaseSettings(h); }
    @GameTest(template = "empty") public void lightRestore(GameTestHelper h) { LuminaryTestBodies.lightRestore(h); }
    @GameTest(template = "empty") public void sceneRestore(GameTestHelper h) { LuminaryTestBodies.sceneRestore(h); }
    @GameTest(template = "empty") public void listRepliesLineByLine(GameTestHelper h) { LuminaryTestBodies.listRepliesLineByLine(h); }
    @GameTest(template = "empty") public void projectorCreateAimWording(GameTestHelper h) { LuminaryTestBodies.projectorCreateAimWording(h); }
    @GameTest(template = "empty") public void mismatchLinesSayWhichSideIsOlder(GameTestHelper h) { LuminaryTestBodies.mismatchLinesSayWhichSideIsOlder(h); }
    @GameTest(template = "empty") public void signedPatchRelease(GameTestHelper h) { LuminaryTestBodies.signedPatchRelease(h); }
    @GameTest(template = "empty") public void tamperedPatchRelease(GameTestHelper h) { LuminaryTestBodies.tamperedPatchRelease(h); }
    @GameTest(template = "empty") public void patchListLibraryAndVersion(GameTestHelper h) { LuminaryTestBodies.patchListLibraryAndVersion(h); }
    @GameTest(template = "empty") public void oldListReleasesGetLibrary(GameTestHelper h) { LuminaryTestBodies.oldListReleasesGetLibrary(h); }
    @GameTest(template = "empty") public void packArgument(GameTestHelper h) { LuminaryTestBodies.packArgument(h); }
    @GameTest(template = "empty") public void autoRepatchPlan(GameTestHelper h) { LuminaryTestBodies.autoRepatchPlan(h); }
    @GameTest(template = "empty") public void olderReleasePatchAgain(GameTestHelper h) { LuminaryTestBodies.olderReleasePatchAgain(h); }
    @GameTest(template = "empty") public void closestReleaseWording(GameTestHelper h) { LuminaryTestBodies.closestReleaseWording(h); }
    @GameTest(template = "empty") public void lightDimensionFromSource(GameTestHelper h) { LuminaryTestBodies.lightDimensionFromSource(h); }
    @GameTest(template = "empty") public void lightDimensionSaveRoundTrip(GameTestHelper h) { LuminaryTestBodies.lightDimensionSaveRoundTrip(h); }
    @GameTest(template = "empty") public void lightDimensionSync(GameTestHelper h) { LuminaryTestBodies.lightDimensionSync(h); }
    @GameTest(template = "empty") public void lightDimensionResync(GameTestHelper h) { LuminaryTestBodies.lightDimensionResync(h); }
    @GameTest(template = "empty") public void attachedLightFollowsEntity(GameTestHelper h) { LuminaryTestBodies.attachedLightFollowsEntity(h); }
    @GameTest(template = "empty") public void headlampOffsetTurnsWithFacing(GameTestHelper h) { LuminaryTestBodies.headlampOffsetTurnsWithFacing(h); }
    @GameTest(template = "empty") public void importKeepsDimension(GameTestHelper h) { LuminaryTestBodies.importKeepsDimension(h); }
    @GameTest(template = "empty") public void sceneTemplateKeepsDimension(GameTestHelper h) { LuminaryTestBodies.sceneTemplateKeepsDimension(h); }
    @GameTest(template = "empty") public void lightRemovePositionHereAndAddNote(GameTestHelper h) { LuminaryTestBodies.lightRemovePositionHereAndAddNote(h); }
    @GameTest(template = "empty") public void editorControlCommands(GameTestHelper h) { LuminaryTestBodies.editorControlCommands(h); }
*///?}
}

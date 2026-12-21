package net.luminary.render.shadow;

import net.luminary.light.LuminaryLight;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Which lights cast shadows this frame and which slot each one owns, on the client.
 * {@link #pickCasters} chooses them from the lights this client draws: lights with a shadow mode,
 * and the one directional projector whose picture shows, which needs a slot for it, while their
 * brightness here and surface multiplier are above 0. That projector comes first, then the light
 * selected in the editor, then the rest, each nearest to the camera first, up to the quality tier's
 * caps. The pick runs every frame, so the order follows the player.
 * The order the lights come in is the server's: a world's saved lights first, then each light made
 * since. It only breaks ties between lights as far away from the camera.
 * The client holds only the lights of the level it is in, so the pick ranks those by distance and
 * never sees another level's lights.
 * SpotlightShadowBaker bakes them and calls {@link #publish} once a frame with the
 * slots of those that baked, or {@link #clear} when shaders or shadows are off or nothing casts.
 * SsboUploader then writes each light's slot as its shadowIndex: the layer of the spot shadow
 * array for a spot or panel light, or the cube slot for a point light, whose six faces are layers
 * slot * 6 to slot * 6 + 5 of the point shadow array; -1 when it isn't casting. It also names the
 * one projector whose gobo is bound this frame. Render thread only; the maps are replaced whole,
 * never changed in place.
 *
 * <p>Each pick also records how many lights wanted a slot and got none, so the editor's Shadow tab
 * can say when the slots are full ({@link #slotHint}). The picks that take the selected light and the
 * camera as arguments, and {@code slotHint}, touch nothing from the client, so a test can call them
 * without one.
 */
public final class ShadowManager {

    private static volatile Map<UUID, Integer> spotSlots  = Map.of();
    private static volatile Map<UUID, Integer> pointSlots = Map.of();
    private static volatile UUID goboOwnerId = null;

    // What the last pick had to leave out, for the editor's "slots are full" hint: how many lights
    // that wanted a slot got none in each pool, the caps that pick used, and the selected light's id
    // when it was one of them. Plain values written once a frame, so the hint costs the pick no
    // allocation. clear() empties them, since nothing casts then.
    private static volatile int spotLeftOut = 0, pointLeftOut = 0, spotCap = 0, pointCap = 0;
    private static volatile UUID selectedLeftOut = null;

    /** How much nearer to the camera, in blocks, a light must be than one that got a slot in the
     *  last pick before it takes that slot over. Without it two lights about as far away could swap
     *  a slot every frame as the view bobs, and their shadows would flicker on and off. */
    public static final double HOLD_MARGIN = 2.0;
    // The lights that got a slot in the last pick made with a camera, for HOLD_MARGIN. Replaced
    // whole each pick; clear() empties it.
    private static volatile Set<UUID> lastPicked = Set.of();
    // The directional projector the last pick chose to show its picture; clear() forgets it.
    private static volatile UUID pickedImageOwner = null;

    // The map sizes the baker made at the quality it last baked at, for the slot line's hover text, and
    // whether they are smaller than that quality's own. Plain values; clear() leaves them, as the maps
    // stay until the baker frees them.
    private static volatile ShadowQuality sizedAt = null;
    private static volatile int spotMapSize = 0, pointMapSize = 0;
    private static volatile boolean spotMapsSmaller = false, pointMapsSmaller = false;

    private ShadowManager() {}

    /** Replaces the slot maps (light id to layer or cube slot) and the gobo owner, which may be null.
     *  The baker calls it once a frame on the render thread. The maps are kept as given, not copied,
     *  so they must not change afterwards. */
    public static void publish(Map<UUID, Integer> spot, Map<UUID, Integer> point, UUID goboOwner) {
        spotSlots = spot;
        pointSlots = point;
        goboOwnerId = goboOwner;
    }

    /** Forgets every slot and the gobo owner, so every light is sent as not casting. The baker calls
     *  it when it makes no maps this frame. */
    public static void clear() {
        publish(Map.of(), Map.of(), null);
        // Shaders or shadows are off, or nothing casts: no light is waiting for a slot either, so
        // the editor's hint goes away with the maps, and no light holds a slot for the next pick.
        spotLeftOut = 0;
        pointLeftOut = 0;
        selectedLeftOut = null;
        lastPicked = Set.of();
        pickedImageOwner = null;
    }

    /** The 2D shadow array layer a spot or panel light owns this frame, or null if it isn't casting. */
    public static Integer getSpotSlot(UUID id)  { return spotSlots.get(id); }
    /** The cube slot a point light owns this frame, or null if it isn't casting. Its six faces are
     *  layers slot * 6 to slot * 6 + 5 of the point shadow array. */
    public static Integer getPointSlot(UUID id) { return pointSlots.get(id); }

    /** The projector light whose gobo is currently bound to the (single) gobo sampler. */
    public static UUID getGoboOwnerId() { return goboOwnerId; }

    /** How many spot or panel lights wanted a slot in the last pick and got none. */
    public static int spotLeftOut()  { return spotLeftOut; }
    /** How many point lights wanted a slot in the last pick and got none. */
    public static int pointLeftOut() { return pointLeftOut; }
    /** The spot and panel cap the last pick used (the quality tier's maxSpotCasters). */
    public static int spotCap()      { return spotCap; }
    /** The point cap the last pick used (the quality tier's maxPointCasters). */
    public static int pointCap()     { return pointCap; }
    /** The selected light's id when the last pick left it without a slot, otherwise null. */
    public static UUID selectedLeftOut() { return selectedLeftOut; }

    /**
     * Drops the casters the maps have no room for this frame, from the end of each list (the last in pick
     * order), when GL's layer limit or its video memory left fewer layers than the tier's caps. They count
     * as left out like any other, and the caps the editor's line names become the room there is. Touches
     * nothing from the client.
     */
    public static void trimToRoom(List<LuminaryLight> spot, List<LuminaryLight> point, int spotRoom, int pointRoom,
                                  UUID selected) {
        int spotDropped = Math.max(0, spot.size() - Math.max(0, spotRoom));
        int pointDropped = Math.max(0, point.size() - Math.max(0, pointRoom));
        if (spotDropped == 0 && pointDropped == 0) return;
        Set<UUID> picked = new HashSet<>(lastPicked);
        UUID selectedOut = selectedLeftOut;
        for (int i = 0; i < spotDropped; i++) {
            LuminaryLight l = spot.remove(spot.size() - 1);
            picked.remove(l.getId());
            if (l.getId().equals(selected)) selectedOut = l.getId();
        }
        for (int i = 0; i < pointDropped; i++) {
            LuminaryLight l = point.remove(point.size() - 1);
            picked.remove(l.getId());
            if (l.getId().equals(selected)) selectedOut = l.getId();
        }
        lastPicked = picked;
        spotLeftOut += spotDropped;
        pointLeftOut += pointDropped;
        if (spotDropped > 0) spotCap = Math.max(0, spotRoom);
        if (pointDropped > 0) pointCap = Math.max(0, pointRoom);
        selectedLeftOut = selectedOut;
    }

    /**
     * Records the map sizes the baker made at quality {@code q}: the spot and panel map size and the
     * point face size in pixels (0 for none), and whether each is smaller than {@code q}'s own, as its
     * video memory budget or GL made them. The slot line's hover text says so. Touches nothing from the
     * client.
     */
    public static void noteMapSizes(ShadowQuality q, int spotSize, int pointSize, boolean spotSmaller, boolean pointSmaller) {
        sizedAt = q;
        spotMapSize = spotSize;
        pointMapSize = pointSize;
        spotMapsSmaller = spotSmaller;
        pointMapsSmaller = pointSmaller;
    }

    /** Changes whenever what {@link #noteMapSizes} last noted changes, so text built from the map sizes
     *  (the slot line's hover text) knows to be built again. */
    public static int mapSizeStamp() {
        return java.util.Objects.hash(sizedAt, spotMapSize, pointMapSize, spotMapsSmaller, pointMapsSmaller);
    }

    /** Where a caster is in the world, given its own stored or live position. A camera-relative light
     *  stores an offset from the camera, so the camera position is added, as the light buffer does. */
    static Vec3 worldPosition(LuminaryLight l, Vec3 own) {
        if (!l.isCameraRelative()) return own;
        return net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().add(own);
    }

    /** How far a light is from the camera, in blocks, where it is drawn this frame. A camera-relative
     *  light stores its offset from the camera, so that offset's length is its distance. A position
     *  that is not a number counts as as far as can be. */
    public static double distanceTo(LuminaryLight l, Vec3 camera) {
        Vec3 own = l.getRenderPosition();
        double d = l.isCameraRelative() ? own.length() : own.distanceTo(camera);
        return Double.isNaN(d) ? Double.MAX_VALUE : d;
    }

    /** Whether a light shows a picture when it owns the one gobo sampler: a directional light with a
     *  gobo. Only the spot branch of the patched shader draws the picture, so a point or area light
     *  with a gobo left on it projects nothing, and is ranked like any other light. */
    public static boolean projectsImage(LuminaryLight l) {
        return l.isProjector() && l.getType() == LuminaryLight.Type.DIRECTIONAL;
    }

    /**
     * The pick in list order, with no camera and the lights' own brightness: the order the lights are
     * given in breaks no tie, it is the order. Kept for the slot-count test, whose lights all sit in one
     * place. Leaves {@link #HOLD_MARGIN}'s record of the last pick alone.
     */
    public static int pickCasters(Collection<LuminaryLight> lights, UUID selected, int maxSpot, int maxPoint,
                                  List<LuminaryLight> outSpot, List<LuminaryLight> outPoint) {
        return pickCasters(lights, selected, null, LuminaryLight::getBrightness, maxSpot, maxPoint, outSpot, outPoint);
    }

    /** The pick from {@code camera} with the lights' own brightness, for tests: see the full form. */
    public static int pickCasters(Collection<LuminaryLight> lights, UUID selected, Vec3 camera, int maxSpot, int maxPoint,
                                  List<LuminaryLight> outSpot, List<LuminaryLight> outPoint) {
        return pickCasters(lights, selected, camera, LuminaryLight::getBrightness, maxSpot, maxPoint, outSpot, outPoint);
    }

    /**
     * Picks this frame's casters, split by map type. The baker passes the lights this client draws and
     * the brightness it draws them at (ShownLight: solo, hidden lights, per-player overrides and scene
     * blends, as the light buffer has them), so a light that lights nothing here takes no slot. Takes
     * the editor's selected light ({@code selected}, null for none) and the camera position as
     * arguments, so it runs without the client.
     *
     * <p>A light with a surface multiplier and a brightness above 0 wants a slot when it has a shadow
     * mode. One directional projector more wants one for its picture, as only one picture shows at a
     * time ({@link #imageOwner}). Order: that projector, then the selected light, then the rest; within
     * each the light nearest to {@code camera} first, where a light that got a slot in the last pick
     * counts as {@link #HOLD_MARGIN} blocks nearer than it is. Lights as far away as each other keep the
     * order they were given in, which is the server's (saved lights first). With {@code camera} null
     * the given order is the whole order, and the last pick is neither read nor recorded.
     *
     * <p>Fills {@code outSpot} and {@code outPoint}, records what it left out for {@link #spotLeftOut},
     * {@link #pointLeftOut}, {@link #spotCap}, {@link #pointCap} and {@link #selectedLeftOut}, and the
     * picture's projector for {@link #pickedImageOwner}, and returns how many lights wanted a slot and
     * got none, both pools together.
     */
    public static int pickCasters(Collection<LuminaryLight> lights, UUID selected, Vec3 camera,
                                  java.util.function.ToDoubleFunction<LuminaryLight> brightness, int maxSpot, int maxPoint,
                                  List<LuminaryLight> outSpot, List<LuminaryLight> outPoint) {
        Set<UUID> held = camera != null ? lastPicked : Set.of();
        List<LuminaryLight> lit = new ArrayList<>();
        for (LuminaryLight l : lights) {
            if (l.getSurfaceMul() > 0f && brightness.applyAsDouble(l) > 0.0) lit.add(l);
        }
        LuminaryLight owner = imageOwner(lit, selected, camera);
        List<Ranked> eligible = new ArrayList<>();
        for (LuminaryLight l : lit) {
            boolean isOwner = l == owner;
            if (!isOwner && l.getShadowMode() == LuminaryLight.ShadowMode.NONE) continue;
            int group = isOwner ? 0 : (l.getId().equals(selected) ? 1 : 2);
            double distance = 0.0;
            if (camera != null) {
                distance = distanceTo(l, camera);
                if (held.contains(l.getId())) distance = Math.max(0.0, distance - HOLD_MARGIN);
            }
            eligible.add(new Ranked(l, group, distance));
        }
        // List.sort is stable, so lights in one group at the same distance keep the given order.
        eligible.sort(Comparator.comparingInt(Ranked::group).thenComparingDouble(Ranked::distance));

        // A light whose pool is already full gets no slot but is counted, so the editor can say why it
        // casts no shadow; counting is all it costs, nothing is made.
        int spotOut = 0, pointOut = 0;
        UUID selectedOut = null;
        for (Ranked r : eligible) {
            LuminaryLight l = r.light();
            boolean point = l.getType() == LuminaryLight.Type.POINT;
            if (point && outPoint.size() < maxPoint) {
                outPoint.add(l);
            } else if (!point && outSpot.size() < maxSpot) {
                outSpot.add(l);
            } else {
                if (point) pointOut++; else spotOut++;
                if (l.getId().equals(selected)) selectedOut = l.getId();
            }
        }
        if (camera != null) {
            Set<UUID> picked = new HashSet<>();
            for (LuminaryLight l : outSpot) picked.add(l.getId());
            for (LuminaryLight l : outPoint) picked.add(l.getId());
            lastPicked = picked;
        }
        pickedImageOwner = owner != null ? owner.getId() : null;
        spotLeftOut = spotOut;
        pointLeftOut = pointOut;
        spotCap = maxSpot;
        pointCap = maxPoint;
        selectedLeftOut = selectedOut;
        return spotOut + pointOut;
    }

    /**
     * The one projector whose picture shows, from {@code lit}: the selected light when it is a
     * directional projector, as that is the one being worked on; otherwise the nearest directional
     * projector to {@code camera}, where the one showing its picture last frame keeps it until another
     * is more than {@link #HOLD_MARGIN} blocks nearer ({@link #goboOwnerFor}). With {@code camera} null,
     * the first in the given order. Null when none of {@code lit} projects a picture.
     */
    static LuminaryLight imageOwner(List<LuminaryLight> lit, UUID selected, Vec3 camera) {
        List<LuminaryLight> projectors = new ArrayList<>();
        for (LuminaryLight l : lit) {
            if (!projectsImage(l)) continue;
            if (l.getId().equals(selected)) return l;
            projectors.add(l);
        }
        if (camera != null) projectors.sort(Comparator.comparingDouble(l -> distanceTo(l, camera)));
        return goboOwnerFor(projectors, camera);
    }

    /** The projector the last pick chose to show its picture, or null. The baker gives it the gobo
     *  sampler when it bakes. */
    public static UUID pickedImageOwner() { return pickedImageOwner; }

    /** One light that wants a slot, with its priority group (0 the picture's projector, 1 selected, 2 the rest)
     *  and the distance it is ranked by. */
    private record Ranked(LuminaryLight light, int group, double distance) {}

    /**
     * The projector whose image the one gobo sampler shows this frame, from the projectors that baked,
     * in pick order (nearest first). The projector that showed it last frame keeps it while it still
     * bakes, unless the first one is more than {@link #HOLD_MARGIN} blocks nearer to {@code camera}, so
     * two projectors about as far away don't swap the image every frame. Null when none baked; with
     * {@code camera} null, the first. Touches nothing from the client.
     */
    public static LuminaryLight goboOwnerFor(List<LuminaryLight> baked, Vec3 camera) {
        if (baked.isEmpty()) return null;
        LuminaryLight first = baked.get(0);
        UUID current = goboOwnerId;
        if (camera == null || current == null) return first;
        for (LuminaryLight l : baked) {
            if (!l.getId().equals(current)) continue;
            return distanceTo(first, camera) < distanceTo(l, camera) - HOLD_MARGIN ? first : l;
        }
        return first;
    }

    /**
     * The editor's one short line about full shadow slots, or "" when there is nothing to say.
     * When the selected light wanted a slot and got none ({@code selectedWasLeftOut}) the line is
     * about that light and the cap of its own pool (point, or directional and area); otherwise,
     * when any other light was left out ({@code spotOut} or {@code pointOut} above 0), it counts them.
     * Short enough to fit the editor at its narrowest. Touches nothing from the client, so a test can
     * call it.
     */
    public static String slotHint(boolean selectedWasLeftOut, boolean selectedIsPoint, boolean selectedIsProjector,
                                  int spotOut, int pointOut, int spotMax, int pointMax) {
        if (selectedWasLeftOut) {
            int cap = selectedIsPoint ? pointMax : spotMax;
            if (cap <= 0) return "No shadow slots at this quality";
            // A projector's slot carries its image as well as its shadow, so say what it really lost.
            // A point light's pool is a different size from the others', so say which pool is full.
            String lost = selectedIsProjector ? "No slot for its image"
                    : selectedIsPoint ? "No point slot left" : "No shadow slot left";
            return lost + " (" + cap + " of " + cap + " in use)";
        }
        int out = Math.max(0, spotOut) + Math.max(0, pointOut);
        if (out == 0) return "";
        return "Slots full: " + out + (out == 1 ? " light casts" : " lights cast") + " no shadow";
    }

    /**
     * The hover text of the editor's slot line: how many slots {@code current} has for each kind of
     * light, who gets them first, and every quality's counts, point lights and the rest apart, read
     * from ShadowQuality so the text can't drift from the real caps. Touches nothing from the client.
     */
    public static String slotTooltip(ShadowQuality current) {
        StringBuilder sb = new StringBuilder("Shadow slots at ").append(qualityName(current)).append(": ")
                .append(current.maxPointCasters).append(" for point lights, ")
                .append(current.maxSpotCasters).append(" for directional and area lights. ")
                .append("The projector showing its picture gets one first, then the light selected here, then the ")
                .append("lights nearest to you. ")
                .append("A light's map is drawn again only when it, the blocks around it or the bodies near it change. ")
                .append("The maps at ").append(qualityName(current)).append(" may take ")
                .append(current.vramBudgetMiB).append(" MiB of video memory; with more lights casting than fit, ")
                .append("they are drawn smaller. ");
        String smaller = smallerMaps(current);
        if (!smaller.isEmpty()) sb.append(smaller).append(' ');
        sb.append(slotCounts()).append(" Shadow Quality is on the Global tab.");
        return sb.toString();
    }

    /** "Right now ..." when the maps last made at {@code current} are smaller than its own size, or "". */
    static String smallerMaps(ShadowQuality current) {
        if (current != sizedAt || current.resolution <= 0) return "";
        boolean spot = spotMapsSmaller && spotMapSize > 0, point = pointMapsSmaller && pointMapSize > 0;
        if (!spot && !point) return "";
        StringBuilder sb = new StringBuilder("Right now ");
        if (spot) {
            sb.append("directional and area maps are ").append(spotMapSize).append(" pixels instead of ")
                    .append(current.resolution);
        }
        if (point) {
            sb.append(spot ? " and " : "").append("point light faces are ").append(pointMapSize)
                    .append(" pixels instead of ").append(current.pointResolution());
        }
        return sb.append('.').toString();
    }

    /** Every quality's slot counts, point lights and the rest apart: "Point lights: Fast 2, Fancy 4,
     *  Ultra 8, Extreme 16. Directional and area lights: Fast 4, Fancy 12, Ultra 24, Extreme 48." */
    public static String slotCounts() {
        StringBuilder sb = new StringBuilder("Point lights:");
        countsPerQuality(sb, true);
        sb.append(". Directional and area lights:");
        countsPerQuality(sb, false);
        return sb.append('.').toString();
    }

    /** The hover text of the Global tab's Shadow Quality dropdown: what the levels change, with
     *  every level's slot counts. Touches nothing from the client. */
    public static String qualityTooltip() {
        return "How many lights cast shadows at once, on this client only. " + slotCounts()
                + " The projector showing its picture and the light selected in the editor get them first,"
                + " then the lights nearest to you. Fast, Fancy and Ultra each draw sharper shadows than the"
                + " level before, and each level takes shadows from blocks further from each light. The maps"
                + " may take" + budgets() + " of video memory; with more lights casting than fit, they are"
                + " drawn smaller. On Fast, glass casts a plain shadow; from Fancy up it tints the light.";
    }

    /** " Fast 16, Fancy 128, Ultra 512 and Extreme 1024 MiB": each quality's video memory budget. */
    private static String budgets() {
        StringBuilder sb = new StringBuilder();
        ShadowQuality[] all = ShadowQuality.values();
        int last = all.length - 1;
        boolean first = true;
        for (ShadowQuality q : all) {
            if (q == ShadowQuality.OFF) continue;
            sb.append(first ? " " : q.ordinal() == last ? " and " : ", ").append(qualityName(q)).append(' ')
                    .append(q.vramBudgetMiB);
            first = false;
        }
        return sb.append(" MiB").toString();
    }

    /** " Fast 2, Fancy 4, Ultra 8, Extreme 16" for point lights, or the directional and area counts. */
    private static void countsPerQuality(StringBuilder sb, boolean point) {
        boolean first = true;
        for (ShadowQuality q : ShadowQuality.values()) {
            if (q == ShadowQuality.OFF) continue;   // Off makes no maps, so it has no slots
            sb.append(first ? " " : ", ").append(qualityName(q)).append(' ')
                    .append(point ? q.maxPointCasters : q.maxSpotCasters);
            first = false;
        }
    }

    /** A quality as the editor's dropdown names it: Off, Fast, Fancy, Ultra or Extreme. */
    static String qualityName(ShadowQuality q) {
        String n = q.name();
        return n.charAt(0) + n.substring(1).toLowerCase(java.util.Locale.ROOT);
    }
}

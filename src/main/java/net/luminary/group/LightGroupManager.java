package net.luminary.group;

import net.luminary.light.LightManager;
import net.luminary.light.LuminaryLight;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Group state and bulk group operations on the server.
 *
 * <p>Membership lives on each light ({@link LuminaryLight#getGroup}), so a group exists while any
 * light carries its name or a parent link names it. This manager holds what {@code groups.json}
 * saves: tints, parent links, exclusive sets, and the level each light had when a group switched it
 * off or set it to 0, so a toggle after a restart still brings it back there.
 *
 * <p>One instance per running server: {@code LuminaryMod.onServerStarted} creates it with
 * {@link #init} and loads {@code groups.json} into it, and {@code LuminaryMod.onServerStopping}
 * saves it and calls {@link #clear}. {@link #get} is null with no server running. Not thread safe:
 * server thread only.
 *
 * <p>Bulk light changes (toggle, brightness, colour) skip locked lights and pass every light they
 * change through {@link LightManager#markUpdated}, which syncs and saves it. Changes to tints,
 * parents and exclusive sets only mark this manager dirty, for {@code LuminaryMod}'s server tick
 * to save within about ten seconds; callers send {@code LuminaryPackets.sendSyncGroupData}. Lights
 * and the group tree are matched ignoring case; tint, parent and exclusive set keys are stored as
 * given and looked up exactly.
 */
public class LightGroupManager {

    private static LightGroupManager instance;

    private final Map<UUID, Float>           savedBrightnesses = new HashMap<>();
    private final Map<String, float[]>       groupTints        = new LinkedHashMap<>();
    private final Map<String, String>        parentOf          = new LinkedHashMap<>();
    private final Map<String, Set<String>>   exclusiveSets     = new LinkedHashMap<>();
    private boolean dirty = false;

    private LightGroupManager() {}

    /** Creates an empty manager for a server that has just started, replacing any previous one. */
    public static void init()                     { instance = new LightGroupManager(); }
    /** Drops the manager on server stop, after {@code LuminaryMod} has saved it; does not save. */
    public static void clear()                    { instance = null; }
    /** The running server's manager, or null when no server is running in this process. */
    public static LightGroupManager get()         { return instance; }


    /**
     * Switches the group and every group under it off when any unlocked light in that subtree is
     * lit, else on. Off parks running animations ({@link LuminaryLight#parkAnimation}, which keeps
     * each light's waveform, phase and ease) and remembers each light's level; on restores it
     * and resumes the animation, and also switches off the other groups in any exclusive set that
     * holds this group. Locked lights are skipped and do not decide the direction; each other light
     * goes through {@link LightManager#markUpdated}. Does nothing when the subtree has no lights.
     * Marks this manager dirty. {@code server} is not used.
     */
    public void toggle(String groupName, MinecraftServer server) {
        LightManager manager = LightManager.get();
        if (manager == null) return;
        // A parent with no lights of its own still toggles: judge and switch its whole subtree.
        List<LuminaryLight> group = new ArrayList<>();
        collectSubtree(groupName, manager, group, new HashSet<>());
        if (group.isEmpty()) return;

        if (anyOn(group)) {
            setGroupActive(groupName, false, manager);
        } else {
            setGroupActive(groupName, true, manager);
            // Exclusive mode: when turning ON, turn OFF all other groups in the same set
            for (Set<String> xset : exclusiveSets.values()) {
                if (xset.stream().anyMatch(g -> g.equalsIgnoreCase(groupName))) {
                    for (String other : xset) {
                        if (!other.equalsIgnoreCase(groupName)) setGroupActive(other, false, manager);
                    }
                }
            }
        }
        dirty = true;
    }

    /**
     * Switches the group on or off as {@link #toggle} would, but only when it is not in that state
     * already: true when it switched and {@link #isOn} now matches {@code on}, false when nothing
     * changed. Nothing changes when {@link #isOn} already matched, or when the group and the groups
     * under it hold no light that is not locked (a group known only by a parent link, or one whose
     * lights are all locked), as no light could be switched; the other groups in its exclusive sets
     * are then left as they are too. Same lock, child group and exclusive set rules as
     * {@link #toggle} otherwise.
     */
    public boolean setOn(String groupName, boolean on) {
        if (isOn(groupName) == on) return false;
        LightManager manager = LightManager.get();
        if (manager == null) return false;
        List<LuminaryLight> group = new ArrayList<>();
        collectSubtree(groupName, manager, group, new HashSet<>());
        if (group.stream().allMatch(LuminaryLight::isLocked)) return false;   // no light it could switch
        toggle(groupName, null);
        return isOn(groupName) == on;
    }

    /** True when a toggle would switch this group (and the groups under it) off. */
    public boolean isOn(String groupName) {
        LightManager manager = LightManager.get();
        if (manager == null) return false;
        List<LuminaryLight> group = new ArrayList<>();
        collectSubtree(groupName, manager, group, new HashSet<>());
        return anyOn(group);
    }

    private static boolean anyOn(List<LuminaryLight> group) {
        // Locked lights sit out of bulk changes, so they must not decide the direction either:
        // one locked lit light would otherwise pin the group to "off" for good. And a light is
        // on while an animation drives it, even on a tick where the wave sits at zero.
        return group.stream().anyMatch(l -> !l.isLocked() && l.isLit());
    }

    private void setGroupActive(String groupName, boolean active, LightManager manager) {
        setGroupActive(groupName, active, manager, new HashSet<>());
    }

    private void setGroupActive(String groupName, boolean active, LightManager manager, Set<String> visited) {
        if (!visited.add(groupName.toLowerCase(Locale.ROOT))) return;   // a parent loop ends here
        for (LuminaryLight light : lightsInGroup(groupName, manager)) {
            if (light.isLocked()) continue;
            if (active) turnOn(light); else turnOff(light);
            manager.markUpdated(light);
        }
        // Cascade to children
        for (Map.Entry<String, String> entry : parentOf.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(groupName))
                setGroupActive(entry.getKey(), active, manager, visited);
        }
    }

    /** Names of the locked lights a change to this group leaves alone: its own lights, and with
     *  {@code subtree} its child groups' as well (as a toggle reaches them). In list order. */
    public List<String> lockedLightNames(String groupName, boolean subtree) {
        LightManager manager = LightManager.get();
        List<String> names = new ArrayList<>();
        if (manager == null) return names;
        List<LuminaryLight> lights = new ArrayList<>();
        if (subtree) collectSubtree(groupName, manager, lights, new HashSet<>());
        else lights.addAll(lightsInGroup(groupName, manager));
        for (LuminaryLight l : lights) if (l.isLocked()) names.add(l.getName());
        return names;
    }

    private void collectSubtree(String groupName, LightManager manager, List<LuminaryLight> out, Set<String> visited) {
        if (!visited.add(groupName.toLowerCase(Locale.ROOT))) return;   // a parent loop ends here
        out.addAll(lightsInGroup(groupName, manager));
        for (Map.Entry<String, String> entry : parentOf.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(groupName))
                collectSubtree(entry.getKey(), manager, out, visited);
        }
    }

    /** True if any light carries this group, or a parent link names it: a parent of child groups
     *  is a real group even with no lights of its own. */
    public boolean groupExists(String groupName) {
        LightManager manager = LightManager.get();
        if (manager != null && !lightsInGroup(groupName, manager).isEmpty()) return true;
        for (Map.Entry<String, String> e : parentOf.entrySet()) {
            if (e.getKey().equalsIgnoreCase(groupName) || e.getValue().equalsIgnoreCase(groupName)) return true;
        }
        return false;
    }

    /** Dark, with any running animation parked on the light so it comes back with the group. */
    private void turnOff(LuminaryLight light) {
        saveLevel(light);
        light.parkAnimation();
        light.setBrightness(0f);
    }

    /** Records the level the next group switch on brings a lit light back to. False, with nothing
     *  recorded, when the light is dark. */
    private boolean saveLevel(LuminaryLight light) {
        if (!light.isLit()) return false;
        // Remember the base a flicker/pulse swings around (or a fade's destination), not
        // whatever mid-wave value this tick happens to hold.
        savedBrightnesses.put(light.getId(), light.getRestoreBrightness());
        // A level a darken remembered went stale when the light was lit again, unless it is
        // still fading to dark; left on the dark light it would win over this one at turnOn.
        LuminaryLight.FalloffProfile fp = light.getFalloff();
        boolean fadingDark = fp.getMode() == LuminaryLight.FalloffProfile.Mode.TRIGGERED && fp.getTargetBrightness() == 0f;
        if (!fadingDark) light.forgetRememberedBrightness();
        return true;
    }

    /** Back to the level the group switched it off at (or the parked animation's own base when
     *  there is none), animation resumed. */
    private void turnOn(LuminaryLight light) {
        // Used once: a level left behind would beat every level the light has had since.
        Float saved = savedBrightnesses.remove(light.getId());
        LuminaryLight.FalloffProfile parked = light.getPausedFalloff();
        float level = parked != null && parked.getTargetBrightness() != 0f ? parked.getTargetBrightness() : 1f;
        if (saved != null && saved != 0f) level = saved;   // below 0: an absorber
        // A scene deactivate or fade out remembers the level on the light itself. A dark light that
        // still holds one was darkened after the group last switched it, so that level is the newer.
        if (light.hasRememberedBrightness() && light.getRememberedBrightness() != 0f) level = light.getRememberedBrightness();
        light.forgetRememberedBrightness();
        light.setBrightness(level);
        light.resumeParkedAnimation();
    }


    /**
     * Sets every unlocked light carrying this group (direct members only, not child groups) to
     * {@code brightness}, a multiplier where below 0 makes an absorber, as each light's base level
     * ({@link LuminaryLight#setBaseBrightness}, as light setbrightness sets it). 0 turns the lights
     * dark and parks a running flicker, pulse or timeline, and records each lit light's level as a
     * toggle off does, so the next toggle brings each light back at its earlier level with its
     * animation; each light keeps its waveform, phase and ease. Any other value is also remembered as
     * the level a toggle restores, and resumes a parked animation or moves a running flicker or pulse
     * to swing around it, below 0 as well, where it swings around the absorber's level and never
     * above 0. A fade in flight stops. Each light
     * goes through {@link LightManager#markUpdated}. Marks this manager dirty, as the level a toggle
     * restores is saved.
     * {@code server} is not used.
     */
    public void setGroupBrightness(String groupName, float brightness, MinecraftServer server) {
        LightManager manager = LightManager.get();
        if (manager == null) return;
        for (LuminaryLight light : lightsInGroup(groupName, manager)) {
            if (light.isLocked()) continue;
            if (brightness == 0f) {   // below 0 makes absorbers, as light setbrightness does
                // 0 parks a running flicker, pulse or timeline, as light setbrightness and a toggle
                // do, so it can come back. The level is recorded first, as a toggle off records it,
                // so the toggle that brings the group back finds it.
                if (saveLevel(light)) dirty = true;
                light.setBaseBrightness(0f);
            } else {
                savedBrightnesses.put(light.getId(), brightness);
                dirty = true;
                // Retargets a running flicker or pulse, below 0 as well (around the absorber's
                // level), and a parked animation comes back around it.
                light.setBaseBrightness(brightness);
            }
            manager.markUpdated(light);
        }
    }

    /** Sets the colour (RGB, stored as given) of every unlocked light carrying this group, direct
     *  members only, as each light's own colour ({@link LuminaryLight#setBaseColor}: under a playing
     *  timeline it shows when the timeline stops). Unlike a tint this changes the lights themselves, each through
     *  {@link LightManager#markUpdated}; this manager is not marked dirty. {@code server} is not
     *  used. */
    public void setGroupColor(String groupName, float r, float g, float b, MinecraftServer server) {
        LightManager manager = LightManager.get();
        if (manager == null) return;
        for (LuminaryLight light : lightsInGroup(groupName, manager)) {
            if (light.isLocked()) continue;
            light.setBaseColor(r, g, b);
            manager.markUpdated(light);
        }
    }


    /**
     * Moves every light carrying {@code oldName} to {@code newName}, locked ones included since this
     * is membership rather than a bulk change, each through {@link LightManager#markUpdated}. The
     * tint, parent link, child links and exclusive set entries come across too, found ignoring case
     * as the lights are. Marks this manager dirty. False, with nothing changed, when the names match
     * ignoring case or the manager is null.
     */
    public boolean renameGroup(String oldName, String newName, LightManager manager) {
        if (oldName.equalsIgnoreCase(newName)) return false;
        if (manager == null) return false;
        for (LuminaryLight light : lightsInGroup(oldName, manager)) {
            light.setGroup(newName);
            manager.markUpdated(light);
        }
        float[] tint = removeIgnoringCase(groupTints, oldName);
        if (tint != null) groupTints.put(newName, tint);
        String parent = removeIgnoringCase(parentOf, oldName);
        if (parent != null) parentOf.put(newName, parent);
        parentOf.replaceAll((k, v) -> v.equalsIgnoreCase(oldName) ? newName : v);
        for (Set<String> xset : exclusiveSets.values()) {
            if (xset.removeIf(g -> g.equalsIgnoreCase(oldName))) xset.add(newName);
        }
        dirty = true;
        return true;
    }

    /**
     * Ends the group: every light carrying it (ignoring case) loses its group, locked ones included
     * as {@link #renameGroup} changes them, each through {@link LightManager#markUpdated}. Its tint
     * goes, its own parent link goes, its child groups become top level, and it leaves every
     * exclusive set (the sets stay, even when empty). The level a group switch on would bring a
     * light back to is kept on each light, for a group it joins later. Marks this manager dirty.
     * Returns how many lights lost the group; 0 with a null manager, which changes nothing.
     */
    public int deleteGroup(String groupName, LightManager manager) {
        if (manager == null) return 0;
        List<LuminaryLight> members = lightsInGroup(groupName, manager);
        for (LuminaryLight light : members) {
            light.setGroup(null);
            manager.markUpdated(light);
        }
        removeIgnoringCase(groupTints, groupName);
        removeIgnoringCase(parentOf, groupName);
        parentOf.values().removeIf(p -> p.equalsIgnoreCase(groupName));
        for (Set<String> xset : exclusiveSets.values()) xset.removeIf(g -> g.equalsIgnoreCase(groupName));
        dirty = true;
        return members.size();
    }

    /**
     * Removes every key equal to {@code name} ignoring case, so no entry is left behind under an
     * old spelling, and returns the value stored under that exact spelling, else the first one
     * found; null when there is none.
     */
    private static <V> V removeIgnoringCase(Map<String, V> map, String name) {
        V exact = map.remove(name);
        V found = null;
        Iterator<Map.Entry<String, V>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, V> e = it.next();
            if (!e.getKey().equalsIgnoreCase(name)) continue;
            if (found == null) found = e.getValue();
            it.remove();
        }
        return exact != null ? exact : found;
    }


    /** Sets the group's tint, an RGB multiplier (1 leaves a channel alone) that clients apply to the
     *  colour of each light whose group is spelled exactly like this, without changing the lights.
     *  Child groups are not tinted. Marks this manager dirty. */
    public void setTint(String group, float r, float g, float b) {
        // A tint that is not a number would be saved and sent to every player; nothing changes.
        if (!Float.isFinite(r) || !Float.isFinite(g) || !Float.isFinite(b)) return;
        groupTints.put(group, new float[]{r, g, b});
        dirty = true;
    }

    /** Removes the group's tint. Marks this manager dirty even when there was none. */
    public void clearTint(String group) {
        groupTints.remove(group);
        dirty = true;
    }

    // Tint lookups: {r, g, b} or null, and every tint read-only. setTintQuiet is the load path: no
    // dirty flag, no sync.
    /** The tint for this exact group name as {r, g, b}, or null for none. The stored array itself: don't change it. */
    public float[] getTint(String group)           { return groupTints.get(group); }
    /** Every tint by group name as stored (spelling kept), read-only and live; the arrays are the
     *  stored ones, so don't change them. */
    public Map<String, float[]> getAllTints()       { return Collections.unmodifiableMap(groupTints); }
    /** Load path: stores a tint without marking this manager dirty or syncing. */
    public void setTintQuiet(String g, float r, float gr, float b) { groupTints.put(g, new float[]{r, gr, b}); }


    /** Makes {@code child} a child of {@code parent}, so toggling the parent switches the child too.
     *  Marks this manager dirty. False (and nothing changes) if the link would make a group its own
     *  ancestor: the toggle cascade walks parent links, and a loop would walk forever. */
    public boolean setParent(String child, String parent) {
        if (child.equalsIgnoreCase(parent) || wouldCycle(child, parent)) return false;
        parentOf.put(child, parent);
        dirty = true;
        return true;
    }

    /** True if making {@code child} a child of {@code parent} would let a toggle cascade loop. */
    public boolean wouldCycle(String child, String parent) {
        Set<String> seen = new HashSet<>();
        for (String cur = parent; cur != null; cur = parentIgnoreCase(cur)) {
            if (cur.equalsIgnoreCase(child)) return true;
            if (!seen.add(cur.toLowerCase(Locale.ROOT))) return true;   // a loop already above
        }
        return false;
    }

    private String parentIgnoreCase(String group) {
        String exact = parentOf.get(group);
        if (exact != null) return exact;
        for (Map.Entry<String, String> e : parentOf.entrySet())
            if (e.getKey().equalsIgnoreCase(group)) return e.getValue();
        return null;
    }

    // Parent links keyed by child. unparent makes a group top-level and marks this manager dirty;
    // getParent is null for a top-level group; setParentQuiet is the load path (no cycle check, no
    // dirty flag, no sync).
    /** Makes the group top-level; the name must match its key exactly. Marks this manager dirty. */
    public void unparent(String child)            { parentOf.remove(child); dirty = true; }
    /** The parent of this exact group name, or null when it is top-level. */
    public String getParent(String group)          { return parentOf.get(group); }
    /** Every parent link, child group name to parent group name as stored, read-only and live. */
    public Map<String, String> getAllParents()     { return Collections.unmodifiableMap(parentOf); }
    /** The groups whose parent is this group, ignoring case, in link order. A new list. */
    public List<String> getChildren(String group) {
        List<String> children = new ArrayList<>();
        for (Map.Entry<String, String> e : parentOf.entrySet())
            if (e.getValue().equalsIgnoreCase(group)) children.add(e.getKey());
        return children;
    }
    /** Load path: stores a parent link with no cycle check, no dirty flag and no sync. */
    public void setParentQuiet(String c, String p) { parentOf.put(c, p); }


    /** Creates an empty exclusive set: once groups are in it, toggling one of them on switches the
     *  others off. Marks this manager dirty. False when a set already has that exact name. */
    public boolean createExclusiveSet(String setName) {
        if (exclusiveSets.containsKey(setName)) return false;
        exclusiveSets.put(setName, new LinkedHashSet<>());
        dirty = true;
        return true;
    }

    /** Deletes an exclusive set; its groups and lights are untouched. Marks this manager dirty.
     *  False when no set has that exact name. */
    public boolean deleteExclusiveSet(String setName) {
        if (exclusiveSets.remove(setName) == null) return false;
        dirty = true;
        return true;
    }

    /** Adds a group to an exclusive set, creating the set if it is missing. Marks this manager
     *  dirty. */
    public void addToExclusiveSet(String setName, String groupName) {
        exclusiveSets.computeIfAbsent(setName, k -> new LinkedHashSet<>()).add(groupName);
        dirty = true;
    }

    /** Removes a group (ignoring case) from an exclusive set and marks this manager dirty; does
     *  nothing when the set does not exist. */
    public void removeFromExclusiveSet(String setName, String groupName) {
        Set<String> set = exclusiveSets.get(setName);
        if (set != null) { set.removeIf(g -> g.equalsIgnoreCase(groupName)); dirty = true; }
    }

    /**
     * A read-only copy of every exclusive set, member sets included, so a packet built from it can be
     * encoded off the server thread while the sets change.
     */
    public Map<String, Set<String>> getAllExclusiveSets() {
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : exclusiveSets.entrySet()) {
            copy.put(e.getKey(), Collections.unmodifiableSet(new LinkedHashSet<>(e.getValue())));
        }
        return Collections.unmodifiableMap(copy);
    }
    /** The names of the exclusive sets that hold this group, ignoring case, in set order. A new list. */
    public List<String> exclusiveSetsOf(String groupName) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : exclusiveSets.entrySet()) {
            for (String g : e.getValue()) if (g.equalsIgnoreCase(groupName)) { out.add(e.getKey()); break; }
        }
        return out;
    }
    // The load path for one set (no dirty flag, no sync).
    /** Load path: stores a copy of one set, replacing a set with that name, without a dirty flag or sync. */
    public void loadExclusiveSet(String name, Set<String> members) { exclusiveSets.put(name, new LinkedHashSet<>(members)); }


    /** Every distinct group name the lights carry, as spelt on each light, so names that differ only
     *  in case are listed separately. Parents with no lights of their own are not listed. A new set;
     *  empty with no server. */
    public Set<String> listGroups() {
        LightManager manager = LightManager.get();
        if (manager == null) return Collections.emptySet();
        Set<String> groups = new LinkedHashSet<>();
        for (LuminaryLight light : manager.getAllLights())
            if (light.getGroup() != null) groups.add(light.getGroup());
        return groups;
    }

    /** Lights carrying this group name (ignoring case), direct members only, locked ones included.
     *  A new list; empty with no server. */
    public List<LuminaryLight> getLightsInGroup(String groupName) {
        LightManager manager = LightManager.get();
        if (manager == null) return Collections.emptyList();
        return lightsInGroup(groupName, manager);
    }

    private List<LuminaryLight> lightsInGroup(String groupName, LightManager manager) {
        List<LuminaryLight> result = new ArrayList<>();
        for (LuminaryLight light : manager.getAllLights())
            if (groupName.equalsIgnoreCase(light.getGroup())) result.add(light);
        return result;
    }


    /** The level each light goes back to when its group is next switched on, by light id. Read-only. */
    public Map<UUID, Float> getAllSavedBrightnesses() { return Collections.unmodifiableMap(savedBrightnesses); }
    /** Load path: stores one light's level for the next switch on, without a dirty flag or sync. */
    public void setSavedBrightnessQuiet(UUID lightId, float level) { savedBrightnesses.put(lightId, level); }
    /** Drops the level saved for a light that has been deleted, so groups.json doesn't keep it.
     *  Marks this manager dirty when there was one. */
    public void forgetSavedLevel(UUID lightId) {
        if (savedBrightnesses.remove(lightId) != null) dirty = true;
    }


    // groups.json save flag: GroupSerializer.save clears it after LuminaryMod's server tick or server
    // stop writes the file. setDirty is for callers that change group data some other way.
    /** True when group data changed since groups.json was last written. */
    public boolean isDirty()  { return dirty; }
    /** Called once groups.json has been written: nothing is waiting to be saved. */
    public void clearDirty()  { dirty = false; }
    /** Marks group data for saving after a change made outside this manager's own methods. Does not sync. */
    public void setDirty()    { dirty = true; }
}

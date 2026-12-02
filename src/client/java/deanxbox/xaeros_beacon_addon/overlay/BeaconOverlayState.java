package deanxbox.xaeros_beacon_addon.overlay;

import deanxbox.xaeros_beacon_addon.beacon.BeaconPlacement;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlacementPlan;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlanPreference;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlanSnapMode;
import deanxbox.xaeros_beacon_addon.beacon.BeaconTier;
import deanxbox.xaeros_beacon_addon.config.BeaconClientConfig;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.WorldMapSession;
import xaero.map.world.MapWorld;

public final class BeaconOverlayState {
    private static final BeaconOverlayState INSTANCE = new BeaconOverlayState();

    private final List<BeaconOverlay> manualBeacons = new ArrayList<>();
    private final List<BeaconOverlay> plannedBeacons = new ArrayList<>();
    private final BeaconClientConfig config;
    private ResourceKey<Level> planDimension;
    private BeaconPlacementPlan plan;
    private BeaconTier selectedPlanTier;
    private BeaconPlanSnapMode selectedPlanSnapMode;
    private BeaconPlanPreference selectedPlanPreference;

    private BeaconOverlayState() {
        this.config = BeaconClientConfig.get();
        this.selectedPlanTier = config.planner.selectedTier;
        this.selectedPlanSnapMode = config.planner.selectedSnapMode;
        this.selectedPlanPreference = config.planner.selectedPreference;
    }

    public static BeaconOverlayState getInstance() {
        return INSTANCE;
    }





    public synchronized void setSelectedPlanTier(BeaconTier tier) {
        selectedPlanTier = tier;
        config.planner.selectedTier = tier;
        config.save();
    }

    public synchronized BeaconTier getSelectedPlanTier() {
        return selectedPlanTier;
    }

    public synchronized void setSelectedPlanSnapMode(BeaconPlanSnapMode snapMode) {
        selectedPlanSnapMode = snapMode;
        config.planner.selectedSnapMode = snapMode;
        config.save();
    }

    public synchronized BeaconPlanSnapMode getSelectedPlanSnapMode() {
        return selectedPlanSnapMode;
    }

    public synchronized void setSelectedPlanPreference(BeaconPlanPreference preference) {
        selectedPlanPreference = preference;
        config.planner.selectedPreference = preference;
        config.save();
    }

    public synchronized BeaconPlanPreference getSelectedPlanPreference() {
        return selectedPlanPreference;
    }

    public synchronized void setPlan(ResourceKey<Level> dimension, BeaconPlacementPlan plan) {
        dragging = false; // a committed plan always ends any live drag
        MinimapCompat.clearGeneratedPlanWaypoints();
        this.planDimension = dimension;
        this.plan = plan;
        rebuildPlannedBeacons(dimension, plan);
        onStateChanged();
    }

    // Live drag: the plan changes every frame, so skip Xaero's slow highlight rebuild and minimap sync until release.
    private boolean dragging;
    private long liveUntilMs;

    public synchronized void beginPlanDrag() {
        dragging = true;
        invalidateHighlights(); // Xaero drops its copy of the plan heatmap; the UI draws it live meanwhile
    }

    public synchronized void updatePlanLive(ResourceKey<Level> dimension, BeaconPlacementPlan plan) {
        this.planDimension = dimension;
        this.plan = plan;
    }

    public synchronized void endPlanDrag() {
        if (!dragging) {
            return;
        }
        dragging = false;
        liveUntilMs = net.minecraft.util.Util.getMillis() + 700; // keep the live heatmap until Xaero has rebuilt its own
        if (plan != null) {
            setPlan(planDimension, plan);
        }
    }

    public synchronized boolean isPlanDragging() {
        return dragging;
    }

    public synchronized boolean isPlanLive() {
        return dragging || net.minecraft.util.Util.getMillis() < liveUntilMs;
    }

    public synchronized void clearPlan() {
        dragging = false;
        if (!plannedBeacons.isEmpty() || plan != null) {
            MinimapCompat.clearGeneratedPlanWaypoints();
            plannedBeacons.clear();
            plan = null;
            planDimension = null;
            onStateChanged();
        }
    }

    public synchronized boolean hasPlan(ResourceKey<Level> dimension) {
        return plan != null && dimension.equals(planDimension);
    }

    public synchronized BeaconPlacementPlan getPlan(ResourceKey<Level> dimension) {
        return hasPlan(dimension) ? plan : null;
    }

    /** One locked read so a drag starting between two calls cannot give Xaero a mixed view. */
    public synchronized BeaconPlacementPlan getPlanForHighlight(ResourceKey<Level> dimension) {
        return dragging ? null : getPlan(dimension);
    }

    public synchronized List<BeaconOverlay> getOverlaysForHighlight(ResourceKey<Level> dimension) {
        List<BeaconOverlay> all = getOverlays(dimension);
        return dragging ? all.stream().filter(o -> o.source() != BeaconOverlaySource.PLAN).toList() : all;
    }

    public synchronized List<BeaconOverlay> getOverlays(ResourceKey<Level> dimension) {
        List<BeaconOverlay> overlays = new ArrayList<>();
        for (BeaconOverlay beacon : manualBeacons) {
            if (beacon.dimension().equals(dimension)) {
                overlays.add(beacon);
            }
        }
        for (BeaconOverlay beacon : plannedBeacons) {
            if (beacon.dimension().equals(dimension)) {
                overlays.add(beacon);
            }
        }
        overlays.sort(Comparator.comparing(BeaconOverlay::source).thenComparingInt(BeaconOverlay::x).thenComparingInt(BeaconOverlay::z));
        return List.copyOf(overlays);
    }




    public synchronized void invalidateHighlights() {
        WorldMapSession session = WorldMapSession.getCurrentSession();
        if (session == null || !session.isUsable()) {
            return;
        }
        if (session.getMapProcessor() == null || session.getMapProcessor().getMapWorld() == null) {
            return;
        }
        MapWorld mapWorld = session.getMapProcessor().getMapWorld();
        mapWorld.clearAllCachedHighlightHashes();
    }

    private void onStateChanged() {
        invalidateHighlights();
        MinimapCompat.syncCurrentWorld();
    }

    private void rebuildPlannedBeacons(ResourceKey<Level> dimension, BeaconPlacementPlan plan) {
        plannedBeacons.clear();
        for (BeaconPlacement placement : plan.placements()) {
            plannedBeacons.add(new BeaconOverlay(dimension, placement.x(), placement.z(), placement.tier(), BeaconOverlaySource.PLAN));
        }
    }
}

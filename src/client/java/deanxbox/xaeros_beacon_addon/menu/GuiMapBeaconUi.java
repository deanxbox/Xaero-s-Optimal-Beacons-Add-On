package deanxbox.xaeros_beacon_addon.menu;

import deanxbox.xaeros_beacon_addon.beacon.BeaconPlanExport;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlanPreference;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlanSnapMode;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlacement;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlacementPlan;
import deanxbox.xaeros_beacon_addon.beacon.BeaconPlacementSolver;
import deanxbox.xaeros_beacon_addon.beacon.BeaconTier;
import deanxbox.xaeros_beacon_addon.beacon.BlockArea;
import deanxbox.xaeros_beacon_addon.beacon.GapDirection;
import deanxbox.xaeros_beacon_addon.config.BeaconClientConfig;
import deanxbox.xaeros_beacon_addon.mixin.client.DropDownWidgetAccessor;
import deanxbox.xaeros_beacon_addon.overlay.BeaconOverlay;
import deanxbox.xaeros_beacon_addon.overlay.BeaconOverlaySource;
import deanxbox.xaeros_beacon_addon.overlay.BeaconOverlayState;
import deanxbox.xaeros_beacon_addon.overlay.MinimapCompat;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import xaero.map.gui.GuiMap;
import xaero.map.gui.MapTileSelection;
import xaero.map.gui.dropdown.rightclick.GuiRightClickMenu;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

/**
 * Beacon UI for Xaero's GuiMap. GuiMap is too big to mix into: Fabric Loader 0.20's ASM frame
 * limit ("Too many operations") crashes any transform of it, so we reach its fields by reflection.
 */
public final class GuiMapBeaconUi {
    private static Field f(String name) {
        try {
            Field field = GuiMap.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unsupported Xaero's World Map version: GuiMap." + name, e);
        }
    }

    private static final Field RIGHT_CLICK_X = f("rightClickX");
    private static final Field RIGHT_CLICK_Z = f("rightClickZ");
    private static final Field RIGHT_CLICK_DIM = f("rightClickDim");
    private static final Field MAP_TILE_SELECTION = f("mapTileSelection");
    private static final Field LAST_VIEWED_DIM = f("lastViewedDimensionId");
    private static final Field RIGHT_CLICK_MENU = f("rightClickMenu");

    private static final double MIN_LABEL_PIXELS_PER_BLOCK = 0.5D;

    private GuiMapBeaconUi() {
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Field field, GuiMap guiMap) {
        try {
            return (T) field.get(guiMap);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int getInt(Field field, GuiMap guiMap) {
        try {
            return field.getInt(guiMap);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof GuiMap guiMap) {
                ScreenEvents.afterExtract(screen).register((s, graphics, mx, my, dt) -> renderBeaconUi(guiMap, graphics));
            }
        });
    }

    public static void addOptions(GuiMap guiMap, ArrayList<RightClickOption> options) {
        int rightClickX = getInt(RIGHT_CLICK_X, guiMap);
        int rightClickZ = getInt(RIGHT_CLICK_Z, guiMap);
        MapTileSelection mapTileSelection = get(MAP_TILE_SELECTION, guiMap);
        ResourceKey<Level> dimension = get(RIGHT_CLICK_DIM, guiMap);
        if (dimension == null) {
            return;
        }

        BeaconOverlayState state = BeaconOverlayState.getInstance();
        int nextIndex = options.size();

        options.add(new BeaconRightClickOption("Place Beacon", nextIndex++, guiMap, screen ->
            state.placeManualBeacon(dimension, rightClickX, rightClickZ, state.getDefaultManualTier())
        ));

        BeaconOverlay clickedOverlay = state.findOverlayAt(dimension, rightClickX, rightClickZ);
        BeaconOverlay clickedBeacon = state.findManualBeaconAt(dimension, rightClickX, rightClickZ);
        if (clickedBeacon != null) {
            options.add(new BeaconRightClickOption("Set Beacon Tier", nextIndex++, guiMap, screen -> {
                GuiRightClickMenu old = get(RIGHT_CLICK_MENU, guiMap);
                GuiRightClickMenu menu = GuiRightClickMenu.getMenu(new BeaconTierMenu(clickedBeacon, state), guiMap, old.getX(), old.getY(), 150);
                try {
                    RIGHT_CLICK_MENU.set(guiMap, menu);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
                ((DropDownWidgetAccessor) menu).setSelected(clickedBeacon.tier().ordinal());
            }));
            options.add(new BeaconRightClickOption("Remove Beacon Preview", nextIndex++, guiMap, screen ->
                state.removeManualBeacon(clickedBeacon)
            ));
        }

        if (hasDraggedSelection(mapTileSelection)) {
            BlockArea selectedArea = selectedArea(mapTileSelection);
            BeaconTier selectedPlanTier = state.getSelectedPlanTier();
            BeaconPlanSnapMode selectedSnapMode = state.getSelectedPlanSnapMode();
            BeaconPlanPreference selectedPreference = state.getSelectedPlanPreference();
            BeaconPlacementPlan plannedLayout = BeaconPlacementSolver.solve(selectedArea, selectedPlanTier, selectedPreference, selectedSnapMode);

            options.add(inactiveInfoOption("Plan: T" + selectedPlanTier.tier() + " | " + shortSnapMode(selectedSnapMode) + " | " + shortPreference(selectedPreference), nextIndex++, guiMap));
            if (selectedPlanTier != BeaconTier.max()) {
                BeaconPlacementPlan maxTierPlan = BeaconPlacementSolver.solve(selectedArea, BeaconTier.max(), selectedPreference, selectedSnapMode);
                options.add(inactiveInfoOption("Max tier would use " + maxTierPlan.beaconCount() + " beacons", nextIndex++, guiMap));
                options.add(new BeaconRightClickOption("Use Max Tier", nextIndex++, guiMap, screen ->
                    updatePlanningTier(state, BeaconTier.max())
                ));
            }
            for (BeaconPlanPreference preference : BeaconPlanPreference.values()) {
                if (preference == selectedPreference) {
                    continue;
                }
                BeaconPlanPreference preferenceChoice = preference;
                options.add(new BeaconRightClickOption("Use " + shortPreference(preference), nextIndex++, guiMap, screen ->
                    state.setSelectedPlanPreference(preferenceChoice)
                ));
            }
            options.add(new BeaconRightClickOption("Cycle Planning Tier (T" + selectedPlanTier.tier() + ")", nextIndex++, guiMap, screen ->
                updatePlanningTier(state, nextTier(selectedPlanTier))
            ));
            options.add(new BeaconRightClickOption("Toggle Planning Grid", nextIndex++, guiMap, screen ->
                state.setSelectedPlanSnapMode(nextSnapMode(selectedSnapMode))
            ));
            options.add(new BeaconRightClickOption("Create Plan (T" + selectedPlanTier.tier() + ")", nextIndex++, guiMap, screen ->
                state.setPlan(dimension, plannedLayout)
            ));
            options.add(inactiveInfoOption(shortPlanMetrics(plannedLayout), nextIndex++, guiMap));
        }

        BeaconPlacementPlan currentPlan = state.getPlan(dimension);
        if (currentPlan != null && clickedOverlay != null && clickedOverlay.source() == BeaconOverlaySource.PLAN) {
            options.add(new BeaconRightClickOption(togglePlanLabel(currentPlan), nextIndex++, guiMap, screen ->
                state.setPlan(dimension, toggledPlan(currentPlan))
            ));
            if (state.canAdjustPlanGaps(dimension)) {
                for (GapDirection direction : GapDirection.values()) {
                    GapDirection selectedDirection = direction;
                    options.add(new BeaconRightClickOption(direction.menuLabel(), nextIndex++, guiMap, screen ->
                        state.setPlan(dimension, BeaconPlacementSolver.prioritizeGapDirection(currentPlan, selectedDirection))
                    ));
                }
            }
            if (MinimapCompat.isAvailable()) {
                options.add(new BeaconRightClickOption("Set Temporary Waypoints", nextIndex++, guiMap, screen ->
                    MinimapCompat.createPlanTemporaryWaypoints()
                ));
            }
            options.add(new BeaconRightClickOption("Copy Plan Coordinates", nextIndex++, guiMap, screen ->
                copyPlanToClipboard(currentPlan)
            ));
            options.add(new BeaconRightClickOption("Send Plan To Chat", nextIndex++, guiMap, screen ->
                sendPlanToChat(currentPlan)
            ));
            options.add(inactiveInfoOption(planSummary(currentPlan), nextIndex++, guiMap));
            options.add(inactiveInfoOption(blockSummary(currentPlan), nextIndex++, guiMap));
        }

        if (state.hasManualBeacons(dimension)) {
            options.add(new BeaconRightClickOption("Clear Beacon Previews", nextIndex++, guiMap, screen ->
                state.clearManualBeacons(dimension)
            ));
        }

        if (state.hasPlan(dimension)) {
            options.add(new BeaconRightClickOption("Clear Placement Plan", nextIndex++, guiMap, screen ->
                state.clearPlan()
            ));
        }
    }

    private static void renderBeaconUi(GuiMap guiMap, GuiGraphicsExtractor guiGraphics) {
        ResourceKey<Level> dimension = get(LAST_VIEWED_DIM, guiMap);
        if (dimension == null) {
            return;
        }

        BeaconPlacementPlan plan = BeaconOverlayState.getInstance().getPlan(dimension);
        if (plan == null) {
            return;
        }

        renderPlanStatsPanel(guiGraphics, plan, dimension);
    }

    private static void renderPlanStatsPanel(GuiGraphicsExtractor guiGraphics, BeaconPlacementPlan plan, ResourceKey<Level> dimension) {
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        BeaconOverlayState state = BeaconOverlayState.getInstance();
        BeaconClientConfig config = BeaconClientConfig.get();
        List<String> lines = new ArrayList<>();
        lines.add("Beacon Plan");
        lines.add(plan.preference().displayName() + " | " + plan.snapMode().displayName());
        lines.add("Tier " + plan.tier().tier() + " | Coverage " + coverageText(plan));
        lines.add(plan.beaconCount() + " beacons | " + plan.totalPyramidBlocks() + " blocks");
        lines.add(plan.stackBreakdown());
        if (state.canAdjustPlanGaps(dimension)) {
            lines.add("Right-click plan to move gaps");
        }

        if (config.ui.showPlanLabels) {
            List<String> placementLines = BeaconPlanExport.numberedPlacementLines(plan, 6);
            lines.addAll(placementLines);
            if (plan.beaconCount() > placementLines.size()) {
                lines.add("+" + (plan.beaconCount() - placementLines.size()) + " more placements");
            }
        }

        int width = 0;
        for (String line : lines) {
            width = Math.max(width, font.width(line));
        }

        int x = 8;
        int y = 8;
        int lineHeight = 10;
        int panelWidth = width + 12;
        int panelHeight = lines.size() * lineHeight + 8;
        guiGraphics.fill(x, y, x + panelWidth, y + panelHeight, 0xB0161A21);
        guiGraphics.fill(x, y, x + panelWidth, y + 1, 0xFF7FD8F6);
        guiGraphics.fill(x, y + panelHeight - 1, x + panelWidth, y + panelHeight, 0xFF7FD8F6);
        guiGraphics.fill(x, y, x + 1, y + panelHeight, 0xFF7FD8F6);
        guiGraphics.fill(x + panelWidth - 1, y, x + panelWidth, y + panelHeight, 0xFF7FD8F6);

        int lineY = y + 4;
        for (int index = 0; index < lines.size(); index++) {
            int color = index == 0 ? 0xFFF7FBFF : 0xFFDCE7EF;
            guiGraphics.text(font, lines.get(index), x + 6, lineY, color, false);
            lineY += lineHeight;
        }
    }

    private static BeaconRightClickOption inactiveInfoOption(String label, int index, GuiMap guiMap) {
        return (BeaconRightClickOption) new BeaconRightClickOption(label, index, guiMap, screen -> { }).setActive(false);
    }

    private static void copyPlanToClipboard(BeaconPlacementPlan plan) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.keyboardHandler.setClipboard(BeaconPlanExport.toClipboardText(plan));
        if (minecraft.player != null) {
            minecraft.player.sendSystemMessage(Component.literal("Copied beacon plan to clipboard."));
        }
    }

    private static void sendPlanToChat(BeaconPlacementPlan plan) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }
        minecraft.player.sendSystemMessage(Component.literal(plan.preference().displayName() + " | " + plan.snapMode().displayName()));
        minecraft.player.sendSystemMessage(Component.literal("Tier " + plan.tier().tier() + " | " + plan.beaconCount() + " beacons | " + coverageText(plan)));
        for (String line : BeaconPlanExport.numberedPlacementLines(plan)) {
            minecraft.player.sendSystemMessage(Component.literal(line));
        }
    }

    private static String shortPreference(BeaconPlanPreference preference) {
        return switch (preference) {
            case FULL_AREA -> "Full Coverage";
            case MINIMIZE_BEACONS -> "Minimize Beacons";
            case HEX_OPTIMAL -> "Hex-Optimal";
        };
    }

    private static String shortSnapMode(BeaconPlanSnapMode snapMode) {
        return snapMode == BeaconPlanSnapMode.FREE ? "Free" : "Chunk";
    }

    private static String shortPlanMetrics(BeaconPlacementPlan plan) {
        return plan.beaconCount() + " beacons | " + safeCoverageText(plan);
    }

    private static String togglePlanLabel(BeaconPlacementPlan plan) {
        return "Switch To " + shortPreference(plan.preference().next());
    }

    private static BeaconPlacementPlan toggledPlan(BeaconPlacementPlan plan) {
        return BeaconPlacementSolver.solve(plan.targetArea(), plan.tier(), plan.preference().next(), plan.snapMode());
    }

    private static String planSummary(BeaconPlacementPlan plan) {
        return shortPreference(plan.preference()) + " | " + shortSnapMode(plan.snapMode()) + " | " + plan.beaconCount() + " beacons";
    }

    private static String blockSummary(BeaconPlacementPlan plan) {
        return safeCoverageText(plan) + " coverage | " + plan.stackBreakdown();
    }

    private static String coverageText(BeaconPlacementPlan plan) {
        return String.format(Locale.ROOT, "%.1f%%", plan.coverageRatio() * 100.0D);
    }

    private static String safeCoverageText(BeaconPlacementPlan plan) {
        return String.format(Locale.ROOT, "%.1f pct", plan.coverageRatio() * 100.0D);
    }

    private static void updatePlanningTier(BeaconOverlayState state, BeaconTier tier) {
        state.setSelectedPlanTier(tier);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.sendSystemMessage(Component.literal("Planning tier set to T" + tier.tier() + "."));
        }
    }

    private static BeaconTier nextTier(BeaconTier currentTier) {
        return switch (currentTier) {
            case FOUR -> BeaconTier.THREE;
            case THREE -> BeaconTier.TWO;
            case TWO -> BeaconTier.ONE;
            case ONE -> BeaconTier.FOUR;
        };
    }

    private static BeaconPlanSnapMode nextSnapMode(BeaconPlanSnapMode currentMode) {
        return currentMode == BeaconPlanSnapMode.FREE ? BeaconPlanSnapMode.CHUNK_GRID : BeaconPlanSnapMode.FREE;
    }

    private static boolean hasDraggedSelection(MapTileSelection mapTileSelection) {
        return mapTileSelection != null
            && (mapTileSelection.getStartX() != mapTileSelection.getEndX()
            || mapTileSelection.getStartZ() != mapTileSelection.getEndZ());
    }

    private static BlockArea selectedArea(MapTileSelection mapTileSelection) {
        int minX = mapTileSelection.getLeft() << 4;
        int maxX = ((mapTileSelection.getRight() + 1) << 4) - 1;
        int minZ = mapTileSelection.getTop() << 4;
        int maxZ = ((mapTileSelection.getBottom() + 1) << 4) - 1;
        return new BlockArea(minX, minZ, maxX, maxZ);
    }
}



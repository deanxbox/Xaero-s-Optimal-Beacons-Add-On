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
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import xaero.map.gui.GuiMap;
import xaero.map.gui.MapTileSelection;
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

    private static final Field RIGHT_CLICK_DIM = f("rightClickDim");
    private static final Field MAP_TILE_SELECTION = f("mapTileSelection");
    private static final Field LAST_VIEWED_DIM = f("lastViewedDimensionId");
    private static final Field RIGHT_CLICK_MENU = f("rightClickMenu");
    private static final Field CAMERA_X = f("cameraX");
    private static final Field CAMERA_Z = f("cameraZ");
    private static final Field SCALE = f("scale");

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
                endDrag();
                registerResize(guiMap, screen);
                ScreenEvents.remove(screen).register(s -> endDrag()); // closed mid-drag: the release goes elsewhere
                ScreenEvents.afterExtract(screen).register((s, graphics) -> {
                    var mh = Minecraft.getInstance().mouseHandler;
                    var win2 = Minecraft.getInstance().getWindow();
                    renderBeaconUi(guiMap, graphics, (int) mh.getScaledXPos(win2), (int) mh.getScaledYPos(win2));
                });
            }
        });
    }

    public static void addOptions(GuiMap guiMap, ArrayList<RightClickOption> options) {
        ResourceKey<Level> dimension = get(RIGHT_CLICK_DIM, guiMap);
        if (dimension == null) {
            return;
        }

        BeaconOverlayState state = BeaconOverlayState.getInstance();
        int nextIndex = options.size();

        MapTileSelection mapTileSelection = get(MAP_TILE_SELECTION, guiMap);
        if (hasDraggedSelection(mapTileSelection)) {
            BeaconTier tier = state.getSelectedPlanTier();
            BeaconPlacementPlan plan = BeaconPlacementSolver.solve(selectedArea(mapTileSelection), tier, state.getSelectedPlanPreference(), state.getSelectedPlanSnapMode());
            options.add(new BeaconRightClickOption("Create Plan (T" + tier.tier() + ")", nextIndex++, guiMap, screen ->
                state.setPlan(dimension, plan)
            ));
        }

        if (state.hasPlan(dimension)) {
            options.add(new BeaconRightClickOption("Clear Placement Plan", nextIndex++, guiMap, screen ->
                state.clearPlan()
            ));
        }
    }

    // ---- Desktop-style resizing of the plan rectangle: drag an edge or corner. ----

    private static final int HANDLE_PX = 5;
    private static final int L = 1, R = 2, T = 4, B = 8, MOVE = 16;
    private static double grabOffX, grabOffZ;
    private static BeaconPlacementPlan dragPlan;
    private static int dragSides;
    private static void requestResizeCursor(GuiGraphicsExtractor g, int sides) {
        if (sides == 0) {
            return;
        }
        boolean h = (sides & (L | R | MOVE)) != 0;
        boolean v = (sides & (T | B | MOVE)) != 0;
        g.requestCursor(h && v ? com.mojang.blaze3d.platform.cursor.CursorTypes.RESIZE_ALL
            : h ? com.mojang.blaze3d.platform.cursor.CursorTypes.RESIZE_EW
            : com.mojang.blaze3d.platform.cursor.CursorTypes.RESIZE_NS);
    }

    private static final int LEFT_BUTTON = 1; // Xaero's 26.3 GuiMap.mouseClicked treats button 1 as left and 3 as right

    private static double guiScale() {
        return Minecraft.getInstance().getWindow().getGuiScale();
    }

    private static double toGuiX(GuiMap g, int blockX) {
        Minecraft mc = Minecraft.getInstance();
        return (mc.getWindow().getWidth() / 2.0D + (blockX - getDouble(CAMERA_X, g)) * getDouble(SCALE, g)) / guiScale();
    }

    private static double toGuiZ(GuiMap g, int blockZ) {
        Minecraft mc = Minecraft.getInstance();
        return (mc.getWindow().getHeight() / 2.0D + (blockZ - getDouble(CAMERA_Z, g)) * getDouble(SCALE, g)) / guiScale();
    }

    private static int toBlockX(GuiMap g, double guiX) {
        return (int) Math.floor((guiX * guiScale() - Minecraft.getInstance().getWindow().getWidth() / 2.0D) / getDouble(SCALE, g) + getDouble(CAMERA_X, g));
    }

    private static int toBlockZ(GuiMap g, double guiZ) {
        return (int) Math.floor((guiZ * guiScale() - Minecraft.getInstance().getWindow().getHeight() / 2.0D) / getDouble(SCALE, g) + getDouble(CAMERA_Z, g));
    }

    private static double getDouble(Field field, GuiMap guiMap) {
        try {
            return field.getDouble(guiMap);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Which edges of the plan rectangle lie under the pointer (0 = none). */
    private static int hitSides(GuiMap g, BlockArea area, double mx, double my) {
        double left = toGuiX(g, area.minX());
        double right = toGuiX(g, area.maxX() + 1);
        double top = toGuiZ(g, area.minZ());
        double bottom = toGuiZ(g, area.maxZ() + 1);
        if (mx < left - HANDLE_PX || mx > right + HANDLE_PX || my < top - HANDLE_PX || my > bottom + HANDLE_PX) {
            return 0;
        }
        int sides = 0;
        boolean roomForMove = right - left > 3 * HANDLE_PX && bottom - top > 3 * HANDLE_PX; // else the centre would swallow the edges
        if (roomForMove && Math.abs(mx - (left + right) / 2.0) <= HANDLE_PX && Math.abs(my - (top + bottom) / 2.0) <= HANDLE_PX) {
            return MOVE;
        }
        double dl = Math.abs(mx - left), dr = Math.abs(mx - right), dt = Math.abs(my - top), db = Math.abs(my - bottom);
        if (Math.min(dl, dr) <= HANDLE_PX) sides |= dl <= dr ? L : R; // nearest edge wins on tiny plans
        if (Math.min(dt, db) <= HANDLE_PX) sides |= dt <= db ? T : B;
        return sides;
    }

    private static void registerResize(GuiMap guiMap, net.minecraft.client.gui.screens.Screen screen) {
        ScreenMouseEvents.allowMouseClick(screen).register((s, ev) -> {
            ResourceKey<Level> dim = get(LAST_VIEWED_DIM, guiMap);
            BlockArea area = planArea(dim);
            if (ev.button() != LEFT_BUTTON || area == null || menuOpen(guiMap)) {
                return true;
            }
            dragSides = hitSides(guiMap, area, ev.x(), ev.y());
            if (dragSides != 0) {
                double bx = toBlockExact(guiMap, ev.x(), true), bz = toBlockExact(guiMap, ev.y(), false);
                dragPlan = BeaconOverlayState.getInstance().getPlan(dim);
                BeaconOverlayState.getInstance().beginPlanDrag();
                grabOffX = dragSides == MOVE ? bx : ((dragSides & L) != 0 ? area.minX() : area.maxX() + 1) - bx;
                grabOffZ = dragSides == MOVE ? bz : ((dragSides & T) != 0 ? area.minZ() : area.maxZ() + 1) - bz;
            }
            return dragSides == 0; // swallow the click so the map doesn't pan or start a new selection
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((s, ev) -> {
            if (ev.button() == LEFT_BUTTON && dragSides != 0) {
                ResourceKey<Level> dim = get(LAST_VIEWED_DIM, guiMap);
                if (dim != null) {
                    updateResize(guiMap, dim, ev.x(), ev.y()); // commit where the pointer really was, not the last rendered frame
                }
                endDrag();
                return false;
            }
            return true;
        });
    }

    private static boolean menuOpen(GuiMap guiMap) {
        return get(RIGHT_CLICK_MENU, guiMap) != null;
    }

    private static BlockArea planArea(ResourceKey<Level> dim) {
        if (dim == null) {
            return null;
        }
        BeaconPlacementPlan plan = BeaconOverlayState.getInstance().getPlan(dim);
        return plan == null ? null : plan.targetArea();
    }

    private static int roundBlock(double v) {
        return (int) Math.round(v);
    }

    private static void updateResize(GuiMap guiMap, ResourceKey<Level> dim, double mx, double my) {
        if (dragSides == 0 || dragPlan == null) {
            return;
        }
        // Always derived from the plan as it was when grabbed, so holding still never changes anything.
        BlockArea a = dragPlan.targetArea();
        double bx = toBlockExact(guiMap, mx, true), bz = toBlockExact(guiMap, my, false);
        BeaconPlacementPlan next;
        if (dragSides == MOVE) {
            // Rigid shift: same beacon layout, no re-solve.
            next = shifted(dragPlan, roundBlock(bx - grabOffX), roundBlock(bz - grabOffZ));
        } else {
            int minX = a.minX(), maxX = a.maxX() + 1, minZ = a.minZ(), maxZ = a.maxZ() + 1; // edges, exclusive max
            if ((dragSides & L) != 0) minX = Math.min(roundBlock(bx + grabOffX), maxX - 16);
            if ((dragSides & R) != 0) maxX = Math.max(roundBlock(bx + grabOffX), minX + 16);
            if ((dragSides & T) != 0) minZ = Math.min(roundBlock(bz + grabOffZ), maxZ - 16);
            if ((dragSides & B) != 0) maxZ = Math.max(roundBlock(bz + grabOffZ), minZ + 16);
            BlockArea target = new BlockArea(minX, minZ, maxX - 1, maxZ - 1);
            BeaconPlacementPlan cur = BeaconOverlayState.getInstance().getPlan(dim);
            if (cur != null && cur.targetArea().equals(target)) {
                return; // pointer moved but the edge did not: skip the solve
            }
            next = target.equals(a) ? dragPlan : BeaconPlacementSolver.solve(target, dragPlan.tier(), dragPlan.preference(), dragPlan.snapMode());
        }
        BeaconPlacementPlan current = BeaconOverlayState.getInstance().getPlan(dim);
        if (current == null || !current.targetArea().equals(next.targetArea())) {
            BeaconOverlayState.getInstance().updatePlanLive(dim, next);
        }
    }

    /** Rigid shift of area and beacons together; coverage is unchanged by a pure translation. */
    private static BeaconPlacementPlan shifted(BeaconPlacementPlan p, int dx, int dz) {
        BlockArea a = p.targetArea();
        List<BeaconPlacement> moved = new ArrayList<>();
        for (BeaconPlacement b : p.placements()) {
            moved.add(new BeaconPlacement(b.x() + dx, b.z() + dz, b.tier()));
        }
        return new BeaconPlacementPlan(new BlockArea(a.minX() + dx, a.minZ() + dz, a.maxX() + dx, a.maxZ() + dz),
            p.tier(), p.preference(), p.snapMode(), p.coverageRatio(), moved);
    }

    private static void endDrag() {
        dragSides = 0;
        dragPlan = null;
        BeaconOverlayState.getInstance().endPlanDrag();
    }

    /** Coverage heatmap drawn straight from the plan, one rectangle per uniform cell: instant, unlike Xaero's cached tiles. */
    private static void renderLiveHeatmap(GuiMap g, GuiGraphicsExtractor gg, BeaconPlacementPlan plan) {
        if (!BeaconClientConfig.get().ui.showHeatmap) {
            return;
        }
        BlockArea a = plan.targetArea();
        var colors = BeaconClientConfig.get().colors;
        if (heatPlan != plan) {
            buildHeatGrid(plan);
        }
        Integer[] xa = heatXs, za = heatZs;
        var win = Minecraft.getInstance().getWindow();
        int w = win.getGuiScaledWidth(), h = win.getGuiScaledHeight();
        for (int i = 0; i + 1 < xa.length; i++) {
            for (int j = 0; j + 1 < za.length; j++) {
                int x0 = (int) toGuiX(g, xa[i]), y0 = (int) toGuiZ(g, za[j]), x1 = (int) toGuiX(g, xa[i + 1]), y1 = (int) toGuiZ(g, za[j + 1]);
                if (x1 < 0 || y1 < 0 || x0 > w || y0 > h) {
                    continue; // off-screen
                }
                if (x1 == x0 || y1 == y0) {
                    continue; // sub-pixel cell
                }
                int n = heatCounts[i][j];
                int rgba = n == 0 ? 0 : n == 1 ? colors.planCovered : n == 2 ? colors.planOverlap : colors.planHeavyOverlap;
                if (rgba != 0) {
                    gg.fill(x0, y0, x1, y1, (rgba >>> 8) | (rgba << 24)); // config is RGBA, fill wants ARGB
                }
            }
        }
    }

    // Grid of uniform-coverage cells, rebuilt only when the plan instance changes (not every frame).
    private static BeaconPlacementPlan heatPlan;
    private static Integer[] heatXs, heatZs;
    private static int[][] heatCounts;

    private static void buildHeatGrid(BeaconPlacementPlan plan) {
        BlockArea a = plan.targetArea();
        java.util.TreeSet<Integer> xs = new java.util.TreeSet<>(List.of(a.minX(), a.maxX() + 1));
        java.util.TreeSet<Integer> zs = new java.util.TreeSet<>(List.of(a.minZ(), a.maxZ() + 1));
        for (BeaconPlacement p : plan.placements()) {
            int r = p.tier().horizontalRadius();
            xs.add(Math.max(a.minX(), Math.min(a.maxX() + 1, p.x() - r)));
            xs.add(Math.max(a.minX(), Math.min(a.maxX() + 1, p.x() + r + 1)));
            zs.add(Math.max(a.minZ(), Math.min(a.maxZ() + 1, p.z() - r)));
            zs.add(Math.max(a.minZ(), Math.min(a.maxZ() + 1, p.z() + r + 1)));
        }
        heatXs = xs.toArray(new Integer[0]);
        heatZs = zs.toArray(new Integer[0]);
        heatCounts = new int[heatXs.length][heatZs.length];
        // 2D difference array: O(placements * log(cells) + cells) instead of cells * placements.
        for (BeaconPlacement p : plan.placements()) {
            int r = p.tier().horizontalRadius();
            int i0 = java.util.Arrays.binarySearch(heatXs, Math.max(a.minX(), p.x() - r));
            int i1 = java.util.Arrays.binarySearch(heatXs, Math.min(a.maxX() + 1, p.x() + r + 1));
            int j0 = java.util.Arrays.binarySearch(heatZs, Math.max(a.minZ(), p.z() - r));
            int j1 = java.util.Arrays.binarySearch(heatZs, Math.min(a.maxZ() + 1, p.z() + r + 1));
            if (i0 >= i1 || j0 >= j1) {
                continue;
            }
            heatCounts[i0][j0]++;
            heatCounts[i1][j0]--;
            heatCounts[i0][j1]--;
            heatCounts[i1][j1]++;
        }
        for (int i = 0; i < heatXs.length; i++) {
            for (int j = 0; j < heatZs.length; j++) {
                heatCounts[i][j] += (i > 0 ? heatCounts[i - 1][j] : 0) + (j > 0 ? heatCounts[i][j - 1] : 0) - (i > 0 && j > 0 ? heatCounts[i - 1][j - 1] : 0);
            }
        }
        heatPlan = plan;
    }

    private static double toBlockExact(GuiMap g, double gui, boolean x) {
        Minecraft mc = Minecraft.getInstance();
        return (gui * guiScale() - (x ? mc.getWindow().getWidth() : mc.getWindow().getHeight()) / 2.0D) / getDouble(SCALE, g)
            + getDouble(x ? CAMERA_X : CAMERA_Z, g);
    }

    private static void renderBeaconIcons(GuiMap g, GuiGraphicsExtractor gg, BeaconPlacementPlan plan) {
        if (getDouble(SCALE, g) / guiScale() < MIN_LABEL_PIXELS_PER_BLOCK) {
            return; // zoomed too far out: icons would pile up
        }
        var window = Minecraft.getInstance().getWindow();
        net.minecraft.world.item.ItemStack beacon = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BEACON);
        for (var p : plan.placements()) {
            int x = (int) toGuiX(g, p.x()) - 8, y = (int) toGuiZ(g, p.z()) - 8;
            if (x > -16 && y > -16 && x < window.getGuiScaledWidth() && y < window.getGuiScaledHeight()) {
                gg.fakeItem(beacon, x, y);
            }
        }
    }

    private static void renderHandles(GuiMap g, GuiGraphicsExtractor gg, BlockArea area, double mx, double my) {
        int left = (int) toGuiX(g, area.minX());
        int right = (int) toGuiX(g, area.maxX() + 1);
        int top = (int) toGuiZ(g, area.minZ());
        int bottom = (int) toGuiZ(g, area.maxZ() + 1);
        int color = 0xFFF7FBFF;
        gg.fill(left, top, right, top + 1, color);
        gg.fill(left, bottom - 1, right, bottom, color);
        gg.fill(left, top, left + 1, bottom, color);
        gg.fill(right - 1, top, right, bottom, color);
        int midX = (left + right) / 2;
        int midY = (top + bottom) / 2;
        int[] xs = {left, midX, right};
        int[] ys = {top, midY, bottom};
        boolean roomForMove = right - left > 3 * HANDLE_PX && bottom - top > 3 * HANDLE_PX; // matches hitSides
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 3; j++) {
                if (i == 1 && j == 1 && !roomForMove) {
                    continue;
                }
                gg.fill(xs[i] - 2, ys[j] - 2, xs[i] + 3, ys[j] + 3, color);
                gg.fill(xs[i] - 1, ys[j] - 1, xs[i] + 2, ys[j] + 2, 0xFF161A21);
                if (i == 1 && j == 1) {
                    gg.fill(xs[i] - 5, ys[j], xs[i] + 6, ys[j] + 1, color); // centre: a plus marks it as the move handle
                    gg.fill(xs[i], ys[j] - 5, xs[i] + 1, ys[j] + 6, color);
                    gg.fill(xs[i] - 2, ys[j] - 2, xs[i] + 3, ys[j] + 3, color);
                    gg.fill(xs[i] - 1, ys[j] - 1, xs[i] + 2, ys[j] + 2, 0xFF161A21);
                }
            }
        }
    }

    private static void renderBeaconUi(GuiMap guiMap, GuiGraphicsExtractor guiGraphics, int mouseX, int mouseY) {
        if (dragSides != 0 && !Minecraft.getInstance().isWindowActive()) {
            endDrag(); // focus lost, so the release will never arrive (alt-tab)
        }
        ResourceKey<Level> dimension = get(LAST_VIEWED_DIM, guiMap);
        if (dimension == null) {
            endDrag();
            return;
        }

        BeaconPlacementPlan plan = BeaconOverlayState.getInstance().getPlan(dimension);
        if (plan == null) {
            endDrag();
            return;
        }

        if (menuOpen(guiMap)) {
            endDrag();
            return; // Xaero's dropdown is drawn first; drawing here would paint over it
        }
        if (dragSides != 0) {
            var mc = Minecraft.getInstance(); // render coords are truncated; use the same scaling as the press/release events
            var win = mc.getWindow();
            updateResize(guiMap, dimension, mc.mouseHandler.getScaledXPos(win),
                mc.mouseHandler.getScaledYPos(win)); // ended by the release event
            plan = BeaconOverlayState.getInstance().getPlan(dimension);
        }
        if (BeaconOverlayState.getInstance().isPlanLive()) {
            renderLiveHeatmap(guiMap, guiGraphics, plan);
        }
        renderBeaconIcons(guiMap, guiGraphics, plan);
        renderHandles(guiMap, guiGraphics, plan.targetArea(), mouseX, mouseY);
        BlockArea area = plan.targetArea();
        requestResizeCursor(guiGraphics, dragSides != 0 ? dragSides : hitSides(guiMap, area, mouseX, mouseY));
        boolean hovering = dragSides != 0
            || hitSides(guiMap, area, mouseX, mouseY) != 0
            || area.containsBlock(toBlockX(guiMap, mouseX), toBlockZ(guiMap, mouseY));
        if (hovering) {
            renderPlanStatsPanel(guiGraphics, plan, dimension);
        }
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

    private static String coverageText(BeaconPlacementPlan plan) {
        return String.format(Locale.ROOT, "%.1f%%", plan.coverageRatio() * 100.0D);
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








package deanxbox.xaeros_beacon_addon.gametest;

import deanxbox.xaeros_beacon_addon.beacon.BeaconPlacementPlan;
import deanxbox.xaeros_beacon_addon.beacon.BlockArea;
import deanxbox.xaeros_beacon_addon.overlay.BeaconOverlayState;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import xaero.map.WorldMapSession;
import xaero.map.gui.GuiMap;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

/** Drives Xaero's real GuiMap: create a plan by drag + right-click, then resize it by its edges. */
public final class MapUiGameTest implements FabricClientGameTest {
    // Xaero's 26.2 GuiMap: button 0 is left (select/drag), 1 is right (menu).
    private static final int LEFT = 0, RIGHT = 1;
    private static final String[] GUIMAP_FIELDS = {"rightClickX", "rightClickZ", "rightClickDim", "mapTileSelection",
        "lastViewedDimensionId", "rightClickMenu", "cameraX", "cameraZ", "scale"};

    @Override
    public void runTest(ClientGameTestContext ctx) {
        for (String name : GUIMAP_FIELDS) {
            field(GuiMap.class, name); // fails loudly when a Xaero update renames a field we reflect on
        }
        BeaconOverlayState.getInstance().clearPlan();

        // Closing the world deadlocks (render thread joins the server in halt() while the server waits at the gametest phase barrier; seen even without opening the map),
        // so finish by halting the JVM: 0 = all assertions passed, 1 = failed.
        TestSingleplayerContext sp = ctx.worldBuilder().create();
        {
            try {
            ctx.waitTicks(20);
            ctx.runOnClient(mc -> mc.gui.setScreen(new GuiMap(null, null,
                WorldMapSession.getCurrentSession().getMapProcessor(), mc.getCameraEntity())));
            ctx.waitForScreen(GuiMap.class);
            ctx.waitTicks(10);
            TestInput in = ctx.getInput();

            // 2. drag-select, then right-click inside -> only "Create Plan".
            in.setCursorPos(px(ctx, 'x', 0), px(ctx, 'z', 0));
            in.holdMouse(LEFT);
            in.setCursorPos(px(ctx, 'x', 64), px(ctx, 'z', 64));
            ctx.waitTicks(2);
            in.releaseMouse(LEFT);
            ctx.waitTicks(2);
            clickAt(ctx, in, RIGHT, px(ctx, 'x', 32), px(ctx, 'z', 32));
            List<String> names = optionNames(ctx);
            assertTrue(names.stream().anyMatch(n -> n.startsWith("Create Plan")), "Create Plan missing: " + names);
            assertTrue(names.stream().noneMatch(n -> n.contains("Clear")), "Clear shown without plan: " + names);
            assertTrue(names.stream().filter(n -> n.contains("Plan") || n.contains("Beacon") || n.contains("Tier")).count() == 1, "extra planning options: " + names);
            runOption(ctx, "Create Plan");
            ctx.waitTicks(3);
            System.out.println("[gt] screen after Create Plan: " + ctx.computeOnClient(mc -> String.valueOf(mc.gui.screen())));
            BlockArea created = area(ctx);
            assertTrue(created != null, "plan not created");
            assertAligned(created);

            // 3. drag the right edge outward.
            dragFrom(ctx, in, px(ctx, 'x', created.maxX() + 1), px(ctx, 'z', (created.minZ() + created.maxZ()) / 2), 32, 0);
            BlockArea wide = area(ctx);

            assertTrue(wide.maxX() > created.maxX() && wide.minX() == created.minX(), "right edge did not resize: " + created + " -> " + wide);

            // 4. drag the bottom-right corner inward.
            dragFrom(ctx, in, px(ctx, 'x', wide.maxX() + 1), px(ctx, 'z', wide.maxZ() + 1), -32, -16);
            BlockArea corner = area(ctx);

            assertTrue(corner.maxX() < wide.maxX() && corner.maxZ() < wide.maxZ(), "corner did not resize: " + wide + " -> " + corner);

            // 4b. holding an edge without moving is a no-op.
            dragFrom(ctx, in, px(ctx, 'x', corner.maxX() + 1), px(ctx, 'z', (corner.minZ() + corner.maxZ()) / 2), 0, 0);
            assertTrue(corner.equals(area(ctx)), "stationary hold changed plan: " + corner + " -> " + area(ctx));

            // 4b2. exactly one block of drag moves the edge exactly one block (block precision, not chunk snapping).
            dragFrom(ctx, in, px(ctx, 'x', corner.maxX() + 1), px(ctx, 'z', (corner.minZ() + corner.maxZ()) / 2), 1, 0);
            BlockArea oneBlock = area(ctx);
            assertTrue(oneBlock.maxX() == corner.maxX() + 1 && oneBlock.minX() == corner.minX(), "1-block drag gave " + corner + " -> " + oneBlock);
            corner = oneBlock;
            assertHeatGridMatchesSolver();

            // 4b4. with the menu open, an edge press must not start a resize.
            clickAt(ctx, in, RIGHT, win(ctx, true, 0.1), win(ctx, false, 0.5)); // left side, so the menu does not cover the plan
            assertTrue(!menuClosed(ctx), "menu did not open");
            System.out.println("[gt] screen before menu-edge drag: " + ctx.computeOnClient(mc -> String.valueOf(mc.gui.screen())) + " menu=" + optionNames(ctx));
            dragFrom(ctx, in, px(ctx, 'x', corner.maxX() + 1), px(ctx, 'z', (corner.minZ() + corner.maxZ()) / 2), 16, 0);
            assertTrue(corner.equals(area(ctx)), "edge drag worked through an open menu: " + corner + " -> " + area(ctx));

            // 4c. centre handle moves the plan rigidly.
            BeaconPlacementPlan before = plan(ctx);
            dragFrom(ctx, in, px(ctx, 'x', (corner.minX() + corner.maxX() + 1) / 2.0), px(ctx, 'z', (corner.minZ() + corner.maxZ() + 1) / 2.0), 32, 16);
            BeaconPlacementPlan after = plan(ctx);
            int dx = after.targetArea().minX() - corner.minX(), dz = after.targetArea().minZ() - corner.minZ();
            assertTrue(dx > 0 && dz > 0, "move did not follow the drag: " + dx + "," + dz);
            assertTrue(after.targetArea().maxX() - after.targetArea().minX() == corner.maxX() - corner.minX(), "move changed size");
            for (int i = 0; i < before.placements().size(); i++) {
                assertTrue(after.placements().get(i).x() == before.placements().get(i).x() + dx
                    && after.placements().get(i).z() == before.placements().get(i).z() + dz, "placement " + i + " not rigidly shifted");
            }
            corner = after.targetArea();
            // 5. dragging past the opposite edge keeps one chunk and never flips.
            dragFrom(ctx, in, px(ctx, 'x', corner.maxX() + 1), px(ctx, 'z', corner.maxZ() + 1), -4000, -4000);
            BlockArea min = area(ctx);
            assertTrue(min.maxX() - min.minX() + 1 >= 16 && min.maxZ() - min.minZ() + 1 >= 16, "flipped/collapsed: " + min);
            assertTrue(min.minX() == corner.minX() && min.minZ() == corner.minZ(), "opposite corner moved: " + min);

            // 5b. closing the map mid-drag must not leave the drag latched (the highlighter would hide the plan).
            in.setCursorPos(px(ctx, 'x', min.maxX() + 1), px(ctx, 'z', min.maxZ() + 1));
            ctx.waitTicks(2);
            in.holdMouse(LEFT);
            ctx.waitTicks(2);
            assertTrue(BeaconOverlayState.getInstance().isPlanDragging(), "drag did not start on the corner");
            ctx.runOnClient(mc -> mc.gui.setScreen(null));
            ctx.waitTicks(3);
            assertTrue(!BeaconOverlayState.getInstance().isPlanDragging(), "drag stuck after closing the map");
            in.releaseMouse(LEFT);
            ctx.runOnClient(mc -> mc.gui.setScreen(new GuiMap(null, null,
                WorldMapSession.getCurrentSession().getMapProcessor(), mc.getCameraEntity())));
            ctx.waitForScreen(GuiMap.class);
            ctx.waitTicks(5);

            // 6. menu with a plan offers Clear.
            clickAt(ctx, in, RIGHT, win(ctx, true, 0.8), win(ctx, false, 0.25));
            assertTrue(optionNames(ctx).stream().anyMatch(n -> n.contains("Clear")), "Clear missing with plan");

            // 7. Clear removes the plan.
            runOption(ctx, "Clear Placement Plan");
            ctx.waitTicks(3);
            assertTrue(area(ctx) == null, "plan not cleared");
            ctx.takeScreenshot("map_after_clear");
            ctx.runOnClient(mc -> mc.gui.setScreen(null)); // close the map before the world, so Xaero stops first
            ctx.waitTicks(5);
            } catch (Throwable t) {
                t.printStackTrace();
                Runtime.getRuntime().halt(1);
            }
        }
        System.out.println("MapUiGameTest: all assertions passed");
        Runtime.getRuntime().halt(0); // halt, not exit: the shutdown hook would hit the same server-stop deadlock
    }

    private static void dragFrom(ClientGameTestContext ctx, TestInput in, double x, double y, double dxPx, double dyPx) {
        in.setCursorPos(x, y);
        ctx.waitTicks(2);
        in.holdMouse(LEFT);
        double k = px(ctx, 'x', 1) - px(ctx, 'x', 0); // deltas are in blocks
        in.moveCursor(dxPx * k, dyPx * k);
        ctx.waitTicks(3);
        in.releaseMouse(LEFT);
        ctx.waitTicks(3);
        assertTrue(!BeaconOverlayState.getInstance().isPlanDragging(), "drag state stuck after release");
    }

    private static void clickAt(ClientGameTestContext ctx, TestInput in, int button, double x, double y) {
        in.setCursorPos(x, y);
        ctx.waitTicks(2);
        in.pressMouse(button);
        ctx.waitTicks(3);
    }

    /** Window-pixel position of a world block on the open map (what the input API expects). */
    private static double px(ClientGameTestContext ctx, char axis, double block) {
        return ctx.computeOnClient(mc -> {
            GuiMap g = (GuiMap) mc.gui.screen();
            boolean x = axis == 'x';
            double cam = getD(g, x ? "cameraX" : "cameraZ");
            int size = x ? mc.getWindow().getWidth() : mc.getWindow().getHeight();
            return size / 2.0D + (block - cam) * getD(g, "scale");
        });
    }

    /** Window-pixel position at a fraction of the window, well away from the plan near the map centre. */
    private static double win(ClientGameTestContext ctx, boolean x, double frac) {
        return ctx.computeOnClient(mc -> frac * (x ? mc.getWindow().getWidth() : mc.getWindow().getHeight()));
    }

    private static List<String> optionNames(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            List<String> out = new ArrayList<>();
            Object menu = get(mc.gui.screen(), "rightClickMenu");
            if (menu != null) {
                for (RightClickOption o : options(menu)) out.add(o.getDisplayName().getString());
            }
            return out;
        });
    }

    private static boolean menuClosed(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> get(mc.gui.screen(), "rightClickMenu") == null);
    }

    /** Invoke the row's action directly rather than guess Xaero's menu pixel layout. */
    private static void runOption(ClientGameTestContext ctx, String prefix) {
        ctx.runOnClient(mc -> {
            for (RightClickOption o : options(get(mc.gui.screen(), "rightClickMenu"))) {
                if (o.getDisplayName().getString().startsWith(prefix)) {
                    o.onAction(mc.gui.screen());
                    ((GuiMap) mc.gui.screen()).closeRightClick(); // Xaero closes the menu itself after a real click
                    return;
                }
            }
            throw new AssertionError("option not found: " + prefix);
        });
    }

    @SuppressWarnings("unchecked")
    private static ArrayList<RightClickOption> options(Object menu) {
        return (ArrayList<RightClickOption>) get(menu, "actionOptions");
    }

    private static BeaconPlacementPlan plan(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            @SuppressWarnings("unchecked")
            ResourceKey<Level> dim = (ResourceKey<Level>) get(mc.gui.screen(), "lastViewedDimensionId");
            return BeaconOverlayState.getInstance().getPlan(dim);
        });
    }

    private static BlockArea area(ClientGameTestContext ctx) {
        return ctx.computeOnClient(mc -> {
            @SuppressWarnings("unchecked")
            ResourceKey<Level> dim = (ResourceKey<Level>) get(mc.gui.screen(), "lastViewedDimensionId");
            BeaconPlacementPlan p = BeaconOverlayState.getInstance().getPlan(dim);
            return p == null ? null : p.targetArea();
        });
    }

    /** The cached live-heatmap grid (difference array) must agree with the solver's per-cell coverage count. */
    @SuppressWarnings("unchecked")
    private static void assertHeatGridMatchesSolver() {
        try {
            Class<?> c = Class.forName("deanxbox.xaeros_beacon_addon.menu.GuiMapBeaconUi");
            BeaconPlacementPlan plan = (BeaconPlacementPlan) field(c, "heatPlan").get(null);
            Integer[] xs = (Integer[]) field(c, "heatXs").get(null), zs = (Integer[]) field(c, "heatZs").get(null);
            int[][] counts = (int[][]) field(c, "heatCounts").get(null);
            assertTrue(plan != null, "live heat grid was never built during the drag");
            for (int i = 0; i + 1 < xs.length; i++) {
                for (int j = 0; j + 1 < zs.length; j++) {
                    int expected = deanxbox.xaeros_beacon_addon.beacon.BeaconPlacementSolver.coverageCount(plan.placements(), xs[i], zs[j]);
                    assertTrue(counts[i][j] == expected, "heat cell " + i + "," + j + " = " + counts[i][j] + " expected " + expected);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void assertAligned(BlockArea a) {
        assertTrue(a.minX() % 16 == 0 && a.minZ() % 16 == 0 && (a.maxX() + 1) % 16 == 0 && (a.maxZ() + 1) % 16 == 0, "not chunk aligned: " + a);
    }

    private static void assertTrue(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static Field field(Class<?> c, String name) {
        try {
            Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("missing " + c.getSimpleName() + "." + name, e);
        }
    }

    private static Object get(Object o, String name) {
        try {
            return field(o instanceof GuiMap ? GuiMap.class : o.getClass(), name).get(o);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static double getD(Object o, String name) {
        return ((Number) get(o, name)).doubleValue();
    }
}

package deanxbox.xaeros_beacon_addon.beacon;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class BeaconPlanExport {
    private static final Comparator<BeaconPlacement> PLACEMENT_ORDER = Comparator
        .comparingInt(BeaconPlacement::z)
        .thenComparingInt(BeaconPlacement::x);

    private BeaconPlanExport() {
    }

    public static List<String> numberedPlacementLines(BeaconPlacementPlan plan) {
        return numberedPlacementLines(plan, Integer.MAX_VALUE);
    }

    public static List<String> numberedPlacementLines(BeaconPlacementPlan plan, int maxLines) {
        List<BeaconPlacement> placements = sortedPlacements(plan);
        int lineCount = Math.min(maxLines, placements.size());
        List<String> lines = new ArrayList<>(lineCount);
        for (int index = 0; index < lineCount; index++) {
            BeaconPlacement placement = placements.get(index);
            lines.add(formatPlacementLine(index + 1, placement));
        }
        return lines;
    }


    public static List<BeaconPlacement> sortedPlacements(BeaconPlacementPlan plan) {
        ArrayList<BeaconPlacement> sorted = new ArrayList<>(plan.placements());
        sorted.sort(PLACEMENT_ORDER);
        return sorted;
    }

    private static String formatPlacementLine(int number, BeaconPlacement placement) {
        return "B" + number + ": " + placement.x() + ", " + placement.z();
    }
}

# 1.4.0

- Reworked the map UI: drag to select, then right-click for just "Create Plan" and "Clear Placement Plan". All other planning options and right-click buttons are gone.
- Created plans can be resized by dragging any edge or corner, block by block (minimum 16 blocks), and moved by dragging the centre handle. The cursor changes over the draggable parts.
- Beacon icons are drawn where beacons will be placed, and uncovered area has no overlay colour.
- The plan stats panel only shows while hovering the plan.
- Dragging is much faster: the heatmap is drawn live and the map overlay refreshes once on release.
- Removed the manual beacon placement, tier submenu and gap-direction controls.
- Added client GameTests for the map UI.
- Added Minecraft 26.4 support (Fabric API 0.169.3, Xaero World Map 1.47.5, Cloth Config 26.4.162, ModMenu 22.0.0-rc.1).

# 1.3.1

- Fixed a startup crash on Fabric Loader 0.20.0 with Xaero's World Map 1.47.x (Mixin transformation of xaero.map.gui.GuiMap failed: Too many operations). The add-on no longer mixes into the very large GuiMap class; the beacon right-click options and plan panel are now added through a small hook and Fabric screen events.

# 1.3.0

- Bumped Minecraft version to 26.3 (Fabric API 0.160.5, Xaero World Map 1.46.2, Cloth Config 26.3.158, ModMenu 21.0.0-beta.1).
- Replaced the flat "Set Beacon Tier 1/2/3/4" right-click options with a single "Set Beacon Tier" entry that opens a submenu to pick the tier.
- Fixed the tier submenu always highlighting "Tier 1" in yellow instead of the beacon's actual tier.
- Fixed chunk-grid beacon placement snapping to the wrong chunk column for beacons at negative world coordinates.

# 1.3.1

- Fixed a startup crash on Fabric Loader 0.20.0 with Xaero's World Map 1.47.x (Mixin transformation of xaero.map.gui.GuiMap failed: Too many operations). The add-on no longer mixes into the very large GuiMap class; the beacon right-click options and plan panel are now added through a small hook and Fabric screen events.

# 1.3.0

- Bumped Minecraft version to 26.3 (Fabric API 0.160.5, Xaero World Map 1.46.2, Cloth Config 26.3.158, ModMenu 21.0.0-beta.1).
- Replaced the flat "Set Beacon Tier 1/2/3/4" right-click options with a single "Set Beacon Tier" entry that opens a submenu to pick the tier.
- Fixed the tier submenu always highlighting "Tier 1" in yellow instead of the beacon's actual tier.
- Fixed chunk-grid beacon placement snapping to the wrong chunk column for beacons at negative world coordinates.

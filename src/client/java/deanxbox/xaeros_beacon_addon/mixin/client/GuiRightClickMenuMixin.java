package deanxbox.xaeros_beacon_addon.mixin.client;

import deanxbox.xaeros_beacon_addon.menu.GuiMapBeaconUi;
import java.util.ArrayList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import xaero.map.gui.GuiMap;
import xaero.map.gui.IRightClickableElement;
import xaero.map.gui.dropdown.rightclick.GuiRightClickMenu;
import xaero.map.gui.dropdown.rightclick.RightClickOption;

// Targets the small menu class instead of GuiMap: Loader 0.20's ASM limits make GuiMap untransformable.
@Mixin(GuiRightClickMenu.class)
public abstract class GuiRightClickMenuMixin {
    @Redirect(method = "getMenu", at = @At(value = "INVOKE", target = "Lxaero/map/gui/IRightClickableElement;getRightClickOptions()Ljava/util/ArrayList;"))
    private static ArrayList<RightClickOption> addBeaconOptions(IRightClickableElement target) {
        ArrayList<RightClickOption> options = target.getRightClickOptions();
        if (target instanceof GuiMap guiMap) {
            GuiMapBeaconUi.addOptions(guiMap, options);
        }
        return options;
    }
}

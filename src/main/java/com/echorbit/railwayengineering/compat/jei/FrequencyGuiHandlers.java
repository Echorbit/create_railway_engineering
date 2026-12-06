package com.echorbit.railwayengineering.compat.jei;

import com.echorbit.railwayengineering.client.AtcScreen;
import com.echorbit.railwayengineering.client.FrequencyScreen;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
import com.echorbit.railwayengineering.network.SetFrequencyPayload;
import java.util.List;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.gui.handlers.IGuiProperties;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.world.item.ItemStack;

/**
 * The frequency editor's two pieces of JEI wiring, both client-side.
 *
 * <p><b>Why the panel rectangle matters.</b> JEI lays its ingredient list out around whatever screen
 * is open, and it learns the screen's bounds from a handler -- it does not guess them from an
 * {@code AbstractContainerScreen}. Without this, the list would sit on top of the editor's right
 * edge, covering the second slot. Reporting the panel is three numbers and removes that whole class
 * of "JEI covers my GUI" reports.
 *
 * <p><b>Why a ghost handler is needed at all.</b> A frequency is a plain item stack, so a player
 * looking at a recipe will try to drag the result into a slot. JEI's drag-and-drop does not end in a
 * container click -- it only knows what a screen tells it can accept -- and with no handler the two
 * slots are invisible to it and the drop lands nowhere. The handler below names both slots as
 * targets and turns a drop into {@link SetFrequencyPayload}, which is the same write a mouse drag
 * performs.
 *
 * <p>Each target reports the frame the screen already draws around a slot, one pixel up and left of
 * the item and 18 wide, so the highlight a player sees while dragging is exactly the frame that is
 * on screen.
 */
final class FrequencyGuiHandlers {

    static void register(IGuiHandlerRegistration registration) {
        registration.addGuiScreenHandler(FrequencyScreen.class, PanelBounds::new);
        registration.addGhostIngredientHandler(FrequencyScreen.class, new SlotDrop());

        // The ATC map wants the display to itself, so it reports no GUI at all. JEI asks the
        // handler for the screen's bounds and lays its ingredient list out around them; answering
        // null is how a screen says "there is nothing here to make room for", and JEI then hides
        // the list, the search field and the config button for as long as this window is open.
        // Cheap, reversible, and it costs no config file.
        registration.addGuiScreenHandler(AtcScreen.class, (AtcScreen screen) -> null);
    }

    /** The editor's panel, described to JEI so its ingredient list can stay out of the way. */
    private record PanelBounds(FrequencyScreen screen) implements IGuiProperties {

        @Override
        public Class<? extends Screen> screenClass() {
            return FrequencyScreen.class;
        }

        @Override
        public int guiLeft() {
            return screen.panelLeft();
        }

        @Override
        public int guiTop() {
            return screen.panelTop();
        }

        @Override
        public int guiXSize() {
            return screen.panelWidth();
        }

        @Override
        public int guiYSize() {
            return screen.panelHeight();
        }

        @Override
        public int screenWidth() {
            return screen.width;
        }

        @Override
        public int screenHeight() {
            return screen.height;
        }
    }

    /**
     * Both slots, accepting items.
     *
     * <p>The ingredient is tested with {@code instanceof} rather than by comparing ingredient types:
     * a frequency is any item, and the check has to survive a type variable that JEI erases on the
     * way out. Fluids and other ingredient types therefore get no targets, which is correct -- the
     * slot holds an {@code ItemStack}.
     */
    private static final class SlotDrop implements IGhostIngredientHandler<FrequencyScreen> {

        @Override
        public <I> List<Target<I>> getTargetsTyped(FrequencyScreen screen, ITypedIngredient<I> ingredient,
                                                   boolean doStart) {
            if (!(ingredient.getIngredient() instanceof ItemStack)) {
                return List.of();
            }
            return List.<Target<I>>of(new SlotTarget<>(screen, 0), new SlotTarget<>(screen, 1));
        }

        @Override
        public void onComplete() {
        }

        private record SlotTarget<I>(FrequencyScreen screen, int index)
                implements IGhostIngredientHandler.Target<I> {

            @Override
            public Rect2i getArea() {
                return new Rect2i(
                        screen.panelLeft() + FrequencyMenu.SLOT_X_FIRST - 1,
                        screen.panelTop() + FrequencyMenu.SLOT_Y - 1,
                        18, 18);
            }

            @Override
            public void accept(I value) {
                if (value instanceof ItemStack stack) {
                    SetFrequencyPayload.sendToServer(screen.getMenu().pos(), index, stack);
                }
            }
        }
    }

    private FrequencyGuiHandlers() {
    }
}

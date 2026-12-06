package com.echorbit.railwayengineering.compat.jei;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModItems;
import java.util.Set;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * JEI integration: one usage page per item, plus the frequency editor's two conveniences.
 *
 * <p><b>Optional, like AFN.</b> Nothing in this mod ever names this class; JEI finds it by scanning
 * the jar for the {@link JeiPlugin} annotation, and only then is the class loaded and JEI's API
 * linked. A pack without JEI therefore never touches a JEI type, and the mod loads exactly as it did
 * before. That is also why the build can leave this package out when the jar is missing (see
 * {@code tools/build_offline.py}).
 *
 * <p><b>The text is the tooltip text.</b> Every page is built from the same
 * {@code <description id>.desc} key the item's own tooltip uses, so JEI cannot drift away from the
 * tooltip: changing one line changes both. That matters here because the descriptions are not
 * flavour text -- they are where the redstone behaviour, the full scales and the laying rules are
 * written down, and a player reading JEI is usually reading them for the first time.
 *
 * <p><b>Recipes are not touched.</b> All seven are ordinary crafting recipes, so JEI builds their
 * pages itself; adding a category would only earn a parallel copy of what the crafting tab already
 * shows. What JEI could not know is what a block <i>does</i>, and that is what these pages are.
 *
 * <p>Nothing here runs on a dedicated server: no client class is referenced from this file, and the
 * GUI half is behind a dist check in {@link #registerGuiHandlers}.
 */
@JeiPlugin
public class RailwayJeiPlugin implements IModPlugin {

    /** Plugin id, required by JEI to keep its plugin map keyed. */
    private static final ResourceLocation UID =
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "jei");

    /**
     * The three blocks whose frequency slots are reachable at all.
     *
     * <p>The note is not added to the retarder pot, the retarder track or the section sensor because
     * those have no {@code LinkBehaviour}: none of them is addressable, and a page telling a player
     * to open a frequency editor that does not exist is worse than no page.
     */
    private static final Set<ResourceLocation> FREQUENCY_DEVICES = Set.of(
            ModItems.SPEED_TRACK.getId(),
            ModItems.WEIGH_TRACK.getId(),
            ModItems.CONTROLLED_RETARDER_TRACK.getId());

    /** One shared line for the three addressable blocks: what the slots are for and how to open them. */
    private static final String FREQUENCY_NOTE = "create_railway_engineering.jei.frequency";

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    /**
     * One information page per item, from the item's own description.
     *
     * <p>The description id comes from the item rather than a table of literals: {@code BlockItem}
     * answers with the block's id, so a renamed or newly added block needs a language entry and no
     * change here. Which is exactly the split the tooltips already use.
     *
     * <p>Every registered item is given a page, with no test for whether the key exists. A resolvable
     * key cannot be checked here anyway -- the language the pages are drawn in is loaded later than
     * this registration, and asking for it now would answer from the built-in vanilla file and skip
     * <i>every</i> page. The price is that adding an item with no {@code .desc} entry shows its raw
     * key in JEI, which is loud enough to be fixed; the alternative fails silently.
     */
    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        for (DeferredHolder<Item, ? extends Item> holder : ModItems.ITEMS.getEntries()) {
            Item item = holder.get();
            // The page is the place for the long text: the tooltip keeps one line and puts the
            // rest behind Shift, and a JEI page has room and no key to hold.
            Component description = Component.translatable(item.getDescriptionId() + ".desc.full");
            if (FREQUENCY_DEVICES.contains(holder.getId())) {
                registration.addIngredientInfo(item, description,
                        Component.translatable(FREQUENCY_NOTE));
            } else {
                registration.addIngredientInfo(item, description);
            }
        }
    }

    /**
     * The frequency editor's screen: where the panel is, and what can be dropped into it.
     *
     * <p>Both halves are client-only -- they take a {@code FrequencyScreen} and produce rectangles --
     * so they live in their own class and are reached through a dist check. A dedicated server calls
     * this method too, and a branch that is never taken is the only way to keep the client class from
     * being resolved there.
     */
    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            FrequencyGuiHandlers.register(registration);
        }
    }
}

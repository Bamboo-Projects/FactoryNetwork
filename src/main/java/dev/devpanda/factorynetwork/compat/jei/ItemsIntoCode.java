package dev.devpanda.factorynetwork.compat.jei;

import dev.devpanda.factorynetwork.client.RecipeText;
import dev.devpanda.factorynetwork.client.screen.CodeScreen;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.gui.handlers.IGuiProperties;
import mezz.jei.api.gui.handlers.IScreenHandler;
import mezz.jei.api.ingredients.ITypedIngredient;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Items from JEI's list into the big code editor.
 *
 * <p>The editor is no inventory, so JEI would not show its list there at
 * all: the screen handler tells it where the window ends. The ghost handler
 * then offers the places an item can land, which the screen knows itself:
 * in the node view the values that name an item, in the text the cursor.
 * What lands is the written form, the same as a recipe sent with "+".
 */
final class ItemsIntoCode implements IGhostIngredientHandler<CodeScreen>, IScreenHandler<CodeScreen> {

    @Override
    public IGuiProperties apply(CodeScreen screen) {
        int[] area = screen.contentArea();
        return new IGuiProperties() {
            @Override
            public Class<? extends Screen> screenClass() {
                return CodeScreen.class;
            }

            @Override
            public int guiLeft() {
                return area[0];
            }

            @Override
            public int guiTop() {
                return area[1];
            }

            @Override
            public int guiXSize() {
                return area[2] - area[0];
            }

            @Override
            public int guiYSize() {
                return area[3] - area[1];
            }

            @Override
            public int screenWidth() {
                return screen.width;
            }

            @Override
            public int screenHeight() {
                return screen.height;
            }
        };
    }

    @Override
    public <I> List<Target<I>> getTargetsTyped(CodeScreen screen, ITypedIngredient<I> ingredient, boolean doStart) {
        String literal = literal(ingredient);
        List<Target<I>> targets = new ArrayList<>();
        if (literal == null) {
            return targets;
        }
        for (CodeScreen.Drop drop : screen.itemDrops()) {
            Rect2i area = new Rect2i(drop.left(), drop.top(), drop.right() - drop.left(), drop.bottom() - drop.top());
            targets.add(new Target<>() {
                @Override
                public Rect2i getArea() {
                    return area;
                }

                @Override
                public void accept(I ignored) {
                    drop.accept().accept(literal);
                }
            });
        }
        return targets;
    }

    @Override
    public void onComplete() {
    }

    /** An item or a fluid as the program writes it; anything else JEI lists has no form there. */
    private static <I> String literal(ITypedIngredient<I> ingredient) {
        ItemStack stack = ingredient.getItemStack().orElse(ItemStack.EMPTY);
        if (!stack.isEmpty()) {
            return RecipeText.item(stack.getItem());
        }
        return ingredient.getIngredient(mezz.jei.api.neoforge.NeoForgeTypes.FLUID_STACK)
                .filter(fluid -> !fluid.isEmpty())
                .map(fluid -> RecipeText.fluid(BuiltInRegistries.FLUID.getKey(fluid.getFluid())))
                .orElse(null);
    }
}

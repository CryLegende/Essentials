package com.earth2me.essentials.commands;

import com.earth2me.essentials.ChargeException;
import com.earth2me.essentials.Trade;
import com.earth2me.essentials.Trade.OverflowType;
import com.earth2me.essentials.User;
import com.earth2me.essentials.craftbukkit.Inventories;
import com.earth2me.essentials.utils.VersionUtil;
import net.ess3.api.MaxMoneyException;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class Commandcondense extends EssentialsCommand {
    // Recipes made of a single item, read in one pass and kept until recipes may have changed
    private static volatile RecipeIndex index;

    public Commandcondense() {
        super("condense");
    }

    @Override
    public void run(final Server server, final User user, final String commandLabel, final String[] args) throws Exception {
        List<ItemStack> is = new ArrayList<>();

        boolean validateReverse = false;
        if (args.length > 0) {
            is = ess.getItemDb().getMatching(user, args);
        } else {
            for (final ItemStack stack : Inventories.getInventory(user.getBase(), false)) {
                if (stack == null || stack.getType() == Material.AIR) {
                    continue;
                }
                is.add(stack);
            }
            validateReverse = true;
        }

        boolean didConvert = false;
        for (final ItemStack itemStack : is) {
            if (condenseStack(user, itemStack, validateReverse)) {
                didConvert = true;
            }
        }
        user.getBase().updateInventory();

        if (didConvert) {
            user.sendTl("itemsConverted");
        } else {
            user.sendTl("itemsNotConverted");
            throw new NoChargeException();
        }
    }

    private boolean condenseStack(final User user, final ItemStack stack, final boolean validateReverse) throws ChargeException, MaxMoneyException {
        final SimpleRecipe condenseType = getCondenseType(stack);
        if (condenseType != null) {
            final ItemStack input = condenseType.getInput();
            final ItemStack result = condenseType.getResult();

            if (validateReverse && !hasReverse(input, result)) {
                return false;
            }

            int amount = 0;

            for (final ItemStack contents : Inventories.getInventory(user.getBase(), false)) {
                if (contents != null && contents.isSimilar(stack)) {
                    amount += contents.getAmount();
                }
            }

            final int output = (amount / input.getAmount()) * result.getAmount();
            amount -= amount % input.getAmount();

            if (amount > 0) {
                input.setAmount(amount);
                result.setAmount(output);
                final Trade remove = new Trade(input, ess);
                final Trade add = new Trade(result, ess);
                remove.charge(user);
                add.pay(user, OverflowType.DROP);
                // Material#getCraftingRemainingItem was added in 1.15.2
                if (VersionUtil.getServerBukkitVersion().isHigherThanOrEqualTo(VersionUtil.v1_15_2_R01)) {
                    final Material remainingItemType = input.getType().getCraftingRemainingItem();
                    if (remainingItemType != null) {
                        new Trade(new ItemStack(remainingItemType, input.getAmount()), ess).pay(user, OverflowType.DROP);
                    }
                }
                return true;
            }
        }
        return false;
    }

    private SimpleRecipe getCondenseType(final ItemStack stack) {
        UniformRecipe best = null;
        for (final UniformRecipe recipe : index().byInput.getOrDefault(stack.getType(), Collections.emptyList())) {
            final int size = recipe.inputs.size();
            // The largest recipe wins, the first one found among equals
            if ((size == 4 || size == 9) && size > recipe.result.getAmount() && (best == null || size > best.inputs.size()) && recipe.isMadeOf(stack)) {
                best = recipe;
            }
        }
        if (best == null) {
            return null;
        }
        final ItemStack input = stack.clone();
        input.setAmount(best.inputs.size());
        return new SimpleRecipe(best.result, input);
    }

    /** Whether a recipe turns the condensed item back into its ingredient. */
    private boolean hasReverse(final ItemStack input, final ItemStack result) {
        for (final UniformRecipe recipe : index().byResult.getOrDefault(input.getType(), Collections.emptyList())) {
            // Same filter as Server#getRecipesFor
            if ((input.getDurability() == -1 || input.getDurability() == recipe.result.getDurability()) && recipe.isMadeOf(result)) {
                return true;
            }
        }
        return false;
    }

    private RecipeIndex index() {
        RecipeIndex current = index;
        if (current == null) {
            current = readRecipes(ess.getServer());
        }
        return current;
    }

    /** Forgets the recipes read so far: they are read again when needed. */
    public static void forgetRecipes() {
        index = null;
    }

    /** Reads the server's recipes ahead of the first use of the command. */
    public static void loadRecipes(final Server server) {
        if (index == null) {
            readRecipes(server);
        }
    }

    private static synchronized RecipeIndex readRecipes(final Server server) {
        if (index != null) {
            return index;
        }
        final RecipeIndex read = new RecipeIndex();
        final Iterator<Recipe> recipes = server.recipeIterator();
        while (recipes.hasNext()) {
            final Recipe recipe = recipes.next();
            final Collection<ItemStack> inputList;

            if (recipe instanceof ShapedRecipe) {
                final ShapedRecipe sRecipe = (ShapedRecipe) recipe;
                if (sRecipe.getShape().length != sRecipe.getShape()[0].length()) {
                    // Only accept square recipes
                    continue;
                }
                inputList = sRecipe.getIngredientMap().values();
            } else if (recipe instanceof ShapelessRecipe) {
                inputList = ((ShapelessRecipe) recipe).getIngredientList();
            } else {
                continue;
            }

            final List<ItemStack> inputs = new ArrayList<>(inputList.size());
            for (final ItemStack inputSlot : inputList) {
                if (inputSlot == null) {
                    continue;
                }
                if (VersionUtil.PRE_FLATTENING && inputSlot.getDurability() == Short.MAX_VALUE) {
                    inputSlot.setDurability((short) 0);
                }
                inputs.add(inputSlot);
            }
            // A recipe mixing item types never matches a single item
            if (inputs.isEmpty() || inputs.stream().anyMatch(item -> item.getType() != inputs.get(0).getType())) {
                continue;
            }
            final UniformRecipe uniform = new UniformRecipe(inputs, recipe.getResult());
            read.byInput.computeIfAbsent(inputs.get(0).getType(), type -> new ArrayList<>()).add(uniform);
            read.byResult.computeIfAbsent(uniform.result.getType(), type -> new ArrayList<>()).add(uniform);
        }
        index = read;
        return read;
    }

    @Override
    protected List<String> getTabCompleteOptions(final Server server, final User user, final String commandLabel, final String[] args) {
        if (args.length == 1) {
            return getMatchingItems(args[0]);
        } else {
            return Collections.emptyList();
        }
    }

    private static final class RecipeIndex {
        private final Map<Material, List<UniformRecipe>> byInput = new HashMap<>();
        private final Map<Material, List<UniformRecipe>> byResult = new HashMap<>();
    }

    /** A square or shapeless recipe whose ingredients all share one item type. */
    private static final class UniformRecipe {
        private final List<ItemStack> inputs;
        private final ItemStack result;

        private UniformRecipe(final List<ItemStack> inputs, final ItemStack result) {
            this.inputs = inputs;
            this.result = result;
        }

        private boolean isMadeOf(final ItemStack stack) {
            for (final ItemStack input : inputs) {
                if (!input.isSimilar(stack)) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class SimpleRecipe implements Recipe {
        private final ItemStack result;
        private final ItemStack input;

        private SimpleRecipe(final ItemStack result, final ItemStack input) {
            this.result = result;
            this.input = input;
        }

        @Override
        public ItemStack getResult() {
            return result.clone();
        }

        public ItemStack getInput() {
            return input.clone();
        }
    }
}

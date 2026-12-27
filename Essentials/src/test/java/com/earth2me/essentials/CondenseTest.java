package com.earth2me.essentials;

import com.earth2me.essentials.commands.IEssentialsCommand;
import com.earth2me.essentials.commands.NoChargeException;
import com.earth2me.essentials.utils.VersionUtil;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CondenseTest {
    private PlayerMock player;
    private Essentials ess;
    private ServerMock server;
    private int keys;

    @BeforeEach
    public void setUp() throws Exception {
        this.server = MockBukkit.mock();
        Essentials.TESTING = true;
        ess = MockBukkit.load(Essentials.class);
        player = server.addPlayer("testPlayer1");
        ess.getUser(player);
        // 9 -> 1 and back
        square(3, Material.IRON_INGOT, Material.IRON_BLOCK, 1);
        single(Material.IRON_BLOCK, Material.IRON_INGOT, 9);
        square(3, Material.IRON_NUGGET, Material.IRON_INGOT, 1);
        single(Material.IRON_INGOT, Material.IRON_NUGGET, 9);
        // 4 -> 1 and back
        square(2, Material.GLOWSTONE_DUST, Material.GLOWSTONE, 1);
        single(Material.GLOWSTONE, Material.GLOWSTONE_DUST, 4);
        // one way only
        square(2, Material.SNOWBALL, Material.SNOW_BLOCK, 1);
        // gives as much as it takes
        square(2, Material.OAK_PLANKS, Material.OAK_STAIRS, 4);
        forget();
        // MockBukkit has no crafting remainders: take the path of the versions before them (this code did not change)
        final Field version = VersionUtil.class.getDeclaredField("serverVersion");
        version.setAccessible(true);
        version.set(null, VersionUtil.v1_14_4_R01);
    }

    @AfterEach
    public void tearDown() throws Exception {
        final Field version = VersionUtil.class.getDeclaredField("serverVersion");
        version.setAccessible(true);
        version.set(null, null);
        MockBukkit.unmock();
    }

    private void square(final int side, final Material from, final Material to, final int amount) {
        final ShapedRecipe recipe = new ShapedRecipe(new NamespacedKey(ess, "r" + keys++), new ItemStack(to, amount));
        // One letter per slot, like the recipes a real server hands out
        recipe.shape(side == 3 ? new String[] {"abc", "def", "ghi"} : new String[] {"ab", "cd"});
        for (int slot = 0; slot < side * side; slot++) {
            recipe.setIngredient((char) ('a' + slot), from);
        }
        server.addRecipe(recipe);
    }

    private void single(final Material from, final Material to, final int amount) {
        final ShapelessRecipe recipe = new ShapelessRecipe(new NamespacedKey(ess, "r" + keys++), new ItemStack(to, amount));
        recipe.addIngredient(from);
        server.addRecipe(recipe);
    }

    /** Recipes are kept between commands: each test starts from its own. */
    private static void forget() throws Exception {
        try {
            Class.forName("com.earth2me.essentials.commands.Commandcondense").getMethod("forgetRecipes").invoke(null);
        } catch (final NoSuchMethodException ignored) {
        }
    }

    private void condense(final IEssentialsCommand command) throws Exception {
        try {
            command.run(server, ess.getUser(player), "condense", null, new String[0]);
        } catch (final NoChargeException ignored) {
        }
    }

    private IEssentialsCommand command() throws Exception {
        final IEssentialsCommand command = (IEssentialsCommand) Class.forName("com.earth2me.essentials.commands.Commandcondense").getDeclaredConstructor().newInstance();
        command.setEssentials(ess);
        return command;
    }

    private static ItemStack named(final Material type, final int amount) {
        final ItemStack item = new ItemStack(type, amount);
        final ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("Protected");
        item.setItemMeta(meta);
        return item;
    }

    private int count(final Material type) {
        int total = 0;
        for (final ItemStack item : player.getInventory().getStorageContents()) {
            total += item != null && item.getType() == type ? item.getAmount() : 0;
        }
        return total;
    }

    @Test
    public void condensesLikeBefore() throws Exception {
        player.getInventory().setItem(0, new ItemStack(Material.IRON_INGOT, 20));
        player.getInventory().setItem(1, named(Material.IRON_INGOT, 18));
        player.getInventory().setItem(2, new ItemStack(Material.GLOWSTONE_DUST, 11));
        player.getInventory().setItem(3, new ItemStack(Material.SNOWBALL, 16));
        player.getInventory().setItem(4, new ItemStack(Material.OAK_PLANKS, 16));
        condense(command());

        assertEquals(2, count(Material.IRON_BLOCK));
        assertEquals(20, count(Material.IRON_INGOT));
        assertEquals(2, count(Material.GLOWSTONE));
        assertEquals(3, count(Material.GLOWSTONE_DUST));
        assertEquals(16, count(Material.SNOWBALL));
        assertEquals(16, count(Material.OAK_PLANKS));
        assertEquals(18, player.getInventory().getItem(1).getAmount());
    }

    /** Random inventories, the same every run: the expected digest was produced by the command as it was before. */
    @Test
    public void randomInventories() throws Exception {
        final Material[] types = {Material.IRON_INGOT, Material.IRON_NUGGET, Material.IRON_BLOCK, Material.GLOWSTONE_DUST,
            Material.GLOWSTONE, Material.SNOWBALL, Material.OAK_PLANKS, Material.STONE, Material.DIRT};
        final IEssentialsCommand command = command();
        final Random random = new Random(1L);
        final StringBuilder outcome = new StringBuilder();
        for (int run = 0; run < 300; run++) {
            player.getInventory().clear();
            server.getWorlds().forEach(world -> world.getEntities().stream().filter(Item.class::isInstance).forEach(Entity::remove));
            // One inventory in three is full
            final int filled = run % 3 == 0 ? 36 : random.nextInt(20);
            for (int slot = 0; slot < filled; slot++) {
                final Material type = types[random.nextInt(types.length)];
                final int amount = 1 + random.nextInt(type == Material.SNOWBALL ? 16 : 64);
                player.getInventory().setItem(slot, random.nextInt(8) == 0 ? named(type, amount) : new ItemStack(type, amount));
            }
            condense(command);
            for (int slot = 0; slot < 36; slot++) {
                final ItemStack item = player.getInventory().getItem(slot);
                if (item != null && item.getType() != Material.AIR) {
                    outcome.append(slot).append(':').append(item.getType()).append('x').append(item.getAmount()).append(item.getItemMeta().hasDisplayName() ? "*" : "").append(' ');
                }
            }
            final Map<Material, Integer> dropped = new TreeMap<>();
            server.getWorlds().forEach(world -> world.getEntities().stream().filter(Item.class::isInstance)
                .forEach(entity -> dropped.merge(((Item) entity).getItemStack().getType(), ((Item) entity).getItemStack().getAmount(), Integer::sum)));
            outcome.append(dropped).append('\n');
        }
        assertEquals("84581 -1362036773", outcome.length() + " " + outcome.toString().hashCode());
    }

    @Test
    public void newRecipesAreReadAfterForgetting() throws Exception {
        final IEssentialsCommand command = command();
        player.getInventory().setItem(0, new ItemStack(Material.DIRT, 9));
        condense(command);
        assertEquals(9, count(Material.DIRT));

        square(3, Material.DIRT, Material.COARSE_DIRT, 1);
        single(Material.COARSE_DIRT, Material.DIRT, 9);
        forget();
        condense(command);
        assertEquals(1, count(Material.COARSE_DIRT));
    }
}

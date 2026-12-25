package ru.privatenull.pndetector.net;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class ItemMask {
    private static final String NMS = "net.minecraft.";
    private static final List<String> FAKE = List.of("DIRT", "NETHERITE_INGOT", "ROTTEN_FLESH", "TOTEM_OF_UNDYING", "STICK",
            "ENCHANTED_GOLDEN_APPLE", "GRAVEL", "DIAMOND_BLOCK", "BONE", "ELYTRA");

    private final Method copy, count, setCount, maxCount, empty, get, set, remove, damageable, maxDamage, damage, noEnchants, immutable;
    private final Constructor<?> enchants;
    private final Constructor<?> plain;
    private final Object enchantments, stored, damaged, name, lore;
    private Method addEnchant;
    private Object fakeEnchant;

    ItemMask() throws ReflectiveOperationException {
        Class<?> stack = Class.forName(NMS + "world.item.ItemStack"), key = Class.forName(NMS + "core.component.DataComponentType");
        copy = stack.getMethod("copy");
        count = stack.getMethod("getCount");
        setCount = stack.getMethod("setCount", int.class);
        maxCount = stack.getMethod("getMaxStackSize");
        empty = stack.getMethod("isEmpty");
        get = stack.getMethod("get", key);
        set = stack.getMethod("set", key, Object.class);
        remove = stack.getMethod("remove", key);
        damageable = stack.getMethod("isDamageableItem");
        maxDamage = stack.getMethod("getMaxDamage");
        damage = stack.getMethod("getDamageValue");
        plain = stack.getConstructor(Class.forName(NMS + "world.level.ItemLike"));

        Class<?> keys = Class.forName(NMS + "core.component.DataComponents");
        enchantments = keys.getField("ENCHANTMENTS").get(null);
        stored = keys.getField("STORED_ENCHANTMENTS").get(null);
        damaged = keys.getField("DAMAGE").get(null);
        name = keys.getField("CUSTOM_NAME").get(null);
        lore = keys.getField("LORE").get(null);

        Class<?> list = Class.forName(NMS + "world.item.enchantment.ItemEnchantments"), mutable = Class.forName(list.getName() + "$Mutable");
        enchants = mutable.getConstructor(list);
        noEnchants = list.getMethod("isEmpty");
        immutable = mutable.getMethod("toImmutable");
        for (Method method : mutable.getMethods()) if (method.getName().equals("set") && method.getParameterCount() == 2) addEnchant = method;
        if (addEnchant == null) throw new NoSuchMethodException("ItemEnchantments.set");
    }

    Object mask(Object real, boolean ground) throws ReflectiveOperationException {
        if ((boolean) empty.invoke(real)) return real;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        Object fake = copy.invoke(real);
        remove.invoke(fake, name);
        remove.invoke(fake, lore);
        enchant(fake, enchantments);
        enchant(fake, stored);
        if ((boolean) damageable.invoke(real)) {
            int most = (int) maxDamage.invoke(real), now = (int) damage.invoke(real);
            if (most > 20 && now < most - 1) set.invoke(fake, damaged, random.nextInt(most / 20, most - most / 20));
        }
        int amount = (int) count.invoke(real), limit = (int) maxCount.invoke(real);
        if (limit > 1) setCount.invoke(fake, ground ? pile(amount, limit) : random.nextInt(1, limit + 1));
        return fake;
    }

    static int pile(int amount, int limit) {
        if (amount <= 1 || amount >= limit) return amount;
        int top = Math.min(limit, amount <= 16 ? 16 : amount <= 32 ? 32 : amount <= 48 ? 48 : 64);
        return top <= amount ? amount : ThreadLocalRandom.current().nextInt(amount, top + 1);
    }

    private void enchant(Object fake, Object key) throws ReflectiveOperationException {
        Object real = get.invoke(fake, key);
        if (real == null || (boolean) noEnchants.invoke(real)) return;
        Object only = enchants.newInstance(real.getClass().getField("EMPTY").get(null));
        addEnchant.invoke(only, fakeEnchant(real), ThreadLocalRandom.current().nextInt(1, 4));
        set.invoke(fake, key, immutable.invoke(only));
    }

    private Object fakeEnchant(Object real) throws ReflectiveOperationException {
        if (fakeEnchant == null) {
            try {
                Class<?> craft = Class.forName("org.bukkit.craftbukkit.enchantments.CraftEnchantment");
                org.bukkit.enchantments.Enchantment unbreaking = org.bukkit.enchantments.Enchantment.getByKey(org.bukkit.NamespacedKey.minecraft("unbreaking"));
                boolean holder = !addEnchant.getParameterTypes()[0].getSimpleName().equals("Enchantment");
                fakeEnchant = craft.getMethod(holder ? "bukkitToMinecraftHolder" : "bukkitToMinecraft", org.bukkit.enchantments.Enchantment.class).invoke(null, unbreaking);
            } catch (ClassNotFoundException | NoSuchMethodException | InvocationTargetException | RuntimeException | LinkageError ex) {
                fakeEnchant = null;
            }
        }
        return fakeEnchant != null ? fakeEnchant : ((java.util.Collection<?>) real.getClass().getMethod("keySet").invoke(real)).iterator().next();
    }

    static org.bukkit.inventory.ItemStack other(int entity) {
        return new org.bukkit.inventory.ItemStack(org.bukkit.Material.valueOf(FAKE.get(Math.floorMod(entity * 31, FAKE.size()))));
    }
}

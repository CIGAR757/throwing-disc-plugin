package com.example.throwingdisc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/** Builds disc items with the exact tooltip layout from the video. */
public final class DiscItems {
    /** Discs are paper items with a custom item model (the video's discs are minecraft:paper). */
    public static final Material BASE = Material.PAPER;
    /** Base item of discs made by plugin versions before 2.0. */
    private static final Material OLD_BASE = Material.IRON_NUGGET;
    public static NamespacedKey TIER_KEY;
    public static NamespacedKey KILLS_KEY;
    /** Unique id per disc, kept through upgrades, used to remove leftover copies. */
    public static NamespacedKey ID_KEY;
    /** Set on the Netherite disc given when a disc reaches God; it never gives another one. */
    public static NamespacedKey KEEPSAKE_KEY;

    private static final TextColor TEXT = NamedTextColor.GRAY;

    private DiscItems() {}

    public static ItemStack create(DiscTier tier, int kills) {
        ItemStack item = new ItemStack(BASE);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("throwingdisc", tier.id));
        // legacy number for clients older than 1.21.2 (via ViaBackwards): the pack maps paper + this number to the disc
        org.bukkit.inventory.meta.components.CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
        cmd.setFloats(java.util.List.of((float) legacyModel(tier)));
        meta.setCustomModelDataComponent(cmd);
        meta.itemName(name(tier));
        meta.setMaxStackSize(1);
        if (tier.sharpness > 0) meta.addEnchant(Enchantment.SHARPNESS, tier.sharpness, true);
        meta.getPersistentDataContainer().set(TIER_KEY, PersistentDataType.STRING, tier.name());
        meta.getPersistentDataContainer().set(KILLS_KEY, PersistentDataType.INTEGER, kills);
        meta.getPersistentDataContainer().set(ID_KEY, PersistentDataType.STRING, java.util.UUID.randomUUID().toString());
        meta.lore(lore(tier, kills));
        item.setItemMeta(meta);
        return item;
    }

    /** Custom model data number per tier (Wooden 7301 ... God 7309), used by the pack's legacy paper model. */
    public static int legacyModel(DiscTier tier) {
        return 7301 + tier.ordinal();
    }

    public static boolean isDisc(ItemStack item) {
        return tierOf(item) != null;
    }

    public static DiscTier tierOf(ItemStack item) {
        if (item == null || (item.getType() != BASE && item.getType() != OLD_BASE) || !item.hasItemMeta()) return null;
        return DiscTier.parse(item.getItemMeta().getPersistentDataContainer().get(TIER_KEY, PersistentDataType.STRING));
    }

    public static int killsOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return 0;
        Integer k = item.getItemMeta().getPersistentDataContainer().get(KILLS_KEY, PersistentDataType.INTEGER);
        if (k != null) return k;
        DiscTier tier = tierOf(item);
        return tier == null ? 0 : tier.killsRequired; // old discs: count as having just reached their tier
    }

    /** Rebuilds a disc (new layout, new base item, current config) keeping its kills and custom name. */
    public static ItemStack refresh(ItemStack old) {
        DiscTier tier = tierOf(old);
        if (tier == null) return old;
        return carryOver(old, create(tier, killsOf(old)));
    }

    public static boolean isKeepsake(ItemStack item) {
        return isDisc(item) && item.getItemMeta().getPersistentDataContainer().has(KEEPSAKE_KEY);
    }

    public static String idOf(ItemStack item) {
        if (!isDisc(item)) return null;
        return item.getItemMeta().getPersistentDataContainer().get(ID_KEY, PersistentDataType.STRING);
    }

    /** Copies the custom name and the disc id from an old disc onto its replacement. */
    public static ItemStack carryOver(ItemStack old, ItemStack fresh) {
        ItemMeta oldMeta = old == null ? null : old.getItemMeta();
        if (oldMeta == null) return fresh;
        String id = oldMeta.getPersistentDataContainer().get(ID_KEY, PersistentDataType.STRING);
        boolean keepsake = oldMeta.getPersistentDataContainer().has(KEEPSAKE_KEY);
        fresh.editMeta(m -> {
            if (oldMeta.hasCustomName()) m.customName(oldMeta.customName());
            if (id != null) m.getPersistentDataContainer().set(ID_KEY, PersistentDataType.STRING, id);
            if (keepsake) m.getPersistentDataContainer().set(KEEPSAKE_KEY, PersistentDataType.BYTE, (byte) 1);
        });
        return fresh;
    }

    /** "<Tier> Throwing Disc" in the tier's colour gradient (rainbow for God). */
    public static Component name(DiscTier tier) {
        String text = tier.display + " Throwing Disc";
        TextComponent.Builder b = Component.text();
        int n = text.length();
        for (int i = 0; i < n; i++) {
            float t = n == 1 ? 0 : (float) i / (n - 1);
            TextColor c;
            if (tier == DiscTier.GOD) {
                c = TextColor.color(Color.HSBtoRGB(t * 0.83f, 0.85f, 1f) & 0xFFFFFF);
            } else {
                c = TextColor.lerp(t, tier.from, tier.to);
            }
            b.append(Component.text(text.charAt(i), c));
        }
        return b.build().decoration(TextDecoration.ITALIC, false);
    }

    private static String num(double d) {
        return d % 1 == 0 ? String.valueOf((int) d) : String.valueOf(d);
    }

    public static List<Component> lore(DiscTier tier, int kills) {
        List<Component> lore = new ArrayList<>();
        lore.add(line(text(num(tier.damage) + " Damage, " + tier.range + " Block Range")));

        List<Component> abilities = new ArrayList<>();
        if (tier.has(DiscTier.Ability.SLOW)) {
            abilities.add(line(key("HIT"), text(" an enemy to slow them")));
            abilities.add(line(text("for 2 seconds.")));
        }
        if (tier.has(DiscTier.Ability.FIRE)) {
            abilities.add(line(key("HIT"), text(" an enemy to set them on fire")));
            abilities.add(line(text("for 3 seconds.")));
        }
        if (tier.has(DiscTier.Ability.LIGHTNING)) {
            abilities.add(line(key("HIT"), text(" an enemy to zap them with")));
            abilities.add(line(text("lightning for +2 damage.")));
        }
        if (tier.has(DiscTier.Ability.GRAPPLE)) {
            abilities.add(line(text("Look at your flying disc, then sneak")));
            abilities.add(line(text("+ left-click to grapple and recall it.")));
        }
        if (tier.has(DiscTier.Ability.COBWEB)) {
            abilities.add(line(key("HIT"), text(" an enemy to trap them in")));
            abilities.add(line(text("a cobweb for 3 seconds. Kills leave")));
            abilities.add(line(text("a cobweb for 5 seconds where it died.")));
        }
        if (tier.has(DiscTier.Ability.HOMING)) {
            abilities.add(line(text("Curves toward nearby enemies.")));
        }
        if (tier.has(DiscTier.Ability.WITHER)) {
            abilities.add(line(key("HIT"), text(" an enemy to wither them")));
            abilities.add(line(text("for 3 seconds.")));
        }
        if (tier.has(DiscTier.Ability.PURSUIT)) {
            abilities.add(line(text("Pursues its target until death.")));
        }
        if (tier.has(DiscTier.Ability.SHADOW)) {
            abilities.add(line(text("Shadow discs hit nearby enemies once")));
            abilities.add(line(text("within 10 blocks for half damage.")));
        }
        if (tier.has(DiscTier.Ability.BAN) && DiscConfig.godBan) {
            int m = DiscConfig.godBanMinutes;
            abilities.add(line(text(m > 0
                    ? "Player kills ban the victim for " + m + (m == 1 ? " minute." : " minutes.")
                    : "Player kills permanently ban the victim.")));
        }
        lore.addAll(abilities);
        return lore;
    }

    private static Component key(String s) {
        return Component.text(s, NamedTextColor.WHITE, TextDecoration.BOLD);
    }

    private static Component text(String s) {
        return Component.text(s, TEXT);
    }

    private static Component line(Component... parts) {
        TextComponent.Builder b = Component.text();
        for (Component p : parts) b.append(p);
        return b.build().decoration(TextDecoration.ITALIC, false);
    }
}

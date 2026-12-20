package com.example.throwingdisc;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public final class DiscAdvancements {
    public static final String ROOT = "root";
    public static final String OLYMPIC = "olympic_champion";
    public static final String DARK_ORBIT = "dark_orbit";

    private DiscAdvancements() {}

    private static NamespacedKey key(String id) {
        return new NamespacedKey("throwingdisc", id);
    }

    @SuppressWarnings("deprecation")
    public static void register() {
        load(ROOT, """
                {"display":{"icon":{"id":"minecraft:paper","components":{"minecraft:item_model":"throwingdisc:iron_throwing_disc"}},
                  "title":"Throwing Discs","description":"Get your hands on a throwing disc",
                  "background":"minecraft:gui/advancements/backgrounds/adventure",
                  "frame":"task","show_toast":false,"announce_to_chat":false},
                 "criteria":{"hit":{"trigger":"minecraft:impossible"}},"requirements":[["hit"]]}""");
        load(OLYMPIC, challenge("golden_throwing_disc", "Olympic Champion",
                "Kill 5 different mobs with a single throw of a disc"));
        load(DARK_ORBIT, challenge("netherite_throwing_disc", "Spin to Win",
                "Obtain a Netherite Throwing Disc"));
    }

    private static String challenge(String model, String title, String description) {
        return """
                {"parent":"throwingdisc:root",
                 "display":{"icon":{"id":"minecraft:paper","components":{"minecraft:item_model":"throwingdisc:%s"}},
                   "title":"%s","description":"%s","frame":"challenge","show_toast":true,"announce_to_chat":true,"hidden":false},
                 "criteria":{"hit":{"trigger":"minecraft:impossible"}},"requirements":[["hit"]],
                 "rewards":{"experience":100}}""".formatted(model, title, description);
    }

    @SuppressWarnings("deprecation")
    private static void load(String id, String json) {
        if (Bukkit.getAdvancement(key(id)) != null) return;
        Bukkit.getUnsafe().loadAdvancement(key(id), json);
    }

    public static void award(Player player, String id) {
        Advancement adv = Bukkit.getAdvancement(key(id));
        if (adv == null) return;
        AdvancementProgress progress = player.getAdvancementProgress(adv);
        if (!progress.isDone()) progress.awardCriteria("hit");
    }

    public static void scan(Player player) {
        boolean hasDisc = false;
        boolean hasNetherite = false;
        for (ItemStack item : player.getInventory().getContents()) {
            DiscTier tier = DiscItems.tierOf(item);
            if (tier == null) continue;
            hasDisc = true;
            if (tier.ordinal() >= DiscTier.NETHERITE.ordinal()) hasNetherite = true;
        }
        if (hasDisc) award(player, ROOT);
        if (hasNetherite) {
            award(player, ROOT);
            award(player, DARK_ORBIT);
        }
    }
}

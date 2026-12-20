package com.example.throwingdisc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;

/** Kill counting, tier-ups and the "Disc Upgraded" title. */
public final class DiscLeveling {

    public record Result(ItemStack stack, DiscTier tier, boolean upgraded) {}

    private DiscLeveling() {}

    /** Adds one kill to a disc and upgrades it when it reaches the next tier's kill count. */
    public static Result addKill(ItemStack stack) {
        DiscTier tier = DiscItems.tierOf(stack);
        if (tier == null) return new Result(stack, null, false);
        int kills = DiscItems.killsOf(stack) + 1;
        DiscTier newTier = DiscTier.forKills(kills);
        if (newTier.ordinal() < tier.ordinal()) newTier = tier; // never downgrade (e.g. /tdisc give)
        ItemStack fresh = DiscItems.carryOver(stack, DiscItems.create(newTier, kills));
        return new Result(fresh, newTier, newTier != tier);
    }

    /** Big "Disc Upgraded" title with the new disc name (tier colours) underneath. */
    public static void celebrate(Player player, DiscTier tier) {
        if (player == null) return;
        player.showTitle(Title.title(
                Component.text("Disc Upgraded", NamedTextColor.WHITE),
                DiscItems.name(tier),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(800))));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        player.playSound(player.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 0.8f, 1.2f);
    }

    /** Action bar after a kill that didn't upgrade. */
    public static void showProgress(Player player, Result result) {
        if (player == null || result.tier() == null) return;
        DiscTier next = result.tier().next();
        int kills = DiscItems.killsOf(result.stack());
        if (next == null) {
            player.sendActionBar(Component.text("Kills: " + kills + "  (Max tier)", NamedTextColor.LIGHT_PURPLE));
        } else {
            int left = Math.max(1, next.killsRequired - kills);
            player.sendActionBar(Component.text("Kills: " + kills + "  Upgrade in " + left
                    + (left == 1 ? " kill" : " kills"), NamedTextColor.GRAY));
        }
    }
}

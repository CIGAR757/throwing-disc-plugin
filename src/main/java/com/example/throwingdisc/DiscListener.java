package com.example.throwingdisc;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import com.destroystokyo.paper.event.inventory.PrepareResultEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

public final class DiscListener implements Listener {
    private final ThrowingDiscPlugin plugin;

    public DiscListener(ThrowingDiscPlugin plugin) {
        this.plugin = plugin;
    }

    /** Remember how each player is moving, so a throw can carry their momentum. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!event.getFrom().getWorld().equals(event.getTo().getWorld())) return;
        org.bukkit.util.Vector delta = event.getTo().toVector().subtract(event.getFrom().toVector());
        if (delta.lengthSquared() > 100) return; // not real movement
        plugin.recordMotion(event.getPlayer(), delta);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.forgetMotion(event.getPlayer());
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Action action = event.getAction();
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack off = player.getInventory().getItemInOffHand();

        if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
            // let doors, chests etc. work unless sneaking
            if (action == Action.RIGHT_CLICK_BLOCK && !player.isSneaking()
                    && event.getClickedBlock() != null && event.getClickedBlock().getType().isInteractable()) {
                return;
            }
            EquipmentSlot hand = event.getHand();
            if (hand == EquipmentSlot.HAND && DiscItems.isDisc(main)) {
                event.setCancelled(true);
                plugin.throwDisc(player, false);
            } else if (hand == EquipmentSlot.OFF_HAND && DiscItems.isDisc(off) && !DiscItems.isDisc(main)) {
                // fires only when the main-hand item did nothing (sword, block in the air, etc.)
                event.setCancelled(true);
                plugin.throwDisc(player, true);
            }
        } else if ((action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) && player.isSneaking()) {
            if (tryGrapple(player)) {
                event.setCancelled(true);
            } else if (DiscItems.isDisc(off)) {
                event.setCancelled(true);
                plugin.throwDisc(player, true);
            }
        }
    }

    private boolean tryGrapple(Player player) {
        FlyingDisc flight = plugin.flightOf(player);
        return flight != null && flight.tryGrapple(player);
    }

    @EventHandler
    public void onMelee(EntityDamageByEntityEvent event) {
        if (plugin.discDamage) return;
        Entity damager = event.getDamager();
        if (damager instanceof Player player && player.isSneaking()) {
            if (tryGrapple(player)) {
                event.setCancelled(true);
            } else if (DiscItems.isDisc(player.getInventory().getItemInOffHand())) {
                event.setCancelled(true);
                plugin.throwDisc(player, true);
            }
        }
    }

    /** Kills upgrade the killer's disc. By default only player kills count (as in the video). */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;
        if (!(victim instanceof Player) && !DiscConfig.countMobKills) return;
        plugin.creditKill(killer);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.refreshDiscs(player);
        if (DiscConfig.giveOnFirstJoin && !player.hasPlayedBefore() && !plugin.hasDisc(player)) {
            player.getInventory().addItem(DiscItems.create(DiscTier.WOODEN, 0));
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        if (!DiscConfig.giveOnRespawnIfMissing) return;
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && !player.isDead() && !plugin.hasDisc(player)) {
                player.getInventory().addItem(DiscItems.create(DiscTier.WOODEN, 0));
            }
        }, 1L);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL && event.getEntity() instanceof Player) {
            event.setDamage(event.getDamage() * 0.5); // every player fall: half damage
        }
    }

    /** Discs are paper underneath: keep them out of crafting, cartography and grindstones. */
    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (DiscItems.isDisc(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    /** The crafter block (auto-crafting) gets the same rule as the crafting table. */
    @EventHandler(ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        if (DiscItems.isDisc(event.getResult())
                || (event.getBlock().getState() instanceof InventoryHolder holder
                && java.util.Arrays.stream(holder.getInventory().getContents()).anyMatch(DiscItems::isDisc))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPrepareResult(PrepareResultEvent event) {
        InventoryType type = event.getInventory().getType();
        if (type == InventoryType.ANVIL) {
            // renaming is fine; combining with other items is not
            ItemStack first = event.getInventory().getItem(0);
            ItemStack second = event.getInventory().getItem(1);
            if ((DiscItems.isDisc(first) && second != null && !second.getType().isAir()) || DiscItems.isDisc(second)) {
                event.setResult(null);
            }
            return;
        }
        for (ItemStack item : event.getInventory().getContents()) {
            if (DiscItems.isDisc(item)) {
                event.setResult(null);
                return;
            }
        }
    }

    /** Don't let a disc be sold as paper to villagers. */
    @EventHandler(ignoreCancelled = true)
    public void onMerchantClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getType() != InventoryType.MERCHANT) return;
        if (DiscItems.isDisc(event.getCurrentItem()) || DiscItems.isDisc(event.getCursor())
                || (event.getHotbarButton() >= 0
                && DiscItems.isDisc(event.getWhoClicked().getInventory().getItem(event.getHotbarButton())))) {
            event.setCancelled(true);
        }
    }
}

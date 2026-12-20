package com.example.throwingdisc;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class ThrowingDiscPlugin extends JavaPlugin {

    public volatile boolean discDamage;
    private ResourcePackManager resourcePacks;
    private final Set<FlyingDisc> flights = new HashSet<>();
    private final Set<ShadowDisc> shadows = new HashSet<>();
    private final Map<UUID, Long> lastThrow = new HashMap<>();
    /** Temporary cobwebs and the block each one replaced (grass, flowers, snow...), restored afterwards. */
    private final Map<Block, org.bukkit.block.data.BlockData> tempCobwebs = new HashMap<>();

    /** Each player's movement over their last move tick (server-side getVelocity() is ~0 when walking). */
    private final Map<UUID, Motion> motions = new HashMap<>();

    private record Motion(org.bukkit.util.Vector delta, int tick) {}

    public void recordMotion(Player player, org.bukkit.util.Vector delta) {
        motions.put(player.getUniqueId(), new Motion(delta, Bukkit.getCurrentTick()));
    }

    public void forgetMotion(Player player) {
        motions.remove(player.getUniqueId());
    }

    /** How far the player moved in the last tick, like the motion vanilla arrows inherit. */
    public org.bukkit.util.Vector motionOf(Player player) {
        Motion m = motions.get(player.getUniqueId());
        if (m == null || Bukkit.getCurrentTick() - m.tick() > 1) return new org.bukkit.util.Vector();
        return m.delta().clone();
    }

    public Set<FlyingDisc> flights() {
        return flights;
    }

    public Set<ShadowDisc> shadows() {
        return shadows;
    }

    @Override
    public void onEnable() {
        DiscItems.TIER_KEY = new NamespacedKey(this, "tier");
        DiscItems.KILLS_KEY = new NamespacedKey(this, "kills");
        DiscItems.ID_KEY = new NamespacedKey(this, "disc_id");
        DiscItems.KEEPSAKE_KEY = new NamespacedKey(this, "keepsake");
        saveDefaultConfig();
        DiscConfig.load(getConfig());
        DiscAdvancements.register();
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) DiscAdvancements.scan(p);
        }, 40L, 20L);
        Bukkit.getPluginManager().registerEvents(new DiscListener(this), this);
        resourcePacks = new ResourcePackManager(this);
        resourcePacks.load(getConfig());
        Bukkit.getPluginManager().registerEvents(resourcePacks, this);
        for (Player p : Bukkit.getOnlinePlayers()) refreshDiscs(p);
    }

    @Override
    public void onDisable() {
        for (FlyingDisc flight : new ArrayList<>(flights)) flight.forceReturn();
        flights.clear();
        for (ShadowDisc shadow : new ArrayList<>(shadows)) shadow.stop();
        shadows.clear();
        tempCobwebs.forEach((b, was) -> { if (b.getType() == Material.COBWEB) b.setBlockData(was, false); });
        tempCobwebs.clear();
    }

    public FlyingDisc flightOf(Player player) {
        for (FlyingDisc f : flights) if (f.ownerId().equals(player.getUniqueId())) return f;
        return null;
    }

    private final Map<UUID, Long> lastGrapple = new HashMap<>();

    /** Grapple cooldown (per tier; 0 = none). Shows the time left on the action bar. */
    public boolean grappleReady(Player player, long cooldownMs) {
        if (cooldownMs <= 0) return true;
        long now = System.currentTimeMillis();
        long left = cooldownMs - (now - lastGrapple.getOrDefault(player.getUniqueId(), 0L));
        if (left > 0) {
            player.sendActionBar(net.kyori.adventure.text.Component.text(
                    "Grapple ready in " + String.format("%.1f", left / 1000.0) + "s",
                    net.kyori.adventure.text.format.NamedTextColor.GRAY));
            return false;
        }
        lastGrapple.put(player.getUniqueId(), now);
        return true;
    }

    public void throwDisc(Player player, boolean offhand) {
        long now = System.currentTimeMillis();
        if (now - lastThrow.getOrDefault(player.getUniqueId(), 0L) < 200L) return;
        if (flightOf(player) != null) return; // one disc in the air at a time
        ItemStack held = offhand ? player.getInventory().getItemInOffHand() : player.getInventory().getItemInMainHand();
        DiscTier tier = DiscItems.tierOf(held);
        if (tier == null) return;
        lastThrow.put(player.getUniqueId(), now);
        ItemStack copy = held.getType() == DiscItems.BASE ? held.clone() : DiscItems.refresh(held);
        if (offhand) player.getInventory().setItemInOffHand(null);
        else player.getInventory().setItemInMainHand(null);
        new FlyingDisc(this, player, copy, tier, offhand).start();
        player.getWorld().playSound(player.getLocation(), Sound.ITEM_TRIDENT_THROW, 0.8f, 1.4f);
        player.swingMainHand();
    }

    /** Damage dealt by a disc or shadow disc, credited to the thrower. God discs "impale". */
    public void discHit(LivingEntity target, double amount, Player owner, DiscTier tier) {
        target.setNoDamageTicks(0);
        discDamage = true;
        try {
            if (owner == null) {
                target.damage(amount);
            } else if (tier == DiscTier.GOD) {
                target.damage(amount, DamageSource.builder(DamageType.TRIDENT)
                        .withCausingEntity(owner).withDirectEntity(owner).build());
            } else {
                target.damage(amount, owner);
            }
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "Disc damage failed", e);
        } finally {
            discDamage = false;
        }
        if (owner != null && DiscConfig.godBan && tier.has(DiscTier.Ability.BAN)
                && target instanceof Player victim && victim.isDead() && !victim.equals(owner)) {
            String by = owner.getName();
            int minutes = DiscConfig.godBanMinutes;
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (minutes > 0) {
                    victim.ban("Killed by a God Throwing Disc - banned for " + minutes
                            + (minutes == 1 ? " minute" : " minutes"), Duration.ofMinutes(minutes), by, true);
                } else {
                    victim.ban("Killed by a God Throwing Disc", (Instant) null, by, true);
                }
            }, 2L);
        }
    }

    /** Counts a kill on the killer's disc: the one in the air, else main hand, off hand, then inventory. */
    public void creditKill(Player killer) {
        FlyingDisc flight = flightOf(killer);
        if (flight != null) {
            flight.applyKill(killer);
            return;
        }
        PlayerInventory inv = killer.getInventory();
        int slot = -1;
        if (DiscItems.isDisc(inv.getItemInMainHand())) slot = inv.getHeldItemSlot();
        else if (DiscItems.isDisc(inv.getItemInOffHand())) slot = 40;
        else {
            ItemStack[] contents = inv.getContents();
            for (int i = 0; i < contents.length; i++) {
                if (DiscItems.isDisc(contents[i])) {
                    slot = i;
                    break;
                }
            }
        }
        if (slot < 0) return;
        ItemStack old = inv.getItem(slot);
        DiscTier before = DiscItems.tierOf(old);
        DiscLeveling.Result result = DiscLeveling.addKill(old);
        inv.setItem(slot, result.stack());
        removeCopies(killer, DiscItems.idOf(result.stack()), slot);
        if (result.upgraded()) {
            DiscLeveling.celebrate(killer, result.tier());
            if (earnsNetheriteBonus(old, before, result.tier())) giveNetheriteBonus(killer);
        } else {
            DiscLeveling.showProgress(killer, result);
        }
    }

    /** Removes every other copy of the same disc (same id) from the player's inventory and cursor. */
    public void removeCopies(Player player, String id, int keepSlot) {
        if (id == null) return;
        PlayerInventory inv = player.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (i != keepSlot && id.equals(DiscItems.idOf(contents[i]))) inv.setItem(i, null);
        }
        if (id.equals(DiscItems.idOf(player.getItemOnCursor()))) player.setItemOnCursor(null);
    }

    /** Netherite -> God: the player also keeps a Netherite disc. Every other upgrade just replaces the disc. */
    public boolean earnsNetheriteBonus(ItemStack old, DiscTier from, DiscTier to) {
        return from == DiscTier.NETHERITE && to == DiscTier.GOD && !DiscItems.isKeepsake(old);
    }

    /** The kept Netherite disc. It is marked, so it can never give another one. */
    public static ItemStack netheriteKeepsake() {
        ItemStack keep = DiscItems.create(DiscTier.NETHERITE, DiscTier.NETHERITE.killsRequired);
        keep.editMeta(m -> m.getPersistentDataContainer().set(DiscItems.KEEPSAKE_KEY,
                org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1));
        return keep;
    }

    public void giveNetheriteBonus(Player player) {
        if (player == null) return;
        player.getInventory().addItem(netheriteKeepsake()).values()
                .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
    }

    /** Rebuilds every disc a player carries (new tooltip layout / migrates pre-2.0 discs). */
    public void refreshDiscs(Player player) {
        PlayerInventory inv = player.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (DiscItems.isDisc(contents[i])) inv.setItem(i, DiscItems.refresh(contents[i]));
        }
    }

    public boolean hasDisc(Player player) {
        if (flightOf(player) != null) return true;
        for (ItemStack item : player.getInventory().getContents()) if (DiscItems.isDisc(item)) return true;
        return false;
    }

    /** Web at an entity's feet; if that block is solid (slab, path, soul sand...), the block above. */
    public void webEntity(org.bukkit.entity.Entity e, int ticks) {
        Block feet = e.getLocation().getBlock();
        if (!placeTempCobweb(feet, ticks)) placeTempCobweb(feet.getRelative(org.bukkit.block.BlockFace.UP), ticks);
    }

    public boolean placeTempCobweb(Block block, int ticks) {
        Material type = block.getType();
        // air, or something soft like grass/flowers/snow layers (not water or lava)
        if (!type.isAir() && type != Material.COBWEB && (!block.isReplaceable() || block.isLiquid())) return false;
        if (!tempCobwebs.containsKey(block)) {
            if (type == Material.COBWEB) return false; // a real cobweb: leave it alone
            tempCobwebs.put(block, block.getBlockData());
            block.setType(Material.COBWEB, false);
        }
        Bukkit.getScheduler().runTaskLater(this, () -> {
            org.bukkit.block.data.BlockData was = tempCobwebs.get(block);
            if (was == null) return;
            if (block.getType() != Material.COBWEB) { tempCobwebs.remove(block); pendingCobweb.remove(block); return; }
            if (pendingCobweb.merge(block, -1, Integer::sum) > 0) return; // a later hit refreshed it
            pendingCobweb.remove(block);
            tempCobwebs.remove(block);
            block.setBlockData(was, false);
        }, ticks);
        pendingCobweb.merge(block, 1, Integer::sum);
        return true;
    }

    /** Timers still running per temporary cobweb, so a repeat hit extends it instead of cutting it short. */
    private final Map<Block, Integer> pendingCobweb = new HashMap<>();

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> giveCommand(sender, args);
            case "all" -> giveAllCommand(sender, args);
            case "upgrade" -> changeTierCommand(sender, true);
            case "degrade" -> changeTierCommand(sender, false);
            case "ban" -> banCommand(sender, args);
            case "reload" -> {
                reloadConfig();
                DiscConfig.load(getConfig());
                resourcePacks.load(getConfig());
                for (Player p : Bukkit.getOnlinePlayers()) refreshDiscs(p);
                sender.sendMessage("ThrowingDisc config reloaded.");
            }
            default -> {
                sender.sendMessage("/tdisc give <tier> [player]  - get a disc");
                sender.sendMessage("/tdisc all [player]  - every disc, Wooden to God");
                sender.sendMessage("/tdisc upgrade  - held disc goes up one tier");
                sender.sendMessage("/tdisc degrade  - held disc goes down one tier");
                sender.sendMessage("/tdisc ban <on|off>  - God disc kill bans (now " + (DiscConfig.godBan ? "on" : "off") + ")");
                sender.sendMessage("/tdisc reload");
                sender.sendMessage("Tiers: " + String.join(", ", tierNames()));
            }
        }
        return true;
    }

    private void giveCommand(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("Usage: /tdisc give <tier> [player]. Tiers: " + String.join(", ", tierNames()));
            return;
        }
        DiscTier tier = DiscTier.parse(args[1]);
        if (tier == null) {
            sender.sendMessage("Unknown tier: " + args[1] + ". Tiers: " + String.join(", ", tierNames()));
            return;
        }
        Player target = args.length > 2 ? Bukkit.getPlayer(args[2]) : (sender instanceof Player p ? p : null);
        if (target == null) {
            sender.sendMessage("Player not found.");
            return;
        }
        target.getInventory().addItem(DiscItems.create(tier, tier.killsRequired))
                .values().forEach(left -> target.getWorld().dropItemNaturally(target.getLocation(), left));
        sender.sendMessage("Gave " + tier.display + " Throwing Disc to " + target.getName());
    }

    /** /tdisc all [player]: one disc of every tier, in order Wooden to God. */
    private void giveAllCommand(CommandSender sender, String[] args) {
        Player target = args.length > 1 ? Bukkit.getPlayer(args[1]) : (sender instanceof Player p ? p : null);
        if (target == null) {
            sender.sendMessage("Player not found.");
            return;
        }
        for (DiscTier tier : DiscTier.values()) {
            target.getInventory().addItem(DiscItems.create(tier, tier.killsRequired))
                    .values().forEach(left -> target.getWorld().dropItemNaturally(target.getLocation(), left));
        }
        sender.sendMessage("Gave every Throwing Disc (Wooden to God) to " + target.getName());
    }

    /** /tdisc upgrade | degrade: moves the held disc one tier up or down. */
    private void changeTierCommand(CommandSender sender, boolean up) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only.");
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        DiscTier tier = DiscItems.tierOf(held);
        if (tier == null) {
            sender.sendMessage("Hold a throwing disc in your main hand.");
            return;
        }
        DiscTier target = up ? tier.next() : (tier.ordinal() == 0 ? null : DiscTier.values()[tier.ordinal() - 1]);
        if (target == null) {
            sender.sendMessage(up ? "This disc is already max tier (God)." : "This disc is already the lowest tier (Wooden).");
            return;
        }
        ItemStack fresh = DiscItems.carryOver(held, DiscItems.create(target, target.killsRequired));
        player.getInventory().setItemInMainHand(fresh);
        removeCopies(player, DiscItems.idOf(fresh), player.getInventory().getHeldItemSlot());
        if (up) {
            DiscLeveling.celebrate(player, target);
            if (earnsNetheriteBonus(held, tier, target)) giveNetheriteBonus(player);
        } else {
            sender.sendMessage("Disc degraded to " + target.display + " Throwing Disc.");
        }
    }

    /** /tdisc ban on|off: turns God disc kill bans on or off (saved to config). */
    private void banCommand(CommandSender sender, String[] args) {
        if (args.length < 2 || !(args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
            sender.sendMessage("Usage: /tdisc ban <on|off>. Currently " + (DiscConfig.godBan ? "on" : "off") + ".");
            return;
        }
        boolean on = args[1].equalsIgnoreCase("on");
        reloadConfig(); // pick up edits made to config.yml since startup so the save keeps them
        if (!getConfig().contains("kills-required", true)) {
            sender.sendMessage("config.yml could not be read (check it for typos). Not saving, so it isn't overwritten.");
            return;
        }
        DiscConfig.load(getConfig());
        DiscConfig.godBan = on;
        getConfig().set("god-disc-bans-on-player-kill", on);
        saveConfig();
        for (Player p : Bukkit.getOnlinePlayers()) refreshDiscs(p);
        sender.sendMessage("God disc kill bans are now " + (on ? "ON (" + DiscConfig.godBanMinutes + " min)" : "OFF") + ".");
    }

    private static List<String> tierNames() {
        return Arrays.stream(DiscTier.values()).map(t -> t.name().toLowerCase(Locale.ROOT)).toList();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("give", "all", "upgrade", "degrade", "ban", "reload");
        if (args.length == 2 && args[0].equalsIgnoreCase("all")) return null; // player names
        if (args.length == 2 && args[0].equalsIgnoreCase("ban")) return List.of("on", "off");
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) return tierNames();
        if (args.length == 3 && args[0].equalsIgnoreCase("give")) return null; // player names
        return List.of();
    }
}

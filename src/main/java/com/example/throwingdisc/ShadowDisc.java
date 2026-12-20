package com.example.throwingdisc;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.UUID;

/** God disc ability: a purple shadow copy that flies to one nearby enemy and hits it for half damage. */
public final class ShadowDisc extends BukkitRunnable {
    private static final Particle.DustOptions PURPLE = new Particle.DustOptions(Color.fromRGB(140, 30, 200), 1.3f);

    private final ThrowingDiscPlugin plugin;
    private final UUID ownerId;
    private final DiscTier tier;
    private final LivingEntity target;
    private final ItemDisplay display;
    private Location pos;
    private int age;
    private float spin;

    public ShadowDisc(ThrowingDiscPlugin plugin, UUID ownerId, ItemStack item, DiscTier tier,
                      Location from, LivingEntity target) {
        this.plugin = plugin;
        this.ownerId = ownerId;
        this.tier = tier;
        this.target = target;
        this.pos = from.clone();
        this.display = from.getWorld().spawn(from, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.FIXED);
            d.setTeleportDuration(2);
            d.setInterpolationDuration(2);
            d.setViewRange(1.0f);
            d.setBrightness(new Display.Brightness(4, 4));
            d.setTransformation(new Transformation(new Vector3f(),
                    new Quaternionf().rotateX((float) (Math.PI / 2)),
                    new Vector3f(0.9f, 0.9f, 0.9f), new Quaternionf()));
        });
    }

    public void start() {
        plugin.shadows().add(this);
        runTaskTimer(plugin, 1L, 1L);
        pos.getWorld().playSound(pos, Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 1.8f);
    }

    @Override
    public void run() {
        if (++age > 40 || !display.isValid() || !target.isValid() || target.isDead()
                || !target.getWorld().equals(pos.getWorld())) {
            stop();
            return;
        }
        Vector to = target.getBoundingBox().getCenter().subtract(pos.toVector());
        double dist = to.length();
        if (dist < 0.9) {
            Player owner = Bukkit.getPlayer(ownerId);
            plugin.discHit(target, tier.damage / 2.0, owner, tier);
            target.getWorld().spawnParticle(Particle.DUST, target.getLocation().add(0, 1, 0), 25, 0.3, 0.5, 0.3, 0, PURPLE);
            target.getWorld().spawnParticle(Particle.PORTAL, target.getLocation().add(0, 1, 0), 30, 0.3, 0.5, 0.3, 0.4);
            target.getWorld().playSound(target.getLocation(), Sound.ENTITY_ARROW_HIT, 0.7f, 0.7f);
            stop();
            return;
        }
        pos.add(to.multiply(Math.min(1.3, dist) / dist));
        pos.getWorld().spawnParticle(Particle.DUST, pos, 3, 0.08, 0.08, 0.08, 0, PURPLE);
        spin += 0.9f;
        display.setTransformation(new Transformation(new Vector3f(),
                new Quaternionf().rotateY(spin).rotateX((float) (Math.PI / 2)),
                new Vector3f(0.9f, 0.9f, 0.9f), new Quaternionf()));
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(2);
        display.teleport(pos);
    }

    public void stop() {
        plugin.shadows().remove(this);
        if (display.isValid()) display.remove();
        try {
            cancel();
        } catch (IllegalStateException ignored) {
        }
    }
}

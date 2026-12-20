package com.example.throwingdisc;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class FlyingDisc extends BukkitRunnable {

    private enum Phase { OUT, SLOWING, RETURNING }

    /** Cap on the thrower's movement added to a throw (blocks/tick), e.g. for elytra or grapple launches. */
    private static final double MAX_INHERIT = 2.0;
    /** Iron only: just above max fall speed (~3.92), so the disc outruns a falling thrower. */
    private static final double MAX_INHERIT_IRON = 4.0;

    private final ThrowingDiscPlugin plugin;
    private final UUID ownerId;
    private DiscTier tier;
    private final boolean offhand;
    private final int mainSlot;
    private ItemStack stack;
    private final ItemDisplay display;
    private final Set<UUID> alreadyHit = new HashSet<>();
    private final Set<UUID> shadowHit = new HashSet<>();
    private final Set<UUID> mobsKilled = new HashSet<>();
    private Location pos;
    private Vector vel;
    private Phase phase = Phase.OUT;
    private double speed;
    private double range;
    private double travelled;
    private double returnSpeed;
    private int bounces;
    private int age;
    private float spin;
    private boolean finished;
    /** Netherite became God in the air: give the kept Netherite once this disc is back in the hand. */
    private boolean bonusPending;
    private LivingEntity pursuitTarget;
    private int pursuitStart;
    private int nextPursuitHit;

    public FlyingDisc(ThrowingDiscPlugin plugin, Player player, ItemStack stack, DiscTier tier, boolean offhand) {
        this.plugin = plugin;
        this.ownerId = player.getUniqueId();
        this.stack = stack;
        this.tier = tier;
        this.offhand = offhand;
        this.mainSlot = player.getInventory().getHeldItemSlot();
        this.speed = tier.speed;
        this.range = tier.range;
        Vector dir = player.getEyeLocation().getDirection();
        this.pos = player.getEyeLocation().add(dir.clone().multiply(0.6)).subtract(0, 0.15, 0);
        pos.setYaw(0f);   // keep the disc flat: don't inherit the player's look angle
        pos.setPitch(0f);
        // like arrows: the thrower's own movement is added to the throw
        Vector inherit = plugin.motionOf(player);
        if (player.isOnGround()) inherit.setY(0); // vanilla ignores vertical motion on the ground
        double cap = tier == DiscTier.IRON ? MAX_INHERIT_IRON : MAX_INHERIT;
        if (inherit.length() > cap) inherit.normalize().multiply(cap);
        this.vel = dir.clone().multiply(speed).add(inherit);
        this.speed = Math.max(vel.length(), 0.3);
        ItemStack visual = stack.clone();
        this.display = pos.getWorld().spawn(pos, ItemDisplay.class, d -> {
            d.setItemStack(visual);
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.FIXED);
            d.setTeleportDuration(2);
            d.setInterpolationDuration(0); // appear flat at once; render() uses 2 per tick
            d.setViewRange(1.5f);
            d.setTransformation(new Transformation(new Vector3f(),
                    new Quaternionf().rotateX((float) (Math.PI / 2)),
                    new Vector3f(1.3f, 1.3f, 1.3f), new Quaternionf()));
        });
    }

    public UUID ownerId() {
        return ownerId;
    }

    public void start() {
        plugin.flights().add(this);
        runTaskTimer(plugin, 1L, 1L);
    }

    @Override
    public void run() {
        try {
            step();
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Throwing disc error", e);
            finish(Bukkit.getPlayer(ownerId), true);
        }
    }

    private void step() {
        Player owner = Bukkit.getPlayer(ownerId);
        if (finished || !display.isValid()) {
            finish(owner, true);
            return;
        }
        if (++age > (pursuitTarget != null ? 600 : 300)) {
            finish(owner, false);
            return;
        }
        if (pursuitTarget != null) {
            if (pursue()) {
                advance(owner, false);
                if (!finished) render();
                return;
            }
            startReturning();
        }
        switch (phase) {
            case OUT -> {
                if (tier.has(DiscTier.Ability.HOMING)) home(owner);
                advance(owner, true);
                if (!finished && phase == Phase.OUT && travelled >= range) phase = Phase.SLOWING;
            }
            case SLOWING -> {
                vel.multiply(0.6);
                advance(owner, false);
                if (!finished && vel.length() < 0.18) startReturning();
            }
            case RETURNING -> {
                if (owner == null || owner.isDead() || !owner.getWorld().equals(pos.getWorld())) {
                    finish(owner, false);
                    return;
                }
                Vector toOwner = owner.getEyeLocation().subtract(0, 0.4, 0).toVector().subtract(pos.toVector());
                if (toOwner.length() < 1.3) {
                    finish(owner, false);
                    return;
                }
                returnSpeed = Math.min(returnSpeed + 0.12, Math.max(speed, 1.0));
                vel = toOwner.clone().normalize().multiply(Math.min(returnSpeed, toOwner.length()));
                advance(owner, false);
            }
        }
        if (!finished) render();
    }

    private void startReturning() {
        pursuitTarget = null;
        phase = Phase.RETURNING;
        alreadyHit.clear();
        returnSpeed = 0.3;
    }

    /** God disc: chase the locked target (through walls) until it dies. False = stop pursuing. */
    private boolean pursue() {
        LivingEntity t = pursuitTarget;
        if (!t.isValid() || t.isDead() || !t.getWorld().equals(pos.getWorld())
                || t.getLocation().distanceSquared(pos) > 64 * 64 || age - pursuitStart > 400
                || (t instanceof Player p && (!p.isOnline() || p.getGameMode() == GameMode.SPECTATOR))) {
            return false;
        }
        if (age >= nextPursuitHit) alreadyHit.remove(t.getUniqueId()); // may hit it again
        Vector to = t.getBoundingBox().getCenter().subtract(pos.toVector());
        double s = Math.max(speed, 1.2);
        vel = to.lengthSquared() < 1.0E-6 ? vel : to.normalize().multiply(Math.min(s, to.length() + 0.3));
        return true;
    }

    /** Diamond/Netherite: bend the flight toward the nearest enemy in front. */
    private void home(Player owner) {
        Vector dir = vel.clone().normalize();
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : pos.getWorld().getNearbyEntities(pos, 7, 7, 7, e -> isEnemy(owner, e))) {
            if (alreadyHit.contains(e.getUniqueId())) continue;
            Vector to = ((LivingEntity) e).getBoundingBox().getCenter().subtract(pos.toVector());
            double d = to.length();
            if (d < 1.0E-3 || dir.dot(to.clone().multiply(1 / d)) < 0.3) continue;
            if (d < bestD) {
                bestD = d;
                best = (LivingEntity) e;
            }
        }
        if (best == null) return;
        Vector to = best.getBoundingBox().getCenter().subtract(pos.toVector()).normalize();
        double len = vel.length();
        vel = dir.multiply(0.78).add(to.multiply(0.22)).normalize().multiply(len);
    }

    private void advance(Player owner, boolean collideBlocks) {
        World world = pos.getWorld();
        double len = vel.length();
        if (len < 1.0E-6) return;
        Vector dir = vel.clone().normalize();
        Vector from = pos.toVector();
        Vector to = from.clone().add(vel);
        RayTraceResult blockHit = null;
        if (collideBlocks) {
            RayTraceResult ray = world.rayTraceBlocks(pos, dir, len, FluidCollisionMode.NEVER, true);
            if (ray != null && ray.getHitBlock() != null) {
                Block block = ray.getHitBlock();
                if (block.getType() == Material.DECORATED_POT) {
                    block.breakNaturally();
                } else {
                    blockHit = ray;
                }
            }
        }
        if (blockHit != null) to = blockHit.getHitPosition();

        hitEntities(owner, from, to);
        if (finished) return;
        travelled += from.distance(to);

        if (blockHit != null && pursuitTarget == null) {
            BlockFace face = blockHit.getHitBlockFace();
            Vector normal = face == null ? dir.clone().multiply(-1) : face.getDirection();
            pos = to.clone().add(normal.clone().multiply(0.15)).toLocation(world);
            world.playSound(pos, Sound.ITEM_TRIDENT_HIT_GROUND, 0.8f, 1.6f);
            world.spawnParticle(Particle.CRIT, pos, 6, 0.1, 0.1, 0.1, 0.1);
            if (bounces >= tier.bounces) {
                startReturning(); // out of bounces: fly home
                return;
            }
            double dot = vel.dot(normal);
            vel = vel.clone().subtract(normal.clone().multiply(2.0 * dot));
            speed = Math.min(speed * 1.25, 3.0);
            range += DiscTier.BOUNCE_RANGE;
            bounces++;
            vel.normalize().multiply(speed);
        } else {
            pos = to.toLocation(world);
        }
    }

    private void hitEntities(Player owner, Vector from, Vector to) {
        World world = pos.getWorld();
        Vector seg = to.clone().subtract(from);
        double segLen = seg.length();
        Vector segDir = segLen < 1.0E-6 ? new Vector(0, 0, 1) : seg.clone().normalize();
        BoundingBox sweep = BoundingBox.of(from, to).expand(0.5);

        // caught by the thrower
        // Iron: never on the way out, so a falling thrower who overtakes the disc doesn't catch it
        boolean catchable = tier == DiscTier.IRON ? phase != Phase.OUT : (travelled > 2.0 || phase != Phase.OUT);
        if (owner != null && !owner.isDead() && pursuitTarget == null && catchable) {
            BoundingBox box = owner.getBoundingBox().expand(0.3);
            if (box.contains(from) || box.contains(to)
                    || (segLen > 1.0E-6 && box.rayTrace(from, segDir, segLen) != null)) {
                finish(owner, false);
                return;
            }
        }

        for (Entity entity : world.getNearbyEntities(sweep, e -> canHit(owner, e))) {
            BoundingBox box = entity.getBoundingBox().expand(0.3);
            if (!box.contains(from)) {
                if (segLen < 1.0E-6 || box.rayTrace(from, segDir, segLen) == null) continue;
            }
            alreadyHit.add(entity.getUniqueId());
            LivingEntity target = (LivingEntity) entity;
            double damage = tier.damage;
            if (tier.has(DiscTier.Ability.LIGHTNING)) {
                world.strikeLightningEffect(target.getLocation());
                damage += 2.0;
            }
            plugin.discHit(target, damage, owner, tier);
            target.setVelocity(target.getVelocity().add(segDir.clone().multiply(0.45).setY(0.12)));
            world.playSound(target.getLocation(), Sound.ENTITY_ARROW_HIT, 0.8f, 1.2f);

            boolean killed = target.isDead();
            if (tier.has(DiscTier.Ability.COBWEB)) {
                // no knockback, so the enemy stays inside the web instead of being pushed out of it
                Vector v = target.getVelocity();
                if (!killed) target.setVelocity(new Vector(0, Math.min(v.getY(), 0), 0));
                // web the exact block the enemy is in; on a kill, right where it died
                plugin.webEntity(target, killed ? 100 : 60); // kill webs last 5s: time to land in them
            }
            if (!killed) applyEffects(target);
            if (killed && target instanceof Mob && mobsKilled.add(target.getUniqueId())
                    && mobsKilled.size() >= 5 && owner != null) {
                DiscAdvancements.award(owner, DiscAdvancements.OLYMPIC);
            }

            if (tier.has(DiscTier.Ability.SHADOW)) spawnShadows(owner, target);
            if (tier.has(DiscTier.Ability.PURSUIT)) {
                if (target == pursuitTarget) {
                    nextPursuitHit = age + 10;
                    if (killed) {
                        startReturning();
                        return;
                    }
                } else if (pursuitTarget == null && !killed && isEnemy(owner, target)) {
                    pursuitTarget = target;
                    pursuitStart = age;
                    nextPursuitHit = age + 10;
                }
            }
            if (finished) return;
        }
    }

    private void applyEffects(LivingEntity target) {
        if (tier.has(DiscTier.Ability.SLOW)) {
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1));
        }
        if (tier.has(DiscTier.Ability.FIRE)) {
            target.setFireTicks(Math.max(target.getFireTicks(), 60));
        }
        if (tier.has(DiscTier.Ability.WITHER)) {
            target.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 60, 0));
        }
    }

    /** God disc: a shadow disc flies to every other enemy within 10 blocks (each once per throw). */
    private void spawnShadows(Player owner, LivingEntity hit) {
        Location from = hit.getBoundingBox().getCenter().toLocation(hit.getWorld());
        for (Entity e : hit.getWorld().getNearbyEntities(from, 10, 10, 10, e -> isEnemy(owner, e))) {
            if (e.equals(hit) || e.getLocation().distanceSquared(from) > 100) continue;
            if (!shadowHit.add(e.getUniqueId())) continue;
            new ShadowDisc(plugin, ownerId, stack.clone(), tier, from, (LivingEntity) e).start();
        }
        shadowHit.add(hit.getUniqueId());
    }

    private boolean canHit(Player owner, Entity entity) {
        if (!(entity instanceof LivingEntity) || entity.isDead() || entity.equals(display)
                || entity instanceof ArmorStand || alreadyHit.contains(entity.getUniqueId())) {
            return false;
        }
        if (owner != null && entity.getUniqueId().equals(owner.getUniqueId())) return false;
        return !(entity instanceof Player p) || p.getGameMode() != GameMode.SPECTATOR;
    }

    /** Players and hostile mobs (or mobs targeting the owner); never the owner or their pets. */
    public static boolean isEnemy(Player owner, Entity e) {
        if (!(e instanceof LivingEntity le) || le.isDead() || e instanceof ArmorStand) return false;
        if (owner != null && e.getUniqueId().equals(owner.getUniqueId())) return false;
        if (e instanceof Player p) {
            return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
        }
        if (e instanceof Tameable t && t.isTamed() && owner != null
                && owner.getUniqueId().equals(t.getOwnerUniqueId())) {
            return false;
        }
        if (e instanceof Enemy) return true;
        return e instanceof Mob m && owner != null && owner.equals(m.getTarget());
    }

    /** Sneak + left-click while looking at the flying disc: pull the player to it and recall it. */
    public boolean tryGrapple(Player player) {
        if (finished || !tier.has(DiscTier.Ability.GRAPPLE) || !player.getWorld().equals(pos.getWorld())) return false;
        // the arm swing from the throw itself arrives as a left-click: ignore it
        if (age < 8) return false;
        Vector eye = player.getEyeLocation().toVector();
        Vector to = pos.toVector().subtract(eye);
        double dist = to.length();
        // lower tiers pull weaker, reach less and wait longer; God has no cooldown
        // maxUp caps the upward speed: this is what stops the big launches into the sky
        double perBlock, maxPull, lift, maxUp;
        long cooldown;
        switch (tier) {
            case GOLD ->      { perBlock = 0.07;  maxPull = 1.3; lift = 0.05; maxUp = 0.60; cooldown = 500; }
            case DIAMOND ->   { perBlock = 0.085; maxPull = 1.6; lift = 0.08; maxUp = 0.70; cooldown = 375; }
            case NETHERITE -> { perBlock = 0.10;  maxPull = 1.9; lift = 0.10; maxUp = 0.80; cooldown = 250; }
            default ->        { perBlock = 0.12;  maxPull = 2.3; lift = 0.15; maxUp = 0.90; cooldown = 0; }
        }
        // boost: 3x on every grapple tier (pull, lift and height cap), so God stays strongest
        double boost = 3.0;
        perBlock *= boost;
        maxPull *= boost;
        lift *= boost;
        maxUp *= boost;
        if (dist < 1.5 || dist > 48) return false;
        double angle = player.getEyeLocation().getDirection().angle(to);
        if (angle > Math.max(0.12, Math.atan(1.6 / dist))) return false;
        if (!plugin.grappleReady(player, cooldown)) return false;

        double strength = Math.min(0.5 + dist * perBlock, maxPull);
        Vector launch = to.clone().normalize().multiply(strength);
        launch.setY(Math.min(launch.getY() + lift, maxUp));
        player.setVelocity(launch);
        player.setFallDistance(0);
        player.getWorld().playSound(player.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 0.8f);
        player.getWorld().spawnParticle(Particle.CLOUD, player.getLocation(), 8, 0.2, 0.1, 0.2, 0.02);
        startReturning();
        returnSpeed = 0.6;
        return true;
    }

    /** The owner got a kill while the disc was in the air: count it on this disc. */
    public void applyKill(Player owner) {
        if (finished || stack == null) return;
        DiscTier before = tier;
        ItemStack old = stack;
        DiscLeveling.Result result = DiscLeveling.addKill(stack);
        stack = result.stack();
        tier = result.tier();
        if (display.isValid()) display.setItemStack(stack.clone());
        if (result.upgraded()) {
            DiscLeveling.celebrate(owner, tier);
            if (plugin.earnsNetheriteBonus(old, before, tier)) bonusPending = true;
        } else {
            DiscLeveling.showProgress(owner, result);
        }
    }

    private void render() {
        spin += 0.9f;
        display.setTransformation(new Transformation(new Vector3f(),
                new Quaternionf().rotateY(spin).rotateX((float) (Math.PI / 2)),
                new Vector3f(1.3f, 1.3f, 1.3f), new Quaternionf()));
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(2);
        display.teleport(pos);
    }

    public void finish(Player owner, boolean force) {
        if (finished && !force) return;
        finished = true;
        cancelQuietly();
        plugin.flights().remove(this);
        if (display.isValid()) display.remove();
        if (stack == null) return;

        Location at = pos;
        if (owner != null && owner.isOnline() && !owner.isDead()) {
            PlayerInventory inv = owner.getInventory();
            plugin.removeCopies(owner, DiscItems.idOf(stack), -1); // e.g. creative mode keeping the thrown disc
            boolean placed = false;
            if (offhand) {
                if (inv.getItemInOffHand().getType().isAir()) {
                    inv.setItemInOffHand(stack);
                    placed = true;
                }
            } else if (inv.getItem(mainSlot) == null || inv.getItem(mainSlot).getType().isAir()) {
                inv.setItem(mainSlot, stack);
                placed = true;
            }
            if (!placed) {
                inv.addItem(stack).values().forEach(left -> owner.getWorld().dropItemNaturally(owner.getLocation(), left));
            }
            owner.playSound(owner.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.4f, 1.6f);
            if (bonusPending) plugin.giveNetheriteBonus(owner);
        } else {
            at.getWorld().dropItemNaturally(at, stack);
            if (bonusPending) at.getWorld().dropItemNaturally(at, ThrowingDiscPlugin.netheriteKeepsake());
        }
        bonusPending = false;
        stack = null;
    }

    public void forceReturn() {
        finish(Bukkit.getPlayer(ownerId), true);
    }

    private void cancelQuietly() {
        try {
            cancel();
        } catch (IllegalStateException ignored) {
        }
    }
}

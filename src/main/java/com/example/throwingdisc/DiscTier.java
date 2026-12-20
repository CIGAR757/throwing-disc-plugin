package com.example.throwingdisc;

import net.kyori.adventure.text.format.TextColor;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * The nine disc tiers, in upgrade order (one tier per player kill, God needs 9 kills).
 * Coal, Gold and God stats/abilities are copied from the video's tooltips; the rest are filled in between.
 */
public enum DiscTier {
    //          display      dmg  range bounces sharp speed  kills  name gradient            abilities
    WOODEN   ("Wooden",    3.0, 11, 3, 0, 1.00, 0, 0x7A5230, 0xC8955C),
    STONE    ("Stone",     4.0, 12, 3, 1, 1.05, 1, 0x8A8A8A, 0xC6C6C6, Ability.SLOW),
    COAL     ("Coal",      4.5, 13, 4, 2, 1.10, 2, 0x3A3A3A, 0xFF9E4A, Ability.FIRE),
    COPPER   ("Copper",    5.0, 14, 4, 2, 1.15, 3, 0xE0775A, 0xF2B49B, Ability.LIGHTNING),
    IRON     ("Iron",      6.0, 15, 4, 3, 1.25, 4, 0xBDBDBD, 0xEDEDED, Ability.COBWEB),
    GOLD     ("Gold",      6.5, 16, 5, 3, 1.25, 5, 0xFFB52E, 0xFFE066, Ability.GRAPPLE),
    DIAMOND  ("Diamond",   7.0, 17, 5, 4, 1.30, 6, 0x2BB5B5, 0x8CFFFF, Ability.GRAPPLE, Ability.HOMING),
    NETHERITE("Netherite", 8.0, 18, 5, 4, 1.35, 7, 0x5A4D60, 0xB6A9BE, Ability.GRAPPLE, Ability.HOMING, Ability.WITHER),
    GOD      ("God",       9.0, 20, 6, 5, 1.45, 9, 0, 0, Ability.GRAPPLE, Ability.PURSUIT, Ability.SHADOW, Ability.BAN);

    public enum Ability { SLOW, FIRE, LIGHTNING, GRAPPLE, COBWEB, HOMING, WITHER, PURSUIT, SHADOW, BAN }

    /** Extra range each wall bounce adds ("+7 blocks each"). */
    public static final double BOUNCE_RANGE = 7.0;

    public final String id;
    public final String display;
    public final double damage;
    public final int range;
    public final int bounces;
    public final int sharpness;
    public final double speed;
    public final int defaultKills;
    public final TextColor from;
    public final TextColor to;
    private final Set<Ability> abilities;
    /** Total kills needed to reach this tier (from config, defaults above). */
    public int killsRequired;

    DiscTier(String display, double damage, int range, int bounces, int sharpness, double speed,
             int kills, int from, int to, Ability... abilities) {
        this.id = name().toLowerCase(Locale.ROOT) + "_throwing_disc";
        this.display = display;
        this.damage = damage;
        this.range = range;
        this.bounces = bounces;
        this.sharpness = sharpness;
        this.speed = speed;
        this.defaultKills = kills;
        this.killsRequired = kills;
        this.from = TextColor.color(from);
        this.to = TextColor.color(to);
        this.abilities = abilities.length == 0 ? EnumSet.noneOf(Ability.class) : EnumSet.of(abilities[0], abilities);
    }

    public boolean has(Ability ability) {
        return abilities.contains(ability);
    }

    public DiscTier next() {
        DiscTier[] all = values();
        return ordinal() + 1 < all.length ? all[ordinal() + 1] : null;
    }

    /** Highest tier a disc with this many kills has earned. */
    public static DiscTier forKills(int kills) {
        DiscTier best = WOODEN;
        for (DiscTier t : values()) if (kills >= t.killsRequired) best = t;
        return best;
    }

    /** Reads a stored tier name, mapping names from older plugin versions. */
    public static DiscTier parse(String name) {
        if (name == null) return null;
        String n = name.toUpperCase(Locale.ROOT);
        if (n.equals("GOLDEN")) return GOLD;
        try {
            return valueOf(n);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

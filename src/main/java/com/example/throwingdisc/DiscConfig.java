package com.example.throwingdisc;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.Locale;

/** Settings from config.yml. */
public final class DiscConfig {
    public static boolean countMobKills = false;
    public static boolean giveOnFirstJoin = true;
    public static boolean giveOnRespawnIfMissing = true;
    public static boolean godBan = true;
    /** Ban length in minutes; 0 or less = permanent. */
    public static int godBanMinutes = 15;

    private DiscConfig() {}

    public static void load(FileConfiguration config) {
        countMobKills = config.getBoolean("count-mob-kills", false);
        giveOnFirstJoin = config.getBoolean("give-wooden-disc-on-first-join", true);
        giveOnRespawnIfMissing = config.getBoolean("give-wooden-disc-on-respawn-if-missing", true);
        godBan = config.getBoolean("god-disc-bans-on-player-kill", true);
        godBanMinutes = config.getInt("god-disc-ban-minutes", 15);
        int prev = 0;
        for (DiscTier tier : DiscTier.values()) {
            int v = tier == DiscTier.WOODEN ? 0
                    : config.getInt("kills-required." + tier.name().toLowerCase(Locale.ROOT), tier.defaultKills);
            v = Math.max(v, prev + (tier == DiscTier.WOODEN ? 0 : 1)); // keep tiers strictly increasing
            tier.killsRequired = v;
            prev = v;
        }
    }
}

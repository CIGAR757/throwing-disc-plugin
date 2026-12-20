package com.example.throwingdisc;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Sends the server resource pack on every join and retries when the download fails.
 *
 * The pack is sent as "not required" on purpose: a required pack makes the server kick the player on the
 * very first failure, so no retry could happen. This class does the kicking itself, after the retries.
 */
public final class ResourcePackManager implements Listener {

    private final ThrowingDiscPlugin plugin;

    private boolean enabled;
    private boolean required;
    private String url = "";
    private byte[] hash;
    private UUID packId;
    private int maxRetries;
    private long retryDelayTicks;
    private Component prompt = Component.empty();

    /** Failed attempts so far, per player. */
    private final Map<UUID, Integer> failures = new HashMap<>();

    public ResourcePackManager(ThrowingDiscPlugin plugin) {
        this.plugin = plugin;
    }

    public void load(FileConfiguration config) {
        enabled = config.getBoolean("resource-pack.enabled", true);
        required = config.getBoolean("resource-pack.required", true);
        maxRetries = Math.max(0, config.getInt("resource-pack.max-retries", 3));
        retryDelayTicks = Math.max(1, config.getInt("resource-pack.retry-delay-seconds", 3)) * 20L;
        prompt = Component.text(config.getString("resource-pack.prompt", "Throwing Disc textures"));

        // The server's own Minecraft version picks the URL: 26.x servers use url-26_2, everything else url-1_21_11.
        boolean is26 = Bukkit.getMinecraftVersion().startsWith("26.");
        String key = is26 ? "26_2" : "1_21_11";
        String other = is26 ? "1_21_11" : "26_2";
        url = config.getString("resource-pack.url-" + key, "").trim();
        String sha1 = config.getString("resource-pack.sha1-" + key, "").trim();
        if (url.isEmpty()) { // fall back to the other version's pack rather than sending nothing
            url = config.getString("resource-pack.url-" + other, "").trim();
            sha1 = config.getString("resource-pack.sha1-" + other, "").trim();
        }
        hash = parseSha1(sha1);
        packId = UUID.nameUUIDFromBytes(url.getBytes(StandardCharsets.UTF_8));
        if (enabled && url.isEmpty()) {
            plugin.getLogger().warning("resource-pack.enabled is true but no pack URL is set in config.yml.");
        }
        if (enabled && !url.isEmpty() && hash == null) {
            plugin.getLogger().warning("resource-pack SHA-1 is missing or invalid: clients cannot verify or cache the pack.");
        }
    }

    private boolean active() {
        return enabled && !url.isEmpty();
    }

    private static byte[] parseSha1(String hex) {
        if (hex == null || !hex.matches("(?i)[0-9a-f]{40}")) return null;
        byte[] out = new byte[20];
        for (int i = 0; i < 20; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private void send(Player player) {
        try {
            // force=false: we decide when to kick (see class comment).
            player.setResourcePack(packId, url, hash, prompt, false);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Could not send the resource pack to " + player.getName(), e);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!active()) return;
        Player player = event.getPlayer();
        failures.remove(player.getUniqueId());
        // A short delay: the client is not ready to take a pack in the very tick it joins.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) send(player);
        }, 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        failures.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent event) {
        if (!active() || !packId.equals(event.getID())) return;
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> failures.remove(id);
            case FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL -> {
                int failed = failures.merge(id, 1, Integer::sum);
                if (failed <= maxRetries) {
                    plugin.getLogger().info("Resource pack failed for " + player.getName() + " ("
                            + event.getStatus().name().toLowerCase(Locale.ROOT) + "), retry " + failed + "/" + maxRetries);
                    player.sendMessage(Component.text("Resource pack failed to download, retrying (" + failed + "/"
                            + maxRetries + ")...", NamedTextColor.YELLOW));
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (player.isOnline()) send(player);
                    }, retryDelayTicks);
                } else {
                    plugin.getLogger().warning("Resource pack failed for " + player.getName() + " after "
                            + maxRetries + " retries.");
                    giveUp(player, "The resource pack could not be downloaded after " + (maxRetries + 1)
                            + " tries. Please rejoin to try again.");
                }
            }
            case DECLINED -> giveUp(player, "This server needs its resource pack. Set Server Resource Packs to Enabled and rejoin.");
            default -> { } // ACCEPTED, DOWNLOADED, DISCARDED: nothing to do
        }
    }

    private void giveUp(Player player, String message) {
        if (required) {
            player.kick(Component.text(message, NamedTextColor.RED));
        } else {
            player.sendMessage(Component.text(message, NamedTextColor.RED));
        }
    }
}

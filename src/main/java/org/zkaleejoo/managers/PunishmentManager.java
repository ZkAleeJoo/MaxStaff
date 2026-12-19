package org.zkaleejoo.managers;

import org.bukkit.Bukkit;
import org.zkaleejoo.utils.FoliaCompat;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.zkaleejoo.MaxStaff;
import org.zkaleejoo.config.CustomConfig;
import org.zkaleejoo.utils.BanUtils;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class PunishmentManager extends AbstractPunishmentManager {

    private final CustomConfig dataFile;
    private final Object writeLock = new Object();
    private List<CompletableFuture<Void>> pendingSaves = new ArrayList<>();
    private final Map<String, UUID> nameToUuidCache = new ConcurrentHashMap<>();

    public PunishmentManager(MaxStaff plugin) {
        super(plugin);
        this.dataFile = new CustomConfig("data.yml", null, plugin, true);
        this.dataFile.registerConfig();
        loadUuidCache();
        loadMuteCache();
    }

    private void loadUuidCache() {
        ConfigurationSection section = dataFile.getConfig().getConfigurationSection("uuid-cache");
        if (section == null) {
            return;
        }

        for (String cachedName : section.getKeys(false)) {
            String value = section.getString(cachedName);
            if (value == null || value.isBlank()) {
                continue;
            }

            try {
                nameToUuidCache.put(normalizeName(cachedName), UUID.fromString(value));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void loadMuteCache() {
        ConfigurationSection section = dataFile.getConfig().getConfigurationSection("mutes");
        if (section == null) {
            return;
        }

        for (String key : section.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                long expiry = section.getLong(key + ".expiry");
                muteCache().put(uuid, expiry);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    @Override
    protected UUID getUniqueId(String targetName) {
        String normalizedName = normalizeName(targetName);
        Player onlineTarget = Bukkit.getPlayerExact(targetName);
        if (onlineTarget != null) {
            UUID uuid = onlineTarget.getUniqueId();
            updateNameCache(normalizedName, uuid);
            return uuid;
        }

        return nameToUuidCache.get(normalizedName);
    }

    private synchronized void updateNameCache(String name, UUID uuid) {
        UUID cached = nameToUuidCache.get(name);
        if (uuid.equals(cached)) {
            return;
        }

        nameToUuidCache.put(name, uuid);
        dataFile.getConfig().set("uuid-cache." + name, uuid.toString());
        saveConfigAsync();
    }

    private String normalizeName(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    @Override
    protected String getStorageLogTag() {
        return "MaxStaff Log";
    }

    @Override
    protected synchronized CompletableFuture<Integer> recordWarning(String targetName, String reason, String staff) {
        UUID uuid = getUniqueId(targetName);
        if (uuid == null) {
            return CompletableFuture.completedFuture(0);
        }
        int count = appendHistory(uuid, "WARN", reason, staff, "N/A");
        return saveConfigAsync().thenApply(unused -> count);
    }

    @Override
    protected synchronized void saveMute(UUID uuid, String reason, String staffName, long expiry) {
        FileConfiguration data = dataFile.getConfig();
        data.set("mutes." + uuid + ".reason", reason);
        data.set("mutes." + uuid + ".expiry", expiry);
        data.set("mutes." + uuid + ".staff", staffName);
        saveConfigAsync();
    }

    @Override
    protected synchronized boolean removeMute(UUID uuid) {
        FileConfiguration data = dataFile.getConfig();
        if (!data.contains("mutes." + uuid)) {
            return false;
        }

        data.set("mutes." + uuid, null);
        saveConfigAsync();
        return true;
    }

    @Override
    protected synchronized boolean removeMuteByName(String targetName) {
        Player onlineTarget = Bukkit.getPlayerExact(targetName);
        if (onlineTarget != null && removeMute(onlineTarget.getUniqueId())) {
            return true;
        }

        FileConfiguration data = dataFile.getConfig();
        String cachedUUID = data.getString("uuid-cache." + targetName.toLowerCase());
        if (cachedUUID != null && !cachedUUID.isBlank()) {
            try {
                if (removeMute(UUID.fromString(cachedUUID))) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }

        ConfigurationSection cacheSection = data.getConfigurationSection("uuid-cache");
        if (cacheSection == null) {
            return false;
        }

        for (String cachedName : cacheSection.getKeys(false)) {
            if (!cachedName.equalsIgnoreCase(targetName)) {
                continue;
            }

            String uuidString = cacheSection.getString(cachedName);
            if (uuidString == null || uuidString.isBlank()) {
                continue;
            }

            try {
                if (removeMute(UUID.fromString(uuidString))) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }

        return false;
    }

    @Override
    protected synchronized void removeMuteAsync(UUID uuid) {
        dataFile.getConfig().set("mutes." + uuid, null);
        saveConfigAsync();
    }

    @Override
    public synchronized void logHistory(String targetName, String type, String reason, String staff, String duration) {
        UUID uuid = getUniqueId(targetName);
        if (uuid == null) {
            plugin.getLogger().warning("Skipping history log for unknown cached target: " + targetName);
            return;
        }

        appendHistory(uuid, type, reason, staff, duration);
        saveConfigAsync();
    }

    private int appendHistory(UUID uuid, String type, String reason, String staff, String duration) {
        FileConfiguration data = dataFile.getConfig();
        int current = data.getInt("history." + uuid + "." + type, 0);
        data.set("history." + uuid + "." + type, current + 1);

        String pathDetails = "history-details." + uuid + "." + type;
        List<String> details = data.getStringList(pathDetails);

        String timestamp = new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date());
        String cleanReason = reason.replace("|", "-");
        String cleanDuration = (duration == null || duration.isEmpty()) ? "N/A" : duration;
        details.add(timestamp + "|" + staff + "|" + cleanReason + "|" + cleanDuration);

        data.set(pathDetails, details);
        return current + 1;
    }

    @Override
    public synchronized int getHistoryCount(String targetName, String type) {
        UUID uuid = getUniqueId(targetName);
        if (uuid == null) {
            return 0;
        }
        return dataFile.getConfig().getInt("history." + uuid + "." + type.toUpperCase(), 0);
    }

    @Override
    public synchronized List<String> getHistoryDetails(String targetName, String type) {
        UUID uuid = getUniqueId(targetName);
        if (uuid == null) {
            return new ArrayList<>();
        }
        return dataFile.getConfig().getStringList("history-details." + uuid + "." + type.toUpperCase());
    }

    @Override
    public synchronized List<ActivePunishmentRecord> getActivePunishments() {
        List<ActivePunishmentRecord> records = new ArrayList<>(BanUtils.getActivePlayerBans());
        records.addAll(BanUtils.getActiveIpBans());

        ConfigurationSection section = dataFile.getConfig().getConfigurationSection("mutes");
        if (section == null) {
            return records;
        }

        long now = System.currentTimeMillis();
        boolean changed = false;
        for (String key : section.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException ignored) {
                continue;
            }

            long expiry = section.getLong(key + ".expiry", -1L);
            if (expiry != -1L && expiry <= now) {
                muteCache().remove(uuid);
                dataFile.getConfig().set("mutes." + key, null);
                changed = true;
                continue;
            }

            records.add(new ActivePunishmentRecord(
                    ActivePunishmentRecord.Type.MUTE,
                    resolveCachedName(uuid),
                    section.getString(key + ".staff", "Unknown"),
                    section.getString(key + ".reason", "No reason"),
                    expiry));
        }

        if (changed) {
            saveConfigAsync();
        }
        return records;
    }

    private synchronized String resolveCachedName(UUID uuid) {
        ConfigurationSection cacheSection = dataFile.getConfig().getConfigurationSection("uuid-cache");
        if (cacheSection != null) {
            String uuidText = uuid.toString();
            for (String cachedName : cacheSection.getKeys(false)) {
                if (uuidText.equalsIgnoreCase(cacheSection.getString(cachedName))) {
                    return cachedName;
                }
            }
        }

        String offlineName = Bukkit.getOfflinePlayer(uuid).getName();
        return offlineName == null || offlineName.isBlank() ? uuid.toString() : offlineName;
    }

    @Override
    public synchronized void resetHistory(String targetName, String type) {
        UUID uuid = getUniqueId(targetName);
        if (uuid == null) {
            return;
        }
        FileConfiguration data = dataFile.getConfig();

        if (type.equalsIgnoreCase("all")) {
            data.set("history." + uuid, null);
            data.set("history-details." + uuid, null);
        } else {
            data.set("history." + uuid + "." + type.toUpperCase(), null);
            data.set("history-details." + uuid + "." + type.toUpperCase(), null);
        }
        saveConfigAsync();
    }

    @Override
    public synchronized CompletableFuture<Integer> takeHistory(String targetName, String type, int amount) {
        UUID uuid = getUniqueId(targetName);
        if (uuid == null || amount <= 0) {
            return CompletableFuture.completedFuture(0);
        }
        int removed = removeLatest(dataFile.getConfig(), uuid, type.toUpperCase(Locale.ROOT), amount);
        return removed == 0 ? CompletableFuture.completedFuture(0) : saveConfigAsync().thenApply(unused -> removed);
    }

    static int removeLatest(FileConfiguration data, UUID uuid, String type, int amount) {
        String countPath = "history." + uuid + "." + type;
        String detailsPath = "history-details." + uuid + "." + type;
        int current = data.getInt(countPath, 0);
        if (current <= 0 || amount <= 0) {
            return 0;
        }
        int removed = Math.min(current, amount);
        List<String> details = data.getStringList(detailsPath);
        // YAML appends records in chronological order. Older files can contain counters without details.
        details.subList(Math.max(0, details.size() - removed), details.size()).clear();
        data.set(countPath, current - removed);
        data.set(detailsPath, details.isEmpty() ? null : details);
        return removed;
    }

    @Override
    protected void persistPlayerIdentity(UUID uuid, String name) {
        updateNameCache(normalizeName(name), uuid);
    }

    @Override
    protected synchronized void persistPlayerIP(UUID uuid, String ip) {
        dataFile.getConfig().set("ip-cache." + uuid, ip);
        saveConfigAsync();
    }

    @Override
    protected synchronized String getCachedIP(UUID uuid) {
        return dataFile.getConfig().getString("ip-cache." + uuid);
    }

    @Override
    public String getPlayerName(UUID uuid) {
        return resolveCachedName(uuid);
    }

    @Override
    public synchronized List<UUID> getAllAccountsByIP(String ip) {
        List<UUID> alts = new ArrayList<>();
        ConfigurationSection section = dataFile.getConfig().getConfigurationSection("ip-cache");
        if (section == null) {
            return alts;
        }

        for (String uuidStr : section.getKeys(false)) {
            if (ip.equals(section.getString(uuidStr))) {
                try {
                    alts.add(UUID.fromString(uuidStr));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return alts;
    }

    // All data.yml mutations and snapshots share the manager lock. Disk I/O only holds writeLock.
    private synchronized CompletableFuture<Void> saveConfigAsync() {
        // Complete individual requests in order. Dependent stages on one future can run in reverse.
        CompletableFuture<Void> save = new CompletableFuture<>();
        pendingSaves.add(save);
        if (pendingSaves.size() == 1) {
            FoliaCompat.runAsync(plugin, this::flushPendingSave);
        }
        return save;
    }

    private void flushPendingSave() {
        synchronized (writeLock) {
            List<CompletableFuture<Void>> saves;
            String snapshot;
            synchronized (this) {
                if (pendingSaves.isEmpty()) {
                    return;
                }
                saves = pendingSaves;
                pendingSaves = new ArrayList<>();
                try {
                    snapshot = dataFile.getConfig().saveToString();
                } catch (RuntimeException e) {
                    failSaves(saves, e);
                    return;
                }
            }
            try {
                writeSnapshot(plugin.getDataFolder().toPath().resolve("data.yml"), snapshot);
                saves.forEach(save -> save.complete(null));
            } catch (IOException | RuntimeException e) {
                failSaves(saves, e);
            }
        }
    }

    private void failSaves(List<CompletableFuture<Void>> saves, Exception error) {
        plugin.getLogger().log(Level.SEVERE, "Could not save data.yml", error);
        saves.forEach(save -> save.completeExceptionally(error));
    }

    static void writeSnapshot(Path target, String snapshot) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), "data-", ".tmp");
        try {
            Files.writeString(temp, snapshot);
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public void close() {
        flushPendingSave();
        super.close();
    }
}

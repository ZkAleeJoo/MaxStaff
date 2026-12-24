package org.zkaleejoo.listeners;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.zkaleejoo.MaxStaff;
import org.zkaleejoo.config.MainConfigManager;
import org.zkaleejoo.utils.MaxStaffHolder;
import org.zkaleejoo.utils.MessageUtils;
import org.zkaleejoo.commands.CommandContextUtil;
import org.zkaleejoo.utils.InspectionInventoryBuilder;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.zkaleejoo.utils.FoliaCompat;
import org.zkaleejoo.utils.InvSeeSyncTask;

public class GuiListener implements Listener {

    private final MaxStaff plugin;
    private final NamespacedKey reasonKey;
    private final NamespacedKey durationKey;
    private final NamespacedKey actionKey;
    private final NamespacedKey reviveTargetKey;
    private final NamespacedKey targetPlayerKey;
    private final NamespacedKey reportIdKey;

    private final Map<UUID, InvSeeSyncTask> activeSyncSessions = new ConcurrentHashMap<>();

    public GuiListener(MaxStaff plugin) {
        this.plugin = plugin;
        this.reasonKey = new NamespacedKey(plugin, "reason_id");
        this.durationKey = new NamespacedKey(plugin, "duration");
        this.actionKey = new NamespacedKey(plugin, "gui_action");
        this.reviveTargetKey = new NamespacedKey(plugin, "revive_target");
        this.targetPlayerKey = new NamespacedKey(plugin, "target_player");
        this.reportIdKey = new NamespacedKey(plugin, "report_id");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player))
            return;
        if (!(event.getInventory().getHolder() instanceof MaxStaffHolder holder))
            return;

        if (isEditableOnlineInspection(holder, player)) {
            handleEditableInspectionClick(event, player, holder);
            return;
        }

        if (event.getClickedInventory() == null)
            return;

        event.setCancelled(true);

        ItemStack item = event.getCurrentItem();
        if (item == null || item.getType() == Material.AIR)
            return;

        MainConfigManager config = plugin.getMainConfigManager();
        if (item.getType() == config.getBorderMaterial())
            return;

        handleMenuAction(player, item, holder, config, event.getClick());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!(event.getInventory().getHolder() instanceof MaxStaffHolder holder)) {
            return;
        }
        if (!isEditableOnlineInspection(holder, player)) {
            event.setCancelled(true);
            return;
        }

        Player target = getEditableInspectionTarget(holder);
        if (target == null) {
            event.setCancelled(true);
            player.sendMessage(MessageUtils.getColoredMessage(plugin.getMainConfigManager().getPrefix()
                    + plugin.getMainConfigManager().getGuiPlayerOffline()));
            return;
        }

        int topSize = event.getInventory().getSize();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot >= topSize || !isEditableInspectionSlot(rawSlot, event.getInventory())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!(event.getInventory().getHolder() instanceof MaxStaffHolder holder)) {
            return;
        }
        if (isEditableOnlineInspection(holder, player)) {
            InvSeeSyncTask session = activeSyncSessions.remove(player.getUniqueId());
            ItemStack cursorRemainder = returnCursorToInspectionInventory(player, event.getInventory());
            if (session != null) {
                session.stop();
                session.finalSync();
            }
            returnCursorRemainderToTarget(holder, cursorRemainder);
        }
    }

    private void handleEditableInspectionClick(InventoryClickEvent event, Player player, MaxStaffHolder holder) {
        Player target = getEditableInspectionTarget(holder);
        if (target == null) {
            event.setCancelled(true);
            player.sendMessage(MessageUtils.getColoredMessage(plugin.getMainConfigManager().getPrefix()
                    + plugin.getMainConfigManager().getGuiPlayerOffline()));
            return;
        }

        int rawSlot = event.getRawSlot();
        int topSize = event.getInventory().getSize();
        if (event.getClickedInventory() == null || rawSlot < 0) {
            event.setCancelled(true);
            return;
        }
        if (isBlockedInspectionClick(event)) {
            event.setCancelled(true);
            return;
        }
        if (rawSlot < topSize && !isEditableInspectionSlot(rawSlot, event.getInventory())) {
            event.setCancelled(true);
            return;
        }
        if (rawSlot < topSize && InspectionInventoryBuilder.isInspectionPlaceholder(event.getCurrentItem())) {
            handleInspectionPlaceholderClick(event, holder);
            return;
        }
    }

    private void handleInspectionPlaceholderClick(InventoryClickEvent event, MaxStaffHolder holder) {
        event.setCancelled(true);

        ItemStack cursor = cloneInventoryItem(event.getCursor());
        if (cursor == null) {
            return;
        }

        event.getInventory().setItem(event.getRawSlot(), cursor);
        event.getWhoClicked().setItemOnCursor(null);
    }

    private boolean isEditableOnlineInspection(MaxStaffHolder holder, Player viewer) {
        String menuType = holder.getMenuType();
        if (!"INVSEE_ONLINE".equals(menuType) && !"INSPECT_ONLINE".equals(menuType)) {
            return false;
        }

        Object editable = holder.getData("editable");
        if (!Boolean.TRUE.equals(editable)) {
            return false;
        }

        return switch (menuType) {
            case "INVSEE_ONLINE" -> viewer.hasPermission("MaxStaff.invsee");
            case "INSPECT_ONLINE" -> viewer.hasPermission("MaxStaff.revive");
            default -> false;
        };
    }

    private Player getEditableInspectionTarget(MaxStaffHolder holder) {
        Object rawUuid = holder.getData("targetUuid");
        if (rawUuid instanceof UUID uuid) {
            Player target = Bukkit.getPlayer(uuid);
            if (target != null && target.isOnline()) {
                return target;
            }
        }

        return Bukkit.getPlayerExact(holder.getTargetName());
    }

    private boolean isEditableInspectionSlot(int slot, Inventory inventory) {
        MainConfigManager config = plugin.getMainConfigManager();
        if (slot >= 0 && slot < 36) {
            return true;
        }
        int armorStartSlot = InspectionInventoryBuilder.getArmorStartSlot(config, inventory);
        if (slot >= armorStartSlot && slot < armorStartSlot + 4) {
            return true;
        }
        return slot == InspectionInventoryBuilder.getOffhandSlot(config, inventory);
    }

    @SuppressWarnings("removal")
    private boolean isBlockedInspectionClick(InventoryClickEvent event) {
        ClickType click = event.getClick();
        if (click == ClickType.NUMBER_KEY
                || click == ClickType.SWAP_OFFHAND
                || click == ClickType.DOUBLE_CLICK
                || click == ClickType.DROP
                || click == ClickType.CONTROL_DROP
                || click == ClickType.MIDDLE
                || click == ClickType.CREATIVE
                || click == ClickType.UNKNOWN) {
            return true;
        }

        InventoryAction action = event.getAction();
        return action == InventoryAction.MOVE_TO_OTHER_INVENTORY
                || action == InventoryAction.HOTBAR_SWAP
                || action == InventoryAction.HOTBAR_MOVE_AND_READD
                || action == InventoryAction.COLLECT_TO_CURSOR
                || action == InventoryAction.DROP_ALL_CURSOR
                || action == InventoryAction.DROP_ONE_CURSOR
                || action == InventoryAction.DROP_ALL_SLOT
                || action == InventoryAction.DROP_ONE_SLOT
                || action == InventoryAction.CLONE_STACK
                || action == InventoryAction.UNKNOWN;
    }

    public void startSyncSession(Player staff, Player target, Inventory gui) {
        endSyncSession(staff);
        MainConfigManager config = plugin.getMainConfigManager();
        InvSeeSyncTask task = new InvSeeSyncTask(plugin, staff, target, gui, config);
        activeSyncSessions.put(staff.getUniqueId(), task);
        task.start();
    }

    public void endSyncSession(Player staff) {
        InvSeeSyncTask task = activeSyncSessions.remove(staff.getUniqueId());
        if (task != null) {
            task.stop();
        }
    }

    public void endAllSyncSessions() {
        for (InvSeeSyncTask task : activeSyncSessions.values()) {
            task.stop();
        }
        activeSyncSessions.clear();
    }

    private ItemStack returnCursorToInspectionInventory(Player player, Inventory inventory) {
        ItemStack cursor = cloneInventoryItem(player.getItemOnCursor());
        if (cursor == null) {
            return null;
        }

        ItemStack remainder = cursor.clone();
        for (int slot = 0; slot < inventory.getSize() && remainder != null; slot++) {
            if (!isEditableInspectionSlot(slot, inventory)) {
                continue;
            }

            ItemStack existing = inventory.getItem(slot);
            if (existing == null || existing.getType() == Material.AIR) {
                inventory.setItem(slot, remainder);
                remainder = null;
                break;
            }

            if (!existing.isSimilar(remainder) || existing.getAmount() >= existing.getMaxStackSize()) {
                continue;
            }

            int transfer = Math.min(remainder.getAmount(), existing.getMaxStackSize() - existing.getAmount());
            existing.setAmount(existing.getAmount() + transfer);
            remainder.setAmount(remainder.getAmount() - transfer);
            if (remainder.getAmount() <= 0) {
                remainder = null;
            }
        }

        player.setItemOnCursor(null);
        return remainder;
    }

    private void returnCursorRemainderToTarget(MaxStaffHolder holder, ItemStack remainder) {
        if (remainder == null) {
            return;
        }

        Player target = getEditableInspectionTarget(holder);
        if (target == null) {
            return;
        }

        for (ItemStack leftover : target.getInventory().addItem(remainder).values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), leftover);
        }
        target.updateInventory();
    }

    private ItemStack cloneInventoryItem(ItemStack item) {
        if (item == null || item.getType() == Material.AIR
                || InspectionInventoryBuilder.isInspectionPlaceholder(item)) {
            return null;
        }
        return item.clone();
    }

    private void handleMenuAction(Player player, ItemStack item, MaxStaffHolder holder, MainConfigManager config,
            ClickType clickType) {
        String menuType = holder.getMenuType();
        String targetName = holder.getTargetName();

        switch (menuType) {
            case "INFO" -> handleInfoMenu(player, item, targetName, config);
            case "PLAYERS" -> handlePlayersMenu(player, item, config);
            case "XRAY" -> handleXrayMenu(player, item, config);
            case "SANCTIONS" -> handleSanctionMenu(player, item, holder, targetName, config);
            case "REASONS" -> handleReasonsMenu(player, item, holder, config);
            case "HISTORY" -> handleHistoryMenu(player, item, targetName, config);
            case "GAMEMODE" -> handleGameModeMenu(player, item, config);
            case "DETAILED_HISTORY" -> handleDetailedHistoryMenu(player, item, targetName, config);
            case "CONFIRM" -> handleConfirmMenu(player, item, holder, config);
            case "REVIVE" -> handleReviveMenu(player, item, config);
            case "PERMISSIONS" -> handlePermissionsMenu(player, item, holder, config);
            case "ACTIVE_PUNISHMENTS" -> handleActivePunishmentsMenu(player, item, holder, config);
            case "REPORTS_LIST" -> handleReportsListMenu(player, item, holder, config, clickType);
            case "REPORTS_DETAIL" -> handleReportsDetailMenu(player, item, holder, config, clickType);
            case "REPORTS_CONFIRM" -> handleReportsConfirmMenu(player, item, holder, config);
        }
    }

    private void handleInfoMenu(Player player, ItemStack item, String targetName, MainConfigManager config) {
        Material mat = item.getType();

        if (mat == config.getGuiInfoActionMat()) {
            plugin.getGuiManager().openSanctionMenu(player, targetName);
        } else if (mat == config.getGuiInfoHistoryMat()) {
            if (checkPerm(player, "maxstaff.history"))
                plugin.getGuiManager().openHistoryMenu(player, targetName);
        } else if (mat == config.getGuiInfoAltsMat()) {
            Player target = Bukkit.getPlayer(targetName);
            if (target != null && target.hasPermission("maxstaff.alts.protected")
                    && !player.hasPermission("maxstaff.alts.override")) {
                player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                        + config.getAltsProtectedMessage().replace("{target}", target.getName())));
                return;
            }
            plugin.getGuiManager().openAltsMenu(player, targetName);
        } else if (mat == config.getGuiInfoPermissionsMat()) {
            plugin.getGuiManager().openPermissionsMenu(player, targetName, 0);
        } else if (mat == config.getGuiInfoInvMat()) {
            Player target = Bukkit.getPlayer(targetName);
            if (target != null) {
                clickSound(player, Sound.BLOCK_CHEST_OPEN);
                boolean editable = player.hasPermission("maxstaff.revive");
                Inventory inspection = Objects.requireNonNull(InspectionInventoryBuilder.createOnlineInspection(
                        "INSPECT_ONLINE",
                        target,
                        config.getInvseeInspectionOnlineTitle().replace("{player}", target.getName()),
                        config,
                        editable));
                player.openInventory(inspection);
                if (editable) {
                    startSyncSession(player, target, inspection);
                }
                return;
            } else {
                player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getGuiPlayerOffline()));
            }
        }
        clickSound(player, Sound.UI_BUTTON_CLICK);
    }

    private void handlePlayersMenu(Player player, ItemStack item, MainConfigManager config) {
        if (!item.hasItemMeta()) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));

        if ("random_tp_player".equals(action)) {
            List<? extends Player> candidates = Bukkit.getOnlinePlayers().stream()
                    .filter(target -> target != null && !target.getUniqueId().equals(player.getUniqueId()))
                    .toList();

            if (candidates.isEmpty()) {
                clickSound(player, Sound.BLOCK_NOTE_BLOCK_BASS);
                player.sendMessage(
                        MessageUtils.getColoredMessage(config.getPrefix() + config.getMsgRandomTpNoTargets()));
                return;
            }

            Player target = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
            if (target == null)
                return;
            FoliaCompat.teleport(player, target.getLocation());
            clickSound(player, Sound.ENTITY_ENDERMAN_TELEPORT);
            player.sendMessage(MessageUtils
                    .getColoredMessage(
                            config.getPrefix() + config.getMsgRandomTp().replace("{player}", target.getName())));
            player.closeInventory();
            return;
        }

        if ("tp_player".equals(action) && item.getType() == Material.PLAYER_HEAD) {
            String targetUuidRaw = meta.getPersistentDataContainer().get(Objects.requireNonNull(targetPlayerKey),
                    Objects.requireNonNull(PersistentDataType.STRING));
            Player target = null;
            if (targetUuidRaw != null) {
                try {
                    target = Bukkit.getPlayer(UUID.fromString(targetUuidRaw));
                } catch (IllegalArgumentException ignored) {
                    target = null;
                }
            }
            if (target == null) {
                String cleanName = meta.hasDisplayName()
                        ? PlainTextComponentSerializer.plainText().serialize(Objects.requireNonNull(meta.displayName()))
                        : "";
                target = Bukkit.getPlayer(cleanName);
            }

            if (target != null) {
                clickSound(player, Sound.ENTITY_ENDERMAN_TELEPORT);
                FoliaCompat.teleport(player, target.getLocation());
                player.sendMessage(
                        MessageUtils.getColoredMessage(config.getMsgTeleport().replace("{player}", target.getName())));
            }
            player.closeInventory();
        }
    }

    private void handleXrayMenu(Player player, ItemStack item, MainConfigManager config) {
        if (!item.hasItemMeta()) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (!"xray_tp_player".equals(action) || item.getType() != Material.PLAYER_HEAD) {
            return;
        }

        String targetUuidRaw = meta.getPersistentDataContainer().get(Objects.requireNonNull(targetPlayerKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        Player target = null;
        if (targetUuidRaw != null) {
            try {
                target = Bukkit.getPlayer(UUID.fromString(targetUuidRaw));
            } catch (IllegalArgumentException ignored) {
                target = null;
            }
        }

        if (target == null) {
            clickSound(player, Sound.BLOCK_NOTE_BLOCK_BASS);
            player.sendMessage(
                    MessageUtils.getColoredMessage(config.getPrefix() + config.getGuiXrayTargetOfflineMessage()));
            return;
        }

        clickSound(player, Sound.ENTITY_ENDERMAN_TELEPORT);
        FoliaCompat.teleport(player, target.getLocation());
        player.sendMessage(MessageUtils.getColoredMessage(
                config.getPrefix() + config.getGuiXrayTeleportMessage().replace("{player}", target.getName())));
        player.closeInventory();
    }

    private void handleSanctionMenu(Player player, ItemStack item, MaxStaffHolder holder, String targetName,
            MainConfigManager config) {
        Material mat = item.getType();
        clickSound(player, Sound.UI_BUTTON_CLICK);

        if (mat == config.getNavBackMat()) {
            if (holder.getData("returnReportId") instanceof String returnReportId) {
                org.zkaleejoo.managers.ReportFilter returnFilter = org.zkaleejoo.managers.ReportFilter
                        .fromString(holder.getData("returnFilter") instanceof String raw ? raw : null);
                int returnPage = holder.getData("returnPage") instanceof Integer p ? p : 0;
                String returnTarget = holder.getData("returnTargetFilter") instanceof String tf ? tf : null;
                plugin.getGuiManager().openReportDetailMenu(player, returnReportId, returnFilter, returnPage,
                        returnTarget);
                return;
            }
            Optional.ofNullable(Bukkit.getPlayer(targetName))
                    .ifPresent(target -> plugin.getGuiManager().openUserInfoMenu(player, target));
        } else if (mat == config.getGuiSanctionBanMat() || mat == Material.IRON_SWORD) {
            if (checkPerm(player, "maxstaff.punish.ban"))
                plugin.getGuiManager().openReasonsMenu(player, targetName, "BAN", 0);
        } else if (mat == config.getGuiSanctionMuteMat() || mat == Material.PAPER) {
            if (checkPerm(player, "maxstaff.punish.mute"))
                plugin.getGuiManager().openReasonsMenu(player, targetName, "MUTE", 0);
        } else if (mat == config.getGuiSanctionKickMat() || mat == Material.FEATHER) {
            if (checkPerm(player, "maxstaff.punish.kick"))
                plugin.getGuiManager().openReasonsMenu(player, targetName, "KICK", 0);
        }
    }

    private void handleReasonsMenu(Player player, ItemStack item, MaxStaffHolder holder, MainConfigManager config) {
        String targetName = holder.getTargetName();
        String type = (String) holder.getData("type");
        int page = (int) holder.getData("page");

        if (!item.hasItemMeta())
            return;
        ItemMeta meta = item.getItemMeta();

        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null)
            return;

        switch (action) {
            case "back_sanction" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openSanctionMenu(player, targetName);
            }
            case "next_page" -> {
                plugin.getGuiManager().openReasonsMenu(player, targetName, type, page + 1);
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            case "prev_page" -> {
                plugin.getGuiManager().openReasonsMenu(player, targetName, type, page - 1);
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            case "apply_punish" -> {
                String reasonId = meta.getPersistentDataContainer().get(Objects.requireNonNull(reasonKey),
                        Objects.requireNonNull(PersistentDataType.STRING));
                String duration = meta.getPersistentDataContainer().get(Objects.requireNonNull(durationKey),
                        Objects.requireNonNull(PersistentDataType.STRING));
                if (reasonId == null || duration == null) {
                    return;
                }

                if (!checkPerm(player, "maxstaff.punish." + type.toLowerCase())) {
                    player.closeInventory();
                    return;
                }
                if (!validateDurationLimit(player, type.toLowerCase(), duration, config)) {
                    clickSound(player, Sound.ENTITY_VILLAGER_NO);
                    return;
                }

                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openConfirmMenu(player, targetName, type, reasonId, duration, page);
            }
            default -> {
            }
        }
    }

    private void handleConfirmMenu(Player player, ItemStack item, MaxStaffHolder holder, MainConfigManager config) {
        if (!item.hasItemMeta())
            return;
        ItemMeta meta = item.getItemMeta();

        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null)
            return;

        String targetName = holder.getTargetName();
        String type = (String) holder.getData("type");
        String reasonId = (String) holder.getData("reasonId");
        String duration = (String) holder.getData("duration");
        int page = (int) holder.getData("page");

        if ("confirm_yes".equals(action)) {
            if (!checkPerm(player, "maxstaff.punish." + type.toLowerCase())) {
                player.closeInventory();
                return;
            }
            if (!validateDurationLimit(player, type.toLowerCase(), duration, config)) {
                clickSound(player, Sound.ENTITY_VILLAGER_NO);
                player.closeInventory();
                return;
            }
            String reasonName = config.getReasonName(type, reasonId);
            executePunishment(player, targetName, type, reasonName, duration);
            clickSound(player, Sound.UI_BUTTON_CLICK);
            player.closeInventory();
        } else if ("confirm_no".equals(action)) {
            clickSound(player, Sound.ENTITY_VILLAGER_NO);
            plugin.getGuiManager().openReasonsMenu(player, targetName, type, page);
        }
    }

    private void handleHistoryMenu(Player player, ItemStack item, String targetName, MainConfigManager config) {
        if (!item.hasItemMeta()) {
            return;
        }

        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null) {
            return;
        }

        switch (action) {
            case "history_bans" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openDetailedHistoryMenu(player, targetName, "BAN");
            }
            case "history_mutes" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openDetailedHistoryMenu(player, targetName, "MUTE");
            }
            case "history_warns" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openDetailedHistoryMenu(player, targetName, "WARN");
            }
            case "history_kicks" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openDetailedHistoryMenu(player, targetName, "KICK");
            }
            case "back_info" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                Optional.ofNullable(Bukkit.getPlayer(targetName))
                        .ifPresent(target -> plugin.getGuiManager().openUserInfoMenu(player, target));
            }
            default -> {
            }
        }
    }

    private void handleGameModeMenu(Player player, ItemStack item, MainConfigManager config) {
        org.bukkit.GameMode mode = null;
        String modeName = "";

        if (item.getType() == config.getGuiGmSurvivalMat()) {
            mode = org.bukkit.GameMode.SURVIVAL;
            modeName = "Survival";
        } else if (item.getType() == config.getGuiGmCreativeMat()) {
            mode = org.bukkit.GameMode.CREATIVE;
            modeName = "Creative";
        } else if (item.getType() == config.getGuiGmAdventureMat()) {
            mode = org.bukkit.GameMode.ADVENTURE;
            modeName = "Adventure";
        } else if (item.getType() == config.getGuiGmSpectatorMat()) {
            mode = org.bukkit.GameMode.SPECTATOR;
            modeName = "Spectator";
        }

        if (mode != null) {
            clickSound(player, Sound.UI_BUTTON_CLICK);
            player.setGameMode(mode);
            if (plugin.getStaffManager().isInStaffMode(player)) {
                plugin.getStaffManager().updateSavedGameMode(player, mode);
            }
            player.sendMessage(MessageUtils
                    .getColoredMessage(config.getPrefix() + config.getGuiGmFeedback().replace("{mode}", modeName)));
            player.closeInventory();
        }
    }

    private void handleDetailedHistoryMenu(Player player, ItemStack item, String targetName, MainConfigManager config) {
        if (item.getType() == config.getNavBackMat()) {
            clickSound(player, Sound.UI_BUTTON_CLICK);
            plugin.getGuiManager().openHistoryMenu(player, targetName);
        }
    }

    private void handlePermissionsMenu(Player player, ItemStack item, MaxStaffHolder holder,
            MainConfigManager config) {
        String targetName = holder.getTargetName();
        int page = (int) holder.getData("page");

        if (!item.hasItemMeta())
            return;
        ItemMeta meta = item.getItemMeta();

        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null)
            return;

        switch (action) {
            case "back_info" -> {
                Optional.ofNullable(Bukkit.getPlayer(targetName))
                        .ifPresent(target -> plugin.getGuiManager().openUserInfoMenu(player, target));
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            case "next_page" -> {
                plugin.getGuiManager().openPermissionsMenu(player, targetName, page + 1);
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            case "prev_page" -> {
                plugin.getGuiManager().openPermissionsMenu(player, targetName, page - 1);
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            default -> {
            }
        }
    }

    private void handleActivePunishmentsMenu(Player player, ItemStack item, MaxStaffHolder holder,
            MainConfigManager config) {
        if (!item.hasItemMeta()) {
            return;
        }

        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null) {
            return;
        }

        int page = holder.getData("page") instanceof Integer currentPage ? currentPage : 0;
        switch (action) {
            case "active_next_page" -> {
                plugin.getGuiManager().openActivePunishmentsMenu(player, page + 1);
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            case "active_prev_page" -> {
                plugin.getGuiManager().openActivePunishmentsMenu(player, page - 1);
                clickSound(player, Sound.UI_BUTTON_CLICK);
            }
            default -> {
            }
        }
    }

    private void handleReviveMenu(Player player, ItemStack item, MainConfigManager config) {
        if (!item.hasItemMeta())
            return;
        ItemMeta meta = item.getItemMeta();

        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        MaxStaffHolder holder = (MaxStaffHolder) player.getOpenInventory().getTopInventory().getHolder();
        int page = holder != null && holder.getData("page") instanceof Integer ? (int) holder.getData("page") : 0;

        if ("revive_next_page".equals(action)) {
            plugin.getGuiManager().openReviveMenu(player, page + 1);
            clickSound(player, Sound.UI_BUTTON_CLICK);
            return;
        }

        if ("revive_prev_page".equals(action)) {
            plugin.getGuiManager().openReviveMenu(player, page - 1);
            clickSound(player, Sound.UI_BUTTON_CLICK);
            return;
        }

        if (!"revive_apply".equals(action) || item.getType() != Material.PLAYER_HEAD) {
            return;
        }

        String targetName = meta.getPersistentDataContainer().get(Objects.requireNonNull(reviveTargetKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if ((targetName == null || targetName.isBlank()) && meta.hasDisplayName()) {
            targetName = PlainTextComponentSerializer.plainText().serialize(Objects.requireNonNull(meta.displayName()));
        }
        if (targetName == null || targetName.isBlank()) {
            return;
        }

        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            clickSound(player, Sound.ENTITY_VILLAGER_NO);
            player.sendMessage(MessageUtils.getColoredMessage(
                    config.getPrefix() + config.getReviveTargetOffline().replace("{player}", targetName)));
            return;
        }

        org.zkaleejoo.managers.InventorySnapshotManager.DeathSnapshot snapshot = plugin.getGuiManager()
                .restoreLatestDeathInventory(target);
        if (snapshot == null) {
            clickSound(player, Sound.ENTITY_VILLAGER_NO);
            player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getReviveNoDeaths()));
            return;
        }

        clickSound(player, Sound.ENTITY_PLAYER_LEVELUP);
        player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getReviveRestored()
                .replace("{player}", target.getName())
                .replace("{cause}", snapshot.deathCause())));
        target.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getReviveRestored()
                .replace("{player}", target.getName())
                .replace("{cause}", snapshot.deathCause())));

        plugin.getGuiManager().openReviveMenu(player, page);
    }

    private void handleReportsListMenu(Player player, ItemStack item, MaxStaffHolder holder,
            MainConfigManager config, ClickType clickType) {
        if (!item.hasItemMeta()) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null || "report_noop".equals(action) || "border".equals(action)) {
            return;
        }

        org.zkaleejoo.managers.ReportFilter currentFilter = org.zkaleejoo.managers.ReportFilter
                .fromString(holder.getData("filter") instanceof String raw ? raw : null);
        int currentPage = holder.getData("page") instanceof Integer p ? p : 0;
        String targetFilter = holder.getData("targetFilter") instanceof String tf ? tf : null;
        int closedCount = holder.getData("closedCount") instanceof Integer c ? c : 0;

        switch (action) {
            case "report_filter_open" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, org.zkaleejoo.managers.ReportFilter.OPEN, 0,
                        targetFilter);
            }
            case "report_filter_claimed" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, org.zkaleejoo.managers.ReportFilter.CLAIMED, 0,
                        targetFilter);
            }
            case "report_filter_mine" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, org.zkaleejoo.managers.ReportFilter.MINE, 0,
                        targetFilter);
            }
            case "report_filter_closed" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, org.zkaleejoo.managers.ReportFilter.CLOSED, 0,
                        targetFilter);
            }
            case "report_filter_all" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, org.zkaleejoo.managers.ReportFilter.ALL, 0,
                        targetFilter);
            }
            case "report_clear_target" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, currentFilter, 0, null);
            }
            case "report_prev_page" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, currentFilter, Math.max(0, currentPage - 1),
                        targetFilter);
            }
            case "report_next_page" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, currentFilter, currentPage + 1, targetFilter);
            }
            case "report_refresh" -> {
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportsMenu(player, currentFilter, currentPage, targetFilter);
            }
            case "report_purge_prompt" -> {
                if (!checkPerm(player, "maxstaff.reports.delete")) {
                    return;
                }
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportPurgeConfirmMenu(player, closedCount, currentFilter, currentPage,
                        targetFilter);
            }
            case "report_entry" -> {
                String reportId = meta.getPersistentDataContainer().get(Objects.requireNonNull(reportIdKey),
                        Objects.requireNonNull(PersistentDataType.STRING));
                if (reportId == null || reportId.isBlank()) {
                    return;
                }
                if (clickType == ClickType.RIGHT) {
                    teleportStaffToReportTarget(player, reportId, config);
                } else if (clickType == ClickType.SHIFT_LEFT) {
                    if (!checkPerm(player, "maxstaff.reports.manage")) {
                        return;
                    }
                    plugin.getReportManager().claimReportAsync(player, reportId).whenComplete((result, err) ->
                            FoliaCompat.runForEntity(plugin, player, () -> {
                                if (!player.isOnline()) {
                                    return;
                                }
                                sendReportActionFeedback(player, result, config.getReportsClaimSuccess(),
                                        Sound.ENTITY_EXPERIENCE_ORB_PICKUP, config);
                                plugin.getGuiManager().openReportsMenu(player, currentFilter, currentPage,
                                        targetFilter);
                            }));
                } else {
                    clickSound(player, Sound.UI_BUTTON_CLICK);
                    plugin.getGuiManager().openReportDetailMenu(player, reportId, currentFilter, currentPage,
                            targetFilter);
                }
            }
            default -> {
            }
        }
    }

    private void handleReportsDetailMenu(Player player, ItemStack item, MaxStaffHolder holder,
            MainConfigManager config, ClickType clickType) {
        if (!item.hasItemMeta()) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null || "report_noop".equals(action) || "border".equals(action)) {
            return;
        }

        String reportId = holder.getData("reportId") instanceof String id ? id : null;
        long sequence = holder.getData("sequence") instanceof Long s ? s : 0L;
        org.zkaleejoo.managers.ReportFilter returnFilter = org.zkaleejoo.managers.ReportFilter
                .fromString(holder.getData("filter") instanceof String raw ? raw : null);
        int returnPage = holder.getData("page") instanceof Integer p ? p : 0;
        String returnTargetFilter = holder.getData("targetFilter") instanceof String tf ? tf : null;
        String targetName = holder.getTargetName();

        if ("report_back_list".equals(action)) {
            clickSound(player, Sound.UI_BUTTON_CLICK);
            plugin.getGuiManager().openReportsMenu(player, returnFilter, returnPage, returnTargetFilter);
            return;
        }

        if (reportId == null || reportId.isBlank()) {
            return;
        }

        switch (action) {
            case "report_claim" -> {
                if (!checkPerm(player, "maxstaff.reports.manage")) {
                    return;
                }
                plugin.getReportManager().claimReportAsync(player, reportId).whenComplete((result, err) ->
                        FoliaCompat.runForEntity(plugin, player, () -> {
                            if (!player.isOnline()) {
                                return;
                            }
                            sendReportActionFeedback(player, result, config.getReportsClaimSuccess(),
                                    Sound.ENTITY_EXPERIENCE_ORB_PICKUP, config);
                            plugin.getGuiManager().openReportDetailMenu(player, reportId, returnFilter, returnPage,
                                    returnTargetFilter);
                        }));
            }
            case "report_unclaim" -> {
                if (!checkPerm(player, "maxstaff.reports.manage")) {
                    return;
                }
                plugin.getReportManager().unclaimReportAsync(player, reportId).whenComplete((result, err) ->
                        FoliaCompat.runForEntity(plugin, player, () -> {
                            if (!player.isOnline()) {
                                return;
                            }
                            sendReportActionFeedback(player, result, config.getReportsUnclaimSuccess(),
                                    Sound.UI_BUTTON_CLICK, config);
                            plugin.getGuiManager().openReportDetailMenu(player, reportId, returnFilter, returnPage,
                                    returnTargetFilter);
                        }));
            }
            case "report_resolve" -> {
                if (!checkPerm(player, "maxstaff.reports.manage")) {
                    return;
                }
                plugin.getReportManager()
                        .closeReportAsync(player, reportId, org.zkaleejoo.managers.ReportStatus.RESOLVED)
                        .whenComplete((result, err) -> FoliaCompat.runForEntity(plugin, player, () -> {
                            if (!player.isOnline()) {
                                return;
                            }
                            sendReportActionFeedback(player, result, config.getReportsResolveSuccess(),
                                    Sound.ENTITY_PLAYER_LEVELUP, config);
                            plugin.getGuiManager().openReportDetailMenu(player, reportId, returnFilter, returnPage,
                                    returnTargetFilter);
                        }));
            }
            case "report_reject" -> {
                if (!checkPerm(player, "maxstaff.reports.manage")) {
                    return;
                }
                plugin.getReportManager()
                        .closeReportAsync(player, reportId, org.zkaleejoo.managers.ReportStatus.REJECTED)
                        .whenComplete((result, err) -> FoliaCompat.runForEntity(plugin, player, () -> {
                            if (!player.isOnline()) {
                                return;
                            }
                            sendReportActionFeedback(player, result, config.getReportsRejectSuccess(),
                                    Sound.BLOCK_NOTE_BLOCK_BASS, config);
                            plugin.getGuiManager().openReportDetailMenu(player, reportId, returnFilter, returnPage,
                                    returnTargetFilter);
                        }));
            }
            case "report_tp" -> {
                if (clickType == ClickType.RIGHT) {
                    teleportStaffToReportLocation(player, reportId, config);
                } else {
                    teleportStaffToReportTarget(player, reportId, config);
                }
            }
            case "report_inspect" -> {
                if (targetName == null || targetName.isBlank()) {
                    return;
                }
                Player target = Bukkit.getPlayerExact(targetName);
                if (target != null && target.isOnline()) {
                    clickSound(player, Sound.UI_BUTTON_CLICK);
                    plugin.getGuiManager().openUserInfoMenu(player, target);
                } else if (checkPerm(player, "maxstaff.history")) {
                    clickSound(player, Sound.UI_BUTTON_CLICK);
                    plugin.getGuiManager().openHistoryMenu(player, targetName);
                }
            }
            case "report_freeze" -> {
                if (!plugin.isModuleEnabled("freeze")) {
                    clickSound(player, Sound.ENTITY_VILLAGER_NO);
                    player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                            + config.getReportsModuleUnavailable().replace("{module}", "freeze")));
                    return;
                }
                if (!checkPerm(player, "maxstaff.freeze")) {
                    return;
                }
                Player target = targetName != null ? Bukkit.getPlayerExact(targetName) : null;
                if (target == null || !target.isOnline()) {
                    clickSound(player, Sound.ENTITY_VILLAGER_NO);
                    player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getGuiPlayerOffline()));
                    return;
                }
                if (target.hasPermission("maxstaff.admin") || target.hasPermission("maxstaff.freeze")) {
                    clickSound(player, Sound.ENTITY_VILLAGER_NO);
                    player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                            + config.getReportsFreezeProtected().replace("{target}", target.getName())));
                    return;
                }
                plugin.getFreezeManager().toggleFreeze(player, target);
                plugin.getGuiManager().openReportDetailMenu(player, reportId, returnFilter, returnPage,
                        returnTargetFilter);
            }
            case "report_sanction" -> {
                if (!plugin.isModuleEnabled("sanctions-gui") || !plugin.isModuleEnabled("punishments")) {
                    clickSound(player, Sound.ENTITY_VILLAGER_NO);
                    player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                            + config.getReportsModuleUnavailable().replace("{module}", "sanctions")));
                    return;
                }
                if (!checkPerm(player, "maxstaff.punish")) {
                    return;
                }
                if (targetName == null || targetName.isBlank()) {
                    return;
                }
                if (targetName.equalsIgnoreCase(player.getName())) {
                    clickSound(player, Sound.ENTITY_VILLAGER_NO);
                    player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                            + config.getCommandSanctionSelf()));
                    return;
                }
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openSanctionMenu(player, targetName, reportId, returnFilter, returnPage,
                        returnTargetFilter);
            }
            case "report_delete_prompt" -> {
                if (!checkPerm(player, "maxstaff.reports.delete")) {
                    return;
                }
                clickSound(player, Sound.UI_BUTTON_CLICK);
                plugin.getGuiManager().openReportDeleteConfirmMenu(player, reportId, sequence, returnFilter,
                        returnPage, returnTargetFilter);
            }
            default -> {
            }
        }
    }

    private void handleReportsConfirmMenu(Player player, ItemStack item, MaxStaffHolder holder,
            MainConfigManager config) {
        if (!item.hasItemMeta()) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        String action = meta.getPersistentDataContainer().get(Objects.requireNonNull(actionKey),
                Objects.requireNonNull(PersistentDataType.STRING));
        if (action == null) {
            return;
        }

        String confirmType = holder.getData("confirmType") instanceof String t ? t : "";
        String reportId = holder.getData("reportId") instanceof String id ? id : null;
        long sequence = holder.getData("sequence") instanceof Long s ? s : 0L;
        org.zkaleejoo.managers.ReportFilter returnFilter = org.zkaleejoo.managers.ReportFilter
                .fromString(holder.getData("filter") instanceof String raw ? raw : null);
        int returnPage = holder.getData("page") instanceof Integer p ? p : 0;
        String returnTargetFilter = holder.getData("targetFilter") instanceof String tf ? tf : null;

        if ("report_confirm_no".equals(action)) {
            clickSound(player, Sound.ENTITY_VILLAGER_NO);
            if ("delete_report".equals(confirmType) && reportId != null) {
                plugin.getGuiManager().openReportDetailMenu(player, reportId, returnFilter, returnPage,
                        returnTargetFilter);
            } else {
                plugin.getGuiManager().openReportsMenu(player, returnFilter, returnPage, returnTargetFilter);
            }
            return;
        }

        if (!"report_confirm_yes".equals(action)) {
            return;
        }

        if (!checkPerm(player, "maxstaff.reports.delete")) {
            player.closeInventory();
            return;
        }

        if ("delete_report".equals(confirmType) && reportId != null) {
            plugin.getReportManager().deleteReportAsync(reportId).whenComplete((deleted, err) ->
                    FoliaCompat.runForEntity(plugin, player, () -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        if (Boolean.TRUE.equals(deleted)) {
                            clickSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
                            player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                                    + config.getReportsDeleteSuccess().replace("{sequence}", String.valueOf(sequence))));
                        } else {
                            clickSound(player, Sound.ENTITY_VILLAGER_NO);
                            player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                                    + config.getReportsNotFound()));
                        }
                        plugin.getGuiManager().openReportsMenu(player, returnFilter, returnPage, returnTargetFilter);
                    }));
        } else if ("purge_closed".equals(confirmType)) {
            plugin.getReportManager().purgeClosedReportsAsync().whenComplete((removed, err) ->
                    FoliaCompat.runForEntity(plugin, player, () -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        int count = removed != null ? removed : 0;
                        if (count > 0) {
                            clickSound(player, Sound.ENTITY_EXPERIENCE_ORB_PICKUP);
                            player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                                    + config.getReportsPurgeSuccess().replace("{amount}", String.valueOf(count))));
                        } else {
                            clickSound(player, Sound.ENTITY_VILLAGER_NO);
                            player.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                                    + config.getReportsPurgeEmpty()));
                        }
                        plugin.getGuiManager().openReportsMenu(player, returnFilter, 0, returnTargetFilter);
                    }));
        }
    }

    private void teleportStaffToReportTarget(Player staff, String reportId, MainConfigManager config) {
        plugin.getReportManager().findByIdAsync(reportId).whenComplete((found, err) ->
                FoliaCompat.runForEntity(plugin, staff, () -> {
                    if (!staff.isOnline()) {
                        return;
                    }
                    if (found == null || found.isEmpty()) {
                        clickSound(staff, Sound.ENTITY_VILLAGER_NO);
                        staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getReportsNotFound()));
                        return;
                    }
                    org.zkaleejoo.managers.ReportRecord record = found.get();
                    Player target = record.targetUuid() != null ? Bukkit.getPlayer(record.targetUuid()) : null;
                    if (target == null && record.targetName() != null) {
                        target = Bukkit.getPlayerExact(record.targetName());
                    }
                    if (target == null || !target.isOnline()) {
                        clickSound(staff, Sound.ENTITY_VILLAGER_NO);
                        staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getGuiPlayerOffline()));
                        return;
                    }
                    FoliaCompat.teleport(staff, target.getLocation());
                    clickSound(staff, Sound.ENTITY_ENDERMAN_TELEPORT);
                    staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                            + config.getReportsTpTargetSuccess().replace("{target}", target.getName())));
                    staff.closeInventory();
                }));
    }

    private void teleportStaffToReportLocation(Player staff, String reportId, MainConfigManager config) {
        plugin.getReportManager().findByIdAsync(reportId).whenComplete((found, err) ->
                FoliaCompat.runForEntity(plugin, staff, () -> {
                    if (!staff.isOnline()) {
                        return;
                    }
                    if (found == null || found.isEmpty()) {
                        clickSound(staff, Sound.ENTITY_VILLAGER_NO);
                        staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + config.getReportsNotFound()));
                        return;
                    }
                    org.zkaleejoo.managers.ReportRecord record = found.get();
                    org.bukkit.World world = record.world() != null ? Bukkit.getWorld(record.world()) : null;
                    if (world == null) {
                        clickSound(staff, Sound.ENTITY_VILLAGER_NO);
                        String serverLabel = record.serverId() == null || record.serverId().isBlank()
                                ? "Unknown"
                                : record.serverId();
                        staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                                + config.getReportsTpWorldMissing()
                                        .replace("{world}", String.valueOf(record.world()))
                                        .replace("{server}", serverLabel)));
                        return;
                    }
                    org.bukkit.Location dest = new org.bukkit.Location(world,
                            record.x() + 0.5, record.y(), record.z() + 0.5,
                            staff.getLocation().getYaw(), staff.getLocation().getPitch());
                    FoliaCompat.teleport(staff, dest);
                    clickSound(staff, Sound.ENTITY_ENDERMAN_TELEPORT);
                    staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix()
                            + config.getReportsTpLocationSuccess()
                                    .replace("{sequence}", String.valueOf(record.sequentialIndex()))
                                    .replace("{world}", world.getName())
                                    .replace("{x}", String.valueOf(record.x()))
                                    .replace("{y}", String.valueOf(record.y()))
                                    .replace("{z}", String.valueOf(record.z()))));
                    staff.closeInventory();
                }));
    }

    private void sendReportActionFeedback(Player staff, org.zkaleejoo.managers.ReportStorage.ActionResult result,
            String successTemplate, Sound successSound, MainConfigManager config) {
        if (result == null) {
            clickSound(staff, Sound.ENTITY_VILLAGER_NO);
            return;
        }
        if (result.isSuccess() && result.report() != null) {
            clickSound(staff, successSound);
            String msg = successTemplate
                    .replace("{sequence}", String.valueOf(result.report().sequentialIndex()))
                    .replace("{target}", result.report().targetName())
                    .replace("{reporter}", result.report().reporterName());
            staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + msg));
            return;
        }

        clickSound(staff, Sound.ENTITY_VILLAGER_NO);
        String conflictStaff = result.conflictStaffName() != null ? result.conflictStaffName() : "Staff";
        String errorMessage = switch (result.status()) {
            case NOT_FOUND -> config.getReportsNotFound();
            case ALREADY_CLAIMED -> config.getReportsAlreadyClaimed().replace("{staff}", conflictStaff);
            case ALREADY_CLOSED -> config.getReportsAlreadyClosed();
            case NOT_CLAIMED -> config.getReportsNotClaimed();
            case CLAIMED_BY_OTHER -> config.getReportsClaimedByOther().replace("{staff}", conflictStaff);
            case SELF_REPORT_RESTRICTED -> config.getReportsSelfRestricted();
            default -> config.getReportsNotFound();
        };
        staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + errorMessage));
    }

    private void executePunishment(Player staff, String target, String type, String reason, String duration) {
        switch (type) {
            case "BAN" -> plugin.getPunishmentManager().banPlayer(staff, target, reason, duration);
            case "MUTE" -> plugin.getPunishmentManager().mutePlayer(staff, target, reason, duration);
            case "KICK" -> plugin.getPunishmentManager().kickPlayer(staff, target, reason);
        }
    }

    private void clickSound(Player player, Sound sound) {
        org.bukkit.Location loc = player.getLocation();
        if (loc != null) {
            player.playSound(loc, Objects.requireNonNull(sound), 1.0f, 1.0f);
        }
    }

    private boolean checkPerm(Player player, String permission) {
        if (!CommandContextUtil.hasPermissionOrAdmin(player, permission)) {
            plugin.getLogger().fine("[debug-perm] checkPerm failed in GuiListener: staff=" + player.getName()
                    + ", missingNode=" + permission);
            clickSound(player, Sound.ENTITY_VILLAGER_NO);
            player.sendMessage(MessageUtils.getColoredMessage(
                    plugin.getMainConfigManager().getPrefix() + plugin.getMainConfigManager().getNoPermission()));
            return false;
        }
        return true;
    }

    private boolean validateDurationLimit(Player staff, String punishmentType, String durationToken,
            MainConfigManager config) {
        if (punishmentType.equalsIgnoreCase("kick")) {
            return true;
        }
        if (config.isPunishmentDurationAllowed(staff, punishmentType, durationToken)) {
            return true;
        }

        long maxLimit = config.getPunishmentDurationLimit(staff, punishmentType);
        String maxDisplay = maxLimit == Long.MIN_VALUE
                ? config.getTimeUnitPermanent()
                : org.zkaleejoo.utils.TimeUtils.getDurationString(maxLimit, config);
        String durationDisplay = org.zkaleejoo.utils.TimeUtils
                .getDurationString(org.zkaleejoo.utils.TimeUtils.parseDuration(durationToken), config);
        String message = config.getMsgPunishmentLimitExceeded()
                .replace("{type}", punishmentType.toUpperCase())
                .replace("{duration}", durationDisplay)
                .replace("{max}", maxDisplay);
        staff.sendMessage(MessageUtils.getColoredMessage(config.getPrefix() + message));
        return false;
    }
}

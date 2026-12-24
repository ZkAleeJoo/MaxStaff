package org.zkaleejoo.managers;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.zkaleejoo.MaxStaff;
import org.zkaleejoo.commands.CommandContextUtil;
import org.zkaleejoo.config.MainConfigManager;
import org.zkaleejoo.utils.FoliaCompat;
import org.zkaleejoo.utils.MaxStaffHolder;
import org.zkaleejoo.utils.MessageUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

public class ReportGuiRenderer {

    private static final int LIST_SIZE = 54;
    private static final int DETAIL_SIZE = 45;
    private static final int CONFIRM_SIZE = 27;
    private static final int REASON_WRAP_WIDTH = 36;

    private final MaxStaff plugin;
    private final NamespacedKey actionKey;
    private final NamespacedKey reportIdKey;

    public ReportGuiRenderer(MaxStaff plugin) {
        this.plugin = plugin;
        this.actionKey = new NamespacedKey(plugin, "gui_action");
        this.reportIdKey = new NamespacedKey(plugin, "report_id");
    }

    public void openReportsList(Player staff, ReportFilter filter, int page, String targetFilter) {
        ReportFilter resolvedFilter = filter == null ? ReportFilter.OPEN : filter;
        String cleanTargetFilter = (targetFilter == null || targetFilter.isBlank()) ? null : targetFilter.trim();

        plugin.getReportManager().findAllAsync().whenComplete((allReports, error) -> {
            if (error != null) {
                plugin.getLogger().warning("Could not load reports list: " + error.getMessage());
                return;
            }
            List<ReportRecord> safeReports = allReports != null ? allReports : List.of();
            FoliaCompat.runForEntity(plugin, staff, () -> {
                if (!staff.isOnline()) {
                    return;
                }
                renderReportsList(staff, safeReports, resolvedFilter, page, cleanTargetFilter);
            });
        });
    }

    private void renderReportsList(Player staff, List<ReportRecord> allReports, ReportFilter filter, int page,
            String targetFilter) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        UUID viewerUuid = staff.getUniqueId();

        List<ReportRecord> scopedReports = targetFilter == null
                ? allReports
                : allReports.stream()
                        .filter(record -> record.targetName() != null
                                && record.targetName().equalsIgnoreCase(targetFilter))
                        .toList();

        int openCount = 0;
        int claimedCount = 0;
        int mineCount = 0;
        int closedCount = 0;
        for (ReportRecord record : scopedReports) {
            if (ReportFilter.OPEN.matches(record, viewerUuid)) {
                openCount++;
            }
            if (ReportFilter.CLAIMED.matches(record, viewerUuid)) {
                claimedCount++;
            }
            if (ReportFilter.MINE.matches(record, viewerUuid)) {
                mineCount++;
            }
            if (ReportFilter.CLOSED.matches(record, viewerUuid)) {
                closedCount++;
            }
        }
        int allCount = scopedReports.size();

        List<ReportRecord> filtered = scopedReports.stream()
                .filter(record -> filter.matches(record, viewerUuid))
                .toList();

        List<Integer> contentSlots = getBorderContentSlots(LIST_SIZE);
        int pageSize = Math.max(1, contentSlots.size());
        int totalPages = Math.max(1, (int) Math.ceil((double) filtered.size() / pageSize));
        int currentPage = Math.max(0, Math.min(page, totalPages - 1));

        String filterLabel = getFilterLabel(filter, cfg);
        String rawTitle = targetFilter == null
                ? cfg.getGuiReportsTitle()
                        .replace("{filter}", filterLabel)
                        .replace("{page}", String.valueOf(currentPage + 1))
                        .replace("{total}", String.valueOf(totalPages))
                : cfg.getGuiReportsTitlePlayer()
                        .replace("{target}", targetFilter)
                        .replace("{filter}", filterLabel)
                        .replace("{page}", String.valueOf(currentPage + 1))
                        .replace("{total}", String.valueOf(totalPages));

        MaxStaffHolder holder = new MaxStaffHolder("REPORTS_LIST", targetFilter);
        holder.setData("filter", filter.name());
        holder.setData("page", currentPage);
        holder.setData("targetFilter", targetFilter);
        holder.setData("closedCount", closedCount);

        Inventory gui = Bukkit.createInventory(holder, LIST_SIZE, MessageUtils.createMenuTitle(rawTitle));
        holder.setInventory(gui);

        fillBorder(gui, cfg);

        if (filtered.isEmpty()) {
            gui.setItem(22, createActionItem(cfg.getGuiReportsEmptyMat(), cfg.getGuiReportsEmptyName(),
                    cfg.getGuiReportsEmptyLore(), "report_noop", false));
        } else {
            boolean canManage = CommandContextUtil.hasPermissionOrAdmin(staff, "maxstaff.reports.manage");
            int start = currentPage * pageSize;
            int end = Math.min(start + pageSize, filtered.size());
            int slotIndex = 0;
            for (int i = start; i < end && slotIndex < contentSlots.size(); i++) {
                gui.setItem(contentSlots.get(slotIndex++),
                        createReportListItem(filtered.get(i), cfg, canManage));
            }
        }

        // Bottom bar (slots 45..53)
        if (currentPage > 0) {
            gui.setItem(45, createActionItem(cfg.getNavPrevMat(), cfg.getNavPrevName(),
                    List.of(cfg.getGuiNavLorePage().replace("{page}", String.valueOf(currentPage))),
                    "report_prev_page", false));
        }

        gui.setItem(46, createFilterButton(cfg.getGuiReportsFilterOpenMat(), cfg.getGuiReportsFilterOpenName(),
                openCount, cfg, "report_filter_open", filter == ReportFilter.OPEN));
        gui.setItem(47, createFilterButton(cfg.getGuiReportsFilterClaimedMat(), cfg.getGuiReportsFilterClaimedName(),
                claimedCount, cfg, "report_filter_claimed", filter == ReportFilter.CLAIMED));
        gui.setItem(48, createFilterButton(cfg.getGuiReportsFilterMineMat(), cfg.getGuiReportsFilterMineName(),
                mineCount, cfg, "report_filter_mine", filter == ReportFilter.MINE));

        List<String> pageInfoLore = new ArrayList<>();
        for (String line : cfg.getGuiReportsPageInfoLore()) {
            pageInfoLore.add(line
                    .replace("{page}", String.valueOf(currentPage + 1))
                    .replace("{total}", String.valueOf(totalPages))
                    .replace("{filter}", filterLabel)
                    .replace("{count}", String.valueOf(filtered.size()))
                    .replace("{total-records}", String.valueOf(allCount)));
        }
        if (targetFilter != null) {
            pageInfoLore.add(cfg.getGuiReportsClearFilterHint());
        }
        String centerAction = targetFilter != null ? "report_clear_target" : "report_filter_all";
        gui.setItem(49, createActionItem(cfg.getGuiReportsFilterAllMat(),
                cfg.getGuiReportsPageInfoName()
                        .replace("{page}", String.valueOf(currentPage + 1))
                        .replace("{total}", String.valueOf(totalPages))
                        .replace("{count}", String.valueOf(allCount)),
                pageInfoLore,
                centerAction,
                targetFilter == null && filter == ReportFilter.ALL));

        gui.setItem(50, createFilterButton(cfg.getGuiReportsFilterClosedMat(), cfg.getGuiReportsFilterClosedName(),
                closedCount, cfg, "report_filter_closed", filter == ReportFilter.CLOSED));

        if (closedCount > 0 && CommandContextUtil.hasPermissionOrAdmin(staff, "maxstaff.reports.delete")) {
            int finalClosedCount = closedCount;
            List<String> purgeLore = cfg.getGuiReportsPurgeLore().stream()
                    .map(line -> line.replace("{closed}", String.valueOf(finalClosedCount)))
                    .toList();
            gui.setItem(51, createActionItem(cfg.getGuiReportsPurgeMat(), cfg.getGuiReportsPurgeName(),
                    purgeLore, "report_purge_prompt", false));
        }

        gui.setItem(52, createActionItem(cfg.getGuiReportsRefreshMat(), cfg.getGuiReportsRefreshName(),
                cfg.getGuiReportsRefreshLore(), "report_refresh", false));

        if (currentPage + 1 < totalPages) {
            gui.setItem(53, createActionItem(cfg.getNavNextMat(), cfg.getNavNextName(),
                    List.of(cfg.getGuiNavLorePage().replace("{page}", String.valueOf(currentPage + 2))),
                    "report_next_page", false));
        }

        staff.openInventory(Objects.requireNonNull(gui));
    }

    public void openReportDetail(Player staff, String reportId, ReportFilter returnFilter, int returnPage,
            String returnTargetFilter) {
        ReportFilter safeReturnFilter = returnFilter == null ? ReportFilter.OPEN : returnFilter;

        FoliaCompat.runAsync(plugin, () -> {
            Optional<ReportRecord> found = plugin.getReportManager().findByIdBlocking(reportId);
            if (found.isEmpty()) {
                FoliaCompat.runForEntity(plugin, staff, () -> {
                    if (!staff.isOnline()) {
                        return;
                    }
                    MainConfigManager cfg = plugin.getMainConfigManager();
                    staff.sendMessage(MessageUtils.getColoredMessage(cfg.getPrefix() + cfg.getReportsNotFound()));
                    openReportsList(staff, safeReturnFilter, returnPage, returnTargetFilter);
                });
                return;
            }

            ReportRecord record = found.get();
            List<ReportRecord> allReports = plugin.getReportManager().findAllBlocking();
            int openReportsOnTarget = 0;
            for (ReportRecord entry : allReports) {
                if (!entry.status().isClosed() && entry.isTarget(record.targetUuid(), record.targetName())) {
                    openReportsOnTarget++;
                }
            }

            int bans = plugin.getPunishmentManager().getHistoryCount(record.targetName(), "BAN");
            int mutes = plugin.getPunishmentManager().getHistoryCount(record.targetName(), "MUTE");
            int kicks = plugin.getPunishmentManager().getHistoryCount(record.targetName(), "KICK");
            int warns = plugin.getPunishmentManager().getHistoryCount(record.targetName(), "WARN");
            int finalOpenReports = openReportsOnTarget;

            FoliaCompat.runForEntity(plugin, staff, () -> {
                if (!staff.isOnline()) {
                    return;
                }
                renderReportDetail(staff, record, finalOpenReports, bans, mutes, kicks, warns,
                        safeReturnFilter, returnPage, returnTargetFilter);
            });
        });
    }

    private void renderReportDetail(Player staff, ReportRecord record, int openReportsOnTarget,
            int bans, int mutes, int kicks, int warns,
            ReportFilter returnFilter, int returnPage, String returnTargetFilter) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        String title = cfg.getGuiReportsDetailTitle()
                .replace("{sequence}", String.valueOf(record.sequentialIndex()))
                .replace("{target}", record.targetName());

        MaxStaffHolder holder = new MaxStaffHolder("REPORTS_DETAIL", record.targetName());
        holder.setData("reportId", record.id());
        holder.setData("sequence", record.sequentialIndex());
        holder.setData("filter", returnFilter.name());
        holder.setData("page", returnPage);
        holder.setData("targetFilter", returnTargetFilter);

        Inventory gui = Bukkit.createInventory(holder, DETAIL_SIZE, MessageUtils.createMenuTitle(title));
        holder.setInventory(gui);

        fillBorder(gui, cfg);

        Player onlineTarget = resolveOnlinePlayer(record.targetUuid(), record.targetName());
        Player onlineReporter = resolveOnlinePlayer(record.reporterUuid(), record.reporterName());
        String targetStatus = onlineTarget != null ? cfg.getStatusOnline() : cfg.getStatusOffline();
        String reporterStatus = onlineReporter != null ? cfg.getStatusOnline() : cfg.getStatusOffline();
        String statusDisplay = formatStatus(record.status(), cfg);
        String claimer = record.claimedByName() != null ? record.claimedByName() : cfg.getGuiReportsUnassignedLabel();
        String handler = record.handledByName() != null ? record.handledByName() : cfg.getGuiReportsUnassignedLabel();
        String age = formatRelativeAge(record.createdAtEpochMillis(), cfg);

        // Slot 4: Reported target head
        List<String> targetLore = cfg.getGuiReportsDetailTargetHeadLore().stream()
                .map(line -> line
                        .replace("{target}", record.targetName())
                        .replace("{target_status}", targetStatus)
                        .replace("{open_reports}", String.valueOf(openReportsOnTarget))
                        .replace("{bans}", String.valueOf(bans))
                        .replace("{mutes}", String.valueOf(mutes))
                        .replace("{warns}", String.valueOf(warns))
                        .replace("{kicks}", String.valueOf(kicks)))
                .toList();
        gui.setItem(4, createPlayerSkull(record.targetUuid(), record.targetName(),
                cfg.getGuiReportsDetailTargetHeadName().replace("{target}", record.targetName()),
                targetLore, "report_noop", record.id()));

        // Slot 11: Full Report Details card
        List<String> infoLore = expandReportLoreLines(cfg.getGuiReportsDetailInfoLore(), record, cfg,
                statusDisplay, targetStatus, claimer, handler, age, false, false, false);
        gui.setItem(11, createActionItem(cfg.getGuiReportsInfoMat(),
                cfg.getGuiReportsDetailInfoName()
                        .replace("{sequence}", String.valueOf(record.sequentialIndex()))
                        .replace("{target}", record.targetName()),
                infoLore, "report_noop", false));

        // Slot 13: Status Badge
        Material statusMat = switch (record.status()) {
            case OPEN -> cfg.getGuiReportsStatusOpenMat();
            case CLAIMED -> cfg.getGuiReportsStatusClaimedMat();
            case RESOLVED -> cfg.getGuiReportsStatusResolvedMat();
            case REJECTED -> cfg.getGuiReportsStatusRejectedMat();
        };
        List<String> statusLore = cfg.getGuiReportsDetailStatusLore().stream()
                .map(line -> line
                        .replace("{sequence}", String.valueOf(record.sequentialIndex()))
                        .replace("{status}", statusDisplay)
                        .replace("{claimer}", claimer)
                        .replace("{handler}", handler))
                .toList();
        gui.setItem(13, createActionItem(statusMat,
                cfg.getGuiReportsDetailStatusName().replace("{status}", statusDisplay),
                statusLore, "report_noop", record.status() == ReportStatus.CLAIMED));

        // Slot 15: Reporter Head
        String notifiedStatus;
        if (!record.status().isClosed()) {
            notifiedStatus = cfg.getGuiReportsDetailNotClosed();
        } else if (record.reporterNotified()) {
            notifiedStatus = cfg.getGuiReportsDetailNotifiedYes();
        } else {
            notifiedStatus = cfg.getGuiReportsDetailNotifiedPending();
        }
        List<String> reporterLore = cfg.getGuiReportsDetailReporterLore().stream()
                .map(line -> line
                        .replace("{reporter}", record.reporterName())
                        .replace("{reporter_status}", reporterStatus)
                        .replace("{world}", record.world())
                        .replace("{x}", String.valueOf(record.x()))
                        .replace("{y}", String.valueOf(record.y()))
                        .replace("{z}", String.valueOf(record.z()))
                        .replace("{notified_status}", notifiedStatus))
                .toList();
        gui.setItem(15, createPlayerSkull(record.reporterUuid(), record.reporterName(),
                cfg.getGuiReportsDetailReporterName().replace("{reporter}", record.reporterName()),
                reporterLore, "report_noop", record.id()));

        // Row 3 Action Bar (slots 19..25)
        boolean canManage = CommandContextUtil.hasPermissionOrAdmin(staff, "maxstaff.reports.manage");
        boolean canOverride = CommandContextUtil.hasPermissionOrAdmin(staff, "maxstaff.reports.override");
        boolean claimedByMe = record.isClaimedBy(staff.getUniqueId(), staff.getName());

        // Slot 19: Claim / Unclaim / Take Over / Locked
        if (record.status().isClosed()) {
            List<String> closedLore = cfg.getGuiReportsBtnClosedLore().stream()
                    .map(l -> l.replace("{status}", statusDisplay).replace("{handler}", handler))
                    .toList();
            gui.setItem(19, createActionItem(cfg.getGuiReportsLockedMat(), cfg.getGuiReportsBtnClosedName(),
                    closedLore, "report_noop", false));
        } else if (record.status() == ReportStatus.OPEN) {
            gui.setItem(19, createActionItem(cfg.getGuiReportsClaimMat(), cfg.getGuiReportsBtnClaimName(),
                    cfg.getGuiReportsBtnClaimLore(), canManage ? "report_claim" : "report_noop", canManage));
        } else if (claimedByMe) {
            gui.setItem(19, createActionItem(cfg.getGuiReportsUnclaimMat(), cfg.getGuiReportsBtnUnclaimName(),
                    cfg.getGuiReportsBtnUnclaimLore(), canManage ? "report_unclaim" : "report_noop", false));
        } else if (canOverride && canManage) {
            List<String> takeoverLore = cfg.getGuiReportsBtnTakeoverLore().stream()
                    .map(l -> l.replace("{claimer}", claimer))
                    .toList();
            gui.setItem(19, createActionItem(cfg.getGuiReportsTakeoverMat(), cfg.getGuiReportsBtnTakeoverName(),
                    takeoverLore, "report_claim", false));
        } else {
            List<String> lockedLore = cfg.getGuiReportsBtnLockedLore().stream()
                    .map(l -> l.replace("{claimer}", claimer))
                    .toList();
            gui.setItem(19, createActionItem(cfg.getGuiReportsLockedMat(),
                    cfg.getGuiReportsBtnLockedName().replace("{claimer}", claimer),
                    lockedLore, "report_noop", false));
        }

        // Slot 20: Teleport (Left = Target, Right = Report location)
        List<String> tpLore = cfg.getGuiReportsBtnTpLore().stream()
                .map(line -> line
                        .replace("{target}", record.targetName())
                        .replace("{target_status}", targetStatus)
                        .replace("{world}", record.world())
                        .replace("{x}", String.valueOf(record.x()))
                        .replace("{y}", String.valueOf(record.y()))
                        .replace("{z}", String.valueOf(record.z())))
                .toList();
        gui.setItem(20, createActionItem(cfg.getGuiReportsTpMat(), cfg.getGuiReportsBtnTpName(),
                tpLore, "report_tp", false));

        // Slot 21: Inspect / Profile
        gui.setItem(21, createActionItem(cfg.getGuiReportsInspectMat(), cfg.getGuiReportsBtnInspectName(),
                cfg.getGuiReportsBtnInspectLore(), "report_inspect", false));

        // Slot 22: Freeze Target
        boolean isFrozen = onlineTarget != null && plugin.getFreezeManager() != null
                && plugin.getFreezeManager().isFrozen(onlineTarget);
        String freezeStatus = isFrozen ? cfg.getGuiReportsBtnFreezeStatusFrozen()
                : cfg.getGuiReportsBtnFreezeStatusNormal();
        List<String> freezeLore = cfg.getGuiReportsBtnFreezeLore().stream()
                .map(line -> line.replace("{freeze_status}", freezeStatus).replace("{target}", record.targetName()))
                .toList();
        gui.setItem(22, createActionItem(cfg.getGuiReportsFreezeMat(), cfg.getGuiReportsBtnFreezeName(),
                freezeLore, "report_freeze", isFrozen));

        // Slot 23: Sanction Player
        boolean willAutoResolve = claimedByMe && cfg.isReportAutoResolveOnSanction();
        List<String> sanctionLore = new ArrayList<>();
        for (String line : cfg.getGuiReportsBtnSanctionLore()) {
            if (line.contains("{auto_resolve_line}")) {
                if (willAutoResolve) {
                    sanctionLore.add(line.replace("{auto_resolve_line}", cfg.getGuiReportsBtnSanctionAutoResolveLine()));
                }
            } else {
                sanctionLore.add(line.replace("{target}", record.targetName()));
            }
        }
        gui.setItem(23, createActionItem(cfg.getGuiReportsSanctionMat(), cfg.getGuiReportsBtnSanctionName(),
                sanctionLore, "report_sanction", willAutoResolve));

        // Slots 24 & 25: Resolve / Reject
        boolean canClose = !record.status().isClosed() && canManage
                && (record.status() == ReportStatus.OPEN || claimedByMe || canOverride);
        gui.setItem(24, createActionItem(
                canClose ? cfg.getGuiReportsResolveMat() : cfg.getGuiReportsLockedMat(),
                cfg.getGuiReportsBtnResolveName(),
                cfg.getGuiReportsBtnResolveLore(),
                canClose ? "report_resolve" : "report_noop",
                false));
        gui.setItem(25, createActionItem(
                canClose ? cfg.getGuiReportsRejectMat() : cfg.getGuiReportsLockedMat(),
                cfg.getGuiReportsBtnRejectName(),
                cfg.getGuiReportsBtnRejectLore(),
                canClose ? "report_reject" : "report_noop",
                false));

        // Slot 31: Delete (only with maxstaff.reports.delete)
        if (CommandContextUtil.hasPermissionOrAdmin(staff, "maxstaff.reports.delete")) {
            List<String> deleteLore = cfg.getGuiReportsBtnDeleteLore().stream()
                    .map(line -> line.replace("{sequence}", String.valueOf(record.sequentialIndex())))
                    .toList();
            gui.setItem(31, createActionItem(cfg.getGuiReportsDeleteMat(), cfg.getGuiReportsBtnDeleteName(),
                    deleteLore, "report_delete_prompt", false));
        }

        // Slot 40: Back to list
        gui.setItem(40, createActionItem(cfg.getNavBackMat(), cfg.getNavBackName(),
                List.of(cfg.getGuiReportsBackListLore()), "report_back_list", false));

        staff.openInventory(Objects.requireNonNull(gui));
    }

    public void openDeleteConfirmMenu(Player staff, String reportId, long sequence, ReportFilter returnFilter,
            int returnPage, String returnTargetFilter) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        String title = cfg.getGuiReportsConfirmDeleteTitle().replace("{sequence}", String.valueOf(sequence));

        MaxStaffHolder holder = new MaxStaffHolder("REPORTS_CONFIRM", null);
        holder.setData("confirmType", "delete_report");
        holder.setData("reportId", reportId);
        holder.setData("sequence", sequence);
        holder.setData("filter", returnFilter.name());
        holder.setData("page", returnPage);
        holder.setData("targetFilter", returnTargetFilter);

        Inventory gui = Bukkit.createInventory(holder, CONFIRM_SIZE, MessageUtils.createMenuTitle(title));
        holder.setInventory(gui);
        fillBorder(gui, cfg);

        List<String> yesLore = cfg.getGuiReportsConfirmDeleteYesLore().stream()
                .map(line -> line.replace("{sequence}", String.valueOf(sequence)))
                .toList();
        gui.setItem(11, createActionItem(cfg.getGuiConfirmYesMat(), cfg.getGuiReportsConfirmYesName(),
                yesLore, "report_confirm_yes", false));
        gui.setItem(15, createActionItem(cfg.getGuiConfirmNoMat(), cfg.getGuiReportsConfirmNoName(),
                cfg.getGuiReportsConfirmNoLore(), "report_confirm_no", false));

        staff.openInventory(Objects.requireNonNull(gui));
    }

    public void openPurgeConfirmMenu(Player staff, int closedCount, ReportFilter returnFilter,
            int returnPage, String returnTargetFilter) {
        MainConfigManager cfg = plugin.getMainConfigManager();
        String title = cfg.getGuiReportsConfirmPurgeTitle();

        MaxStaffHolder holder = new MaxStaffHolder("REPORTS_CONFIRM", null);
        holder.setData("confirmType", "purge_closed");
        holder.setData("filter", returnFilter.name());
        holder.setData("page", returnPage);
        holder.setData("targetFilter", returnTargetFilter);

        Inventory gui = Bukkit.createInventory(holder, CONFIRM_SIZE, MessageUtils.createMenuTitle(title));
        holder.setInventory(gui);
        fillBorder(gui, cfg);

        List<String> yesLore = cfg.getGuiReportsConfirmPurgeYesLore().stream()
                .map(line -> line.replace("{closed}", String.valueOf(closedCount)))
                .toList();
        gui.setItem(11, createActionItem(cfg.getGuiConfirmYesMat(), cfg.getGuiReportsConfirmYesName(),
                yesLore, "report_confirm_yes", false));
        gui.setItem(15, createActionItem(cfg.getGuiConfirmNoMat(), cfg.getGuiReportsConfirmNoName(),
                cfg.getGuiReportsConfirmNoLore(), "report_confirm_no", false));

        staff.openInventory(Objects.requireNonNull(gui));
    }

    private ItemStack createReportListItem(ReportRecord record, MainConfigManager cfg, boolean canManage) {
        Player onlineTarget = resolveOnlinePlayer(record.targetUuid(), record.targetName());
        String targetStatus = onlineTarget != null ? cfg.getStatusOnline() : cfg.getStatusOffline();
        String statusDisplay = formatStatus(record.status(), cfg);
        String staffName;
        if (record.status().isClosed() && record.handledByName() != null) {
            staffName = record.handledByName();
        } else if (record.claimedByName() != null) {
            staffName = record.claimedByName();
        } else {
            staffName = cfg.getGuiReportsUnassignedLabel();
        }
        String age = formatRelativeAge(record.createdAtEpochMillis(), cfg);

        String itemName = cfg.getGuiReportsListItemName()
                .replace("{sequence}", String.valueOf(record.sequentialIndex()))
                .replace("{target}", record.targetName())
                .replace("{status}", statusDisplay);

        List<String> lore = expandReportLoreLines(cfg.getGuiReportsListItemLore(), record, cfg,
                statusDisplay, targetStatus, staffName, staffName, age,
                true, onlineTarget != null, record.status() == ReportStatus.OPEN && canManage);

        return createPlayerSkull(record.targetUuid(), record.targetName(), itemName, lore, "report_entry", record.id());
    }

    private List<String> expandReportLoreLines(List<String> templateLines, ReportRecord record, MainConfigManager cfg,
            String statusDisplay, String targetStatus, String claimer, String handler, String age,
            boolean showDetailHint, boolean showTpHint, boolean showClaimHint) {
        List<String> result = new ArrayList<>();
        String staffDisplay = record.status().isClosed() ? handler : claimer;
        boolean hasServer = record.serverId() != null && !record.serverId().isBlank();

        for (String line : templateLines) {
            if (line.contains("{server_line}")) {
                if (hasServer) {
                    result.add(line.replace("{server_line}",
                            cfg.getGuiReportsServerLine().replace("{server}", record.serverId())));
                }
                continue;
            }
            if (line.contains("{hint_detail}")) {
                if (showDetailHint) {
                    result.add(line.replace("{hint_detail}", cfg.getGuiReportsListHintDetail()));
                }
                continue;
            }
            if (line.contains("{hint_tp}")) {
                if (showTpHint) {
                    result.add(line.replace("{hint_tp}", cfg.getGuiReportsListHintTp()));
                }
                continue;
            }
            if (line.contains("{hint_claim}")) {
                if (showClaimHint) {
                    result.add(line.replace("{hint_claim}", cfg.getGuiReportsListHintQuickClaim()));
                }
                continue;
            }

            if (line.contains("{reason}")) {
                List<String> wrapped = wrapText(record.reason(), REASON_WRAP_WIDTH);
                if (wrapped.isEmpty()) {
                    result.add(replaceCorePlaceholders(line, record, statusDisplay, targetStatus, claimer, handler,
                            staffDisplay, age).replace("{reason}", ""));
                } else {
                    String prefixBeforeReason = line.substring(0, line.indexOf("{reason}"));
                    String continuationColor = extractLastColorPrefix(prefixBeforeReason);
                    result.add(replaceCorePlaceholders(line, record, statusDisplay, targetStatus, claimer, handler,
                            staffDisplay, age).replace("{reason}", wrapped.get(0)));
                    for (int i = 1; i < wrapped.size(); i++) {
                        result.add(continuationColor + wrapped.get(i));
                    }
                }
                continue;
            }

            result.add(replaceCorePlaceholders(line, record, statusDisplay, targetStatus, claimer, handler,
                    staffDisplay, age));
        }
        return result;
    }

    private String replaceCorePlaceholders(String line, ReportRecord record, String statusDisplay,
            String targetStatus, String claimer, String handler, String staffDisplay, String age) {
        return line
                .replace("{id}", record.id())
                .replace("{sequence}", String.valueOf(record.sequentialIndex()))
                .replace("{status}", statusDisplay)
                .replace("{target}", record.targetName())
                .replace("{target_status}", targetStatus)
                .replace("{reporter}", record.reporterName())
                .replace("{date}", record.timestamp())
                .replace("{age}", age)
                .replace("{world}", record.world())
                .replace("{x}", String.valueOf(record.x()))
                .replace("{y}", String.valueOf(record.y()))
                .replace("{z}", String.valueOf(record.z()))
                .replace("{server}", record.serverId() != null ? record.serverId() : "")
                .replace("{claimer}", claimer)
                .replace("{handler}", handler)
                .replace("{staff}", staffDisplay);
    }

    private ItemStack createFilterButton(Material material, String nameTemplate, int count, MainConfigManager cfg,
            String action, boolean active) {
        String name = nameTemplate.replace("{count}", String.valueOf(count));
        List<String> lore = cfg.getGuiReportsFilterLore().stream()
                .map(line -> line.replace("{count}", String.valueOf(count)))
                .toList();
        return createActionItem(material, name, lore, action, active);
    }

    private ItemStack createActionItem(Material material, String name, List<String> lore, String action,
            boolean glow) {
        Material safeMat = (material == null || material == Material.AIR) ? Material.BARRIER : material;
        ItemStack item = new ItemStack(safeMat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(MessageUtils.legacyToComponentNoItalic(name != null ? name : " "));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(lore.stream()
                        .map(MessageUtils::getColoredMessage)
                        .map(MessageUtils::legacyToComponentNoItalic)
                        .collect(Collectors.toList()));
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            if (glow) {
                meta.setEnchantmentGlintOverride(true);
            }
            if (action != null) {
                meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack createPlayerSkull(UUID playerUuid, String playerName, String displayName, List<String> lore,
            String action, String reportId) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta != null) {
            OfflinePlayer offlinePlayer = playerUuid != null
                    ? Bukkit.getOfflinePlayer(playerUuid)
                    : Bukkit.getOfflinePlayer(playerName != null ? playerName : "MHF_Steve");
            meta.setOwningPlayer(offlinePlayer);
            meta.displayName(MessageUtils.legacyToComponentNoItalic(displayName));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(lore.stream()
                        .map(MessageUtils::getColoredMessage)
                        .map(MessageUtils::legacyToComponentNoItalic)
                        .collect(Collectors.toList()));
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            if (action != null) {
                meta.getPersistentDataContainer().set(actionKey, PersistentDataType.STRING, action);
            }
            if (reportId != null) {
                meta.getPersistentDataContainer().set(reportIdKey, PersistentDataType.STRING, reportId);
            }
            head.setItemMeta(meta);
        }
        return head;
    }

    private void fillBorder(Inventory gui, MainConfigManager cfg) {
        ItemStack border = createActionItem(cfg.getBorderMaterial(), " ", Collections.emptyList(), "border", false);
        int size = gui.getSize();
        for (int i = 0; i < 9; i++) {
            gui.setItem(i, border);
        }
        for (int i = size - 9; i < size; i++) {
            gui.setItem(i, border);
        }
        for (int i = 9; i < size - 9; i += 9) {
            gui.setItem(i, border);
            gui.setItem(i + 8, border);
        }
    }

    private List<Integer> getBorderContentSlots(int size) {
        List<Integer> slots = new ArrayList<>();
        for (int slot = 9; slot < size - 9; slot++) {
            int col = slot % 9;
            if (col == 0 || col == 8) {
                continue;
            }
            slots.add(slot);
        }
        return slots;
    }

    private String formatStatus(ReportStatus status, MainConfigManager cfg) {
        return switch (status) {
            case OPEN -> cfg.getGuiReportsStatusOpen();
            case CLAIMED -> cfg.getGuiReportsStatusClaimed();
            case RESOLVED -> cfg.getGuiReportsStatusResolved();
            case REJECTED -> cfg.getGuiReportsStatusRejected();
        };
    }

    private String getFilterLabel(ReportFilter filter, MainConfigManager cfg) {
        return switch (filter) {
            case OPEN -> cfg.getGuiReportsFilterOpenLabel();
            case CLAIMED -> cfg.getGuiReportsFilterClaimedLabel();
            case MINE -> cfg.getGuiReportsFilterMineLabel();
            case CLOSED -> cfg.getGuiReportsFilterClosedLabel();
            case ALL -> cfg.getGuiReportsFilterAllLabel();
        };
    }

    private Player resolveOnlinePlayer(UUID uuid, String name) {
        if (uuid != null) {
            Player byUuid = Bukkit.getPlayer(uuid);
            if (byUuid != null && byUuid.isOnline()) {
                return byUuid;
            }
        }
        if (name != null && !name.isBlank()) {
            Player byName = Bukkit.getPlayerExact(name);
            if (byName != null && byName.isOnline()) {
                return byName;
            }
        }
        return null;
    }

    static List<String> wrapText(String text, int maxLineLength) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String trimmed = text.trim();
        if (trimmed.length() <= maxLineLength) {
            return List.of(trimmed);
        }
        List<String> lines = new ArrayList<>();
        String[] words = trimmed.split("\\s+");
        StringBuilder current = new StringBuilder();
        for (String word : words) {
            if (current.isEmpty()) {
                current.append(word);
            } else if (current.length() + 1 + word.length() <= maxLineLength) {
                current.append(' ').append(word);
            } else {
                lines.add(current.toString());
                current.setLength(0);
                current.append(word);
            }
        }
        if (!current.isEmpty()) {
            lines.add(current.toString());
        }
        return lines;
    }

    private static String extractLastColorPrefix(String text) {
        if (text == null || text.isEmpty()) {
            return "&#E0E0E0";
        }
        int lastHex = text.lastIndexOf("&#");
        int lastLegacy = text.lastIndexOf('&');
        if (lastHex >= 0 && lastHex + 8 <= text.length() && lastHex >= lastLegacy - 1) {
            return text.substring(lastHex, lastHex + 8);
        }
        if (lastLegacy >= 0 && lastLegacy + 2 <= text.length()) {
            return text.substring(lastLegacy, lastLegacy + 2);
        }
        return "&#E0E0E0";
    }

    static String formatRelativeAge(long createdAtEpochMillis, MainConfigManager cfg) {
        long diffSeconds = Math.max(0L, (System.currentTimeMillis() - createdAtEpochMillis) / 1000L);
        if (diffSeconds < 60L) {
            return "<1m";
        }
        long minutes = diffSeconds / 60L;
        if (minutes < 60L) {
            return minutes + "m";
        }
        long hours = minutes / 60L;
        long remMinutes = minutes % 60L;
        if (hours < 24L) {
            return remMinutes > 0 ? hours + "h " + remMinutes + "m" : hours + "h";
        }
        long days = hours / 24L;
        long remHours = hours % 24L;
        return remHours > 0 ? days + "d " + remHours + "h" : days + "d";
    }
}

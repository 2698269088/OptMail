package top.mcocet.optMail.manager;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.gui.MailGui;
import top.mcocet.optMail.model.Mail;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 写信会话状态机（各会话由所属玩家所在区域线程串行驱动，会话表支持多区域并发访问）：
 * AWAITING_RECIPIENT（聊天输入收件人）
 *   -> AWAITING_GUI（GUI 放置附件并点击确认）
 *   -> AWAITING_CONTENT（聊天输入正文并发送）。
 */
public class ComposeManager {

    public enum Stage {
        AWAITING_RECIPIENT,
        AWAITING_GUI,
        AWAITING_CONTENT
    }

    public static class Session {
        private final UUID playerUuid;
        private volatile Stage stage;
        private volatile UUID recipientUuid;
        private volatile String recipientName;
        private final boolean adminMode;
        private final List<ItemStack> confirmedItems = new ArrayList<>();
        private volatile Inventory gui;

        public Session(UUID playerUuid, Stage stage, boolean adminMode) {
            this.playerUuid = playerUuid;
            this.stage = stage;
            this.adminMode = adminMode;
        }

        public UUID getPlayerUuid() {
            return playerUuid;
        }

        public Stage getStage() {
            return stage;
        }

        public UUID getRecipientUuid() {
            return recipientUuid;
        }

        public String getRecipientName() {
            return recipientName;
        }

        public boolean isAdminMode() {
            return adminMode;
        }

        public Inventory getGui() {
            return gui;
        }
    }

    private final OptMail plugin;
    private final MailManager mailManager;
    private final MailGui mailGui;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public ComposeManager(OptMail plugin, MailManager mailManager, MailGui mailGui) {
        this.plugin = plugin;
        this.mailManager = mailManager;
        this.mailGui = mailGui;
    }

    public boolean hasSession(UUID uuid) {
        return sessions.containsKey(uuid);
    }

    public Session getSession(UUID uuid) {
        return sessions.get(uuid);
    }

    public boolean hasChatSession(UUID uuid) {
        Session session = sessions.get(uuid);
        return session != null
                && (session.stage == Stage.AWAITING_RECIPIENT || session.stage == Stage.AWAITING_CONTENT);
    }

    /**
     * 发起写信。targetName 为空时进入聊天输入收件人阶段，否则直接打开附件放置界面。
     */
    public boolean startCompose(Player player, String targetName, boolean adminMode) {
        if (!mailManager.isReady()) {
            plugin.getMessages().send(player, "not-ready");
            return false;
        }
        if (!adminMode && !player.hasPermission("optmail.send")) {
            plugin.getMessages().send(player, "no-permission");
            return false;
        }
        if (!player.hasPermission("optmail.send.attach")) {
            plugin.getMessages().send(player, "compose-no-attach-permission");
            return false;
        }
        if (!adminMode) {
            long cooldown = mailManager.getCooldownRemaining(player);
            if (cooldown > 0) {
                plugin.getMessages().send(player, "send-cooldown", "%seconds%", String.valueOf(cooldown));
                return false;
            }
        }

        MailManager.PlayerRef ref = null;
        if (targetName != null && !targetName.isEmpty()) {
            ref = mailManager.resolvePlayer(targetName);
            if (ref == null) {
                plugin.getMessages().send(player, "receiver-not-found", "%player%", targetName);
                return false;
            }
        }

        // 清理旧会话（若有未发物品先退还给玩家）
        cancelSession(player, false);
        // 关闭当前界面（此时 sessions 中已无该玩家记录，close 事件不会误退款）
        player.closeInventory();

        Session session = new Session(player.getUniqueId(),
                ref == null ? Stage.AWAITING_RECIPIENT : Stage.AWAITING_GUI, adminMode);
        if (ref != null) {
            session.recipientUuid = ref.uuid();
            session.recipientName = ref.name();
        }
        sessions.put(player.getUniqueId(), session);

        if (ref == null) {
            plugin.getMessages().send(player, "compose-ask-recipient");
        } else {
            openComposeGui(player, session);
        }
        return true;
    }

    private void openComposeGui(Player player, Session session) {
        Inventory inv = mailGui.buildComposeInventory();
        session.gui = inv;
        session.stage = Stage.AWAITING_GUI;
        player.openInventory(inv);
        plugin.getMessages().send(player, "compose-gui-opened");
    }

    /**
     * 处理玩家在聊天框中输入的内容（已切换到玩家所属区域线程调用）。
     */
    public void handleChatInput(Player player, String message) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        String input = message == null ? "" : message.trim();
        if (isCancelKeyword(input)) {
            cancelSession(player, true);
            return;
        }

        if (session.stage == Stage.AWAITING_RECIPIENT) {
            MailManager.PlayerRef ref = mailManager.resolvePlayer(input);
            if (ref == null) {
                plugin.getMessages().send(player, "receiver-not-found", "%player%", input);
                return;
            }
            session.recipientUuid = ref.uuid();
            session.recipientName = ref.name();
            openComposeGui(player, session);
            return;
        }

        if (session.stage == Stage.AWAITING_CONTENT) {
            if (input.isEmpty()) {
                plugin.getMessages().send(player, "compose-empty-content");
                return;
            }
            int maxLen = mailManager.getMaxContentLength();
            if (input.length() > maxLen) {
                plugin.getMessages().send(player, "compose-content-too-long",
                        "%max%", String.valueOf(maxLen), "%length%", String.valueOf(input.length()));
                return;
            }
            if (!session.adminMode) {
                long cooldown = mailManager.getCooldownRemaining(player);
                if (cooldown > 0) {
                    plugin.getMessages().send(player, "send-cooldown", "%seconds%", String.valueOf(cooldown));
                    return;
                }
            }

            UUID senderUuid = session.adminMode ? null : player.getUniqueId();
            String senderName = session.adminMode ? mailManager.getSystemSenderName() : player.getName();

            Mail sent = mailManager.deliverMail(senderUuid, senderName, session.recipientUuid,
                    input, session.confirmedItems, session.adminMode);

            String receiverName = session.recipientName != null ? session.recipientName : "玩家";
            List<ItemStack> toRefund = new ArrayList<>(session.confirmedItems);
            session.confirmedItems.clear();
            session.gui = null;
            sessions.remove(player.getUniqueId());

            if (sent == null) {
                // 对方邮箱已满：退还全部附件，避免物品丢失
                MailManager.giveBackOrDrop(player, toRefund);
                plugin.getMessages().send(player, "send-fail-inbox-full",
                        "%player%", receiverName, "%max%", String.valueOf(mailManager.getMaxMailsPerPlayer()));
                plugin.getMessages().send(player, "compose-cancelled");
                return;
            }

            if (!session.adminMode) {
                mailManager.markPlayerSent(player);
                plugin.getMessages().send(player, "send-success", "%player%", receiverName);
            } else {
                plugin.getMessages().send(player, "admin-send-success",
                        "%player%", receiverName, "%id%", String.valueOf(sent.getId()));
            }
        }
    }

    /**
     * 点击写信 GUI 右下角确认按钮（槽位 26）。
     */
    public void handleConfirmClick(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.stage != Stage.AWAITING_GUI) {
            return;
        }
        List<ItemStack> extracted = session.gui != null
                ? mailGui.extractComposeItems(session.gui) : new ArrayList<>();
        session.confirmedItems.addAll(extracted);

        // 先切换状态并断开 GUI 引用，随后 closeInventory 触发的关闭事件不会再执行退款
        session.stage = Stage.AWAITING_CONTENT;
        session.gui = null;

        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && cursor.getAmount() > 0) {
            player.setItemOnCursor(null);
            MailManager.giveBackOrDrop(player, List.of(cursor));
        }
        player.closeInventory();
        plugin.getMessages().send(player, "compose-ask-content");
    }

    /**
     * 点击写信 GUI 左下角取消按钮（槽位 18），仅关闭界面，退款统一交给关闭事件处理。
     */
    public void handleCancelClick(Player player) {
        player.closeInventory();
    }

    /**
     * 处理写信 GUI 关闭事件：只有仍处于 AWAITING_GUI 阶段且关闭的是当前 GUI 时才退款并结束会话。
     */
    public void handleGuiClose(Player player, Inventory closedInv) {
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.gui != closedInv) {
            return;
        }
        session.gui = null;
        if (session.stage == Stage.AWAITING_GUI) {
            sessions.remove(player.getUniqueId());
            List<ItemStack> refund = new ArrayList<>(mailGui.extractComposeItems(closedInv));
            refund.addAll(session.confirmedItems);
            session.confirmedItems.clear();
            if (!refund.isEmpty()) {
                MailManager.giveBackOrDrop(player, refund);
            }
            if (player.isOnline()) {
                plugin.getMessages().send(player, "compose-cancelled");
            }
        }
    }

    public boolean cancelSession(Player player, boolean notify) {
        Session session = sessions.remove(player.getUniqueId());
        if (session == null) {
            return false;
        }
        List<ItemStack> refund = new ArrayList<>(session.confirmedItems);
        session.confirmedItems.clear();
        if (session.gui != null) {
            refund.addAll(mailGui.extractComposeItems(session.gui));
            session.gui = null;
        }
        if (player.isOnline()) {
            player.closeInventory();
        }
        if (!refund.isEmpty()) {
            MailManager.giveBackOrDrop(player, refund);
        }
        if (notify) {
            plugin.getMessages().send(player, "compose-cancelled");
        }
        return true;
    }

    public void handleQuit(Player player) {
        Session session = sessions.remove(player.getUniqueId());
        if (session == null) {
            return;
        }
        List<ItemStack> items = drainSessionItems(session);
        returnDraftItems(player.getUniqueId(), items);
    }

    public void shutdownCleanup() {
        List<Session> all = new ArrayList<>(sessions.values());
        sessions.clear();
        for (Session session : all) {
            // Folia 关服时当前线程并非各玩家所属区域线程，不能 closeInventory 或直接掉落物品，
            // 统一以系统邮件强制退还附件，随后由 MailManager.shutdown() 同步写入磁盘。
            List<ItemStack> items = drainSessionItems(session);
            returnDraftItems(session.playerUuid, items);
        }
    }

    private List<ItemStack> drainSessionItems(Session session) {
        List<ItemStack> items = new ArrayList<>();
        synchronized (session.confirmedItems) {
            items.addAll(session.confirmedItems);
            session.confirmedItems.clear();
        }
        Inventory gui = session.gui;
        session.gui = null;
        if (gui != null) {
            items.addAll(mailGui.extractComposeItems(gui));
        }
        return items;
    }

    /**
     * 将未发出的草稿附件以系统邮件形式强制退回玩家邮箱（允许突破邮箱上限，确保零物品丢失）。
     */
    private void returnDraftItems(UUID playerUuid, List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        mailManager.deliverMail(null, mailManager.getSystemSenderName(), playerUuid,
                "你有一封未完成的写信已退回，其中附带的物品已随本邮件退还给你。", items, true, true);
    }

    private boolean isCancelKeyword(String input) {
        return input.equals("取消") || input.equalsIgnoreCase("cancel")
                || input.equalsIgnoreCase("quit") || input.equalsIgnoreCase("exit");
    }
}

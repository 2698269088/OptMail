package top.mcocet.optMail.gui;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.manager.ComposeManager;
import top.mcocet.optMail.manager.MailManager;
import top.mcocet.optMail.model.Mail;

public class GuiHandler {

    private final OptMail plugin;
    private final MailManager mailManager;
    private final MailGui mailGui;
    private final ComposeManager composeManager;

    public GuiHandler(OptMail plugin, MailManager mailManager, MailGui mailGui, ComposeManager composeManager) {
        this.plugin = plugin;
        this.mailManager = mailManager;
        this.mailGui = mailGui;
        this.composeManager = composeManager;
    }

    public void handleClick(Player player, GuiHolder holder, int rawSlot, ClickType clickType) {
        if (rawSlot < 0) {
            return;
        }
        if (holder.getType() == GuiHolder.Type.INBOX) {
            handleInboxClick(player, holder, rawSlot, clickType);
        } else if (holder.getType() == GuiHolder.Type.DETAIL) {
            handleDetailClick(player, holder, rawSlot, clickType);
        }
    }

    private void handleInboxClick(Player player, GuiHolder holder, int rawSlot, ClickType clickType) {
        if (rawSlot < MailGui.PAGE_SIZE) {
            if (rawSlot >= holder.getPageMailIds().size()) {
                return;
            }
            long mailId = holder.getPageMailIds().get(rawSlot);
            Mail mail = mailManager.getMail(holder.getOwnerUuid(), mailId);
            if (mail == null) {
                reopenInbox(player, holder);
                return;
            }

            if (clickType.isShiftClick() && clickType.isLeftClick()) {
                handleDelete(player, holder, mailId);
            } else if (clickType.isRightClick()) {
                if (holder.isAdminView()) {
                    plugin.getMessages().send(player, "admin-cannot-claim");
                } else {
                    MailManager.ClaimResult result = mailManager.claimMail(player, mailId);
                    sendClaimResult(player, result, mailId);
                    reopenInbox(player, holder);
                }
            } else {
                if (!holder.isAdminView()) {
                    mailManager.markRead(holder.getOwnerUuid(), mailId);
                }
                mailGui.openDetail(player, mail, holder.getOwnerUuid(), holder.getOwnerName(),
                        holder.isAdminView(), holder.getPage());
            }
            return;
        }

        switch (rawSlot) {
            case 45 -> mailGui.openInbox(player, holder.getOwnerUuid(), holder.getOwnerName(),
                    holder.isAdminView(), holder.getPage() - 1);
            case 53 -> mailGui.openInbox(player, holder.getOwnerUuid(), holder.getOwnerName(),
                    holder.isAdminView(), holder.getPage() + 1);
            case 48 -> {
                if (!holder.isAdminView()) {
                    composeManager.startCompose(player, null, false);
                }
            }
            case 50 -> {
                if (!holder.isAdminView()) {
                    int count = mailManager.claimAll(player);
                    if (count > 0) {
                        plugin.getMessages().send(player, "claim-all-success", "%count%", String.valueOf(count));
                    } else {
                        plugin.getMessages().send(player, "claim-all-none");
                    }
                    reopenInbox(player, holder);
                }
            }
            default -> {
                // 底部玻璃板等装饰格子忽略
            }
        }
    }

    private void handleDetailClick(Player player, GuiHolder holder, int rawSlot, ClickType clickType) {
        long mailId = holder.getMailId();
        switch (rawSlot) {
            case 28 -> reopenInbox(player, holder);
            case 30 -> {
                Mail mail = mailManager.getMail(holder.getOwnerUuid(), mailId);
                if (mail == null) {
                    plugin.getMessages().send(player, "mail-not-found", "%id%", String.valueOf(mailId));
                    reopenInbox(player, holder);
                    return;
                }
                if (mail.getSenderUuid() == null) {
                    plugin.getMessages().send(player, "cannot-reply-system");
                    return;
                }
                OfflinePlayer offline = Bukkit.getOfflinePlayer(mail.getSenderUuid());
                String targetName = offline.getName() != null ? offline.getName() : mail.getSenderName();
                composeManager.startCompose(player, targetName, false);
            }
            case 32 -> {
                if (holder.isAdminView()) {
                    plugin.getMessages().send(player, "admin-cannot-claim");
                    return;
                }
                MailManager.ClaimResult result = mailManager.claimMail(player, mailId);
                sendClaimResult(player, result, mailId);
                reopenDetail(player, holder);
            }
            case 34 -> handleDelete(player, holder, mailId);
            default -> {
                // 其余装饰格忽略
            }
        }
    }

    private void handleDelete(Player player, GuiHolder holder, long mailId) {
        MailManager.DeleteResult result = mailManager.deleteMail(holder.getOwnerUuid(), mailId, holder.isAdminView());
        switch (result) {
            case SUCCESS -> {
                plugin.getMessages().send(player, "delete-success", "%id%", String.valueOf(mailId));
                reopenInbox(player, holder);
            }
            case HAS_ATTACHMENTS -> {
                plugin.getMessages().send(player, "delete-has-attachments");
                reopenDetail(player, holder);
            }
            case NOT_FOUND -> {
                plugin.getMessages().send(player, "mail-not-found", "%id%", String.valueOf(mailId));
                reopenInbox(player, holder);
            }
        }
    }

    public void sendClaimResult(Player player, MailManager.ClaimResult result, long mailId) {
        switch (result) {
            case SUCCESS -> plugin.getMessages().send(player, "claim-success", "%id%", String.valueOf(mailId));
            case NOT_FOUND -> plugin.getMessages().send(player, "mail-not-found", "%id%", String.valueOf(mailId));
            case NO_ATTACHMENTS -> plugin.getMessages().send(player, "claim-none");
            case INVENTORY_FULL -> plugin.getMessages().send(player, "claim-inventory-full");
        }
    }

    private void reopenInbox(Player player, GuiHolder holder) {
        mailGui.openInbox(player, holder.getOwnerUuid(), holder.getOwnerName(), holder.isAdminView(), holder.getPage());
    }

    private void reopenDetail(Player player, GuiHolder holder) {
        Mail mail = mailManager.getMail(holder.getOwnerUuid(), holder.getMailId());
        if (mail == null) {
            reopenInbox(player, holder);
            return;
        }
        mailGui.openDetail(player, mail, holder.getOwnerUuid(), holder.getOwnerName(),
                holder.isAdminView(), holder.getPage());
    }
}

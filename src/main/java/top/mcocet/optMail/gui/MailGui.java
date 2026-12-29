package top.mcocet.optMail.gui;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.manager.MailManager;
import top.mcocet.optMail.model.Mail;
import top.mcocet.optMail.util.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public class MailGui {

    public static final int PAGE_SIZE = 45;

    private final OptMail plugin;
    private final MailManager mailManager;

    public MailGui(OptMail plugin, MailManager mailManager) {
        this.plugin = plugin;
        this.mailManager = mailManager;
    }

    public void openInbox(PlayerHolderContext context, int page) {
        openInbox(context.viewer(), context.ownerUuid(), context.ownerName(), context.adminView(), page);
    }

    public void openInbox(org.bukkit.entity.Player viewer, UUID ownerUuid, String ownerName, boolean adminView, int page) {
        List<Mail> all = mailManager.getMails(ownerUuid);
        int pages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int currentPage = Math.min(Math.max(1, page), pages);

        String titleTemplate = plugin.getConfig().getString(
                adminView ? "gui.admin-inbox-title" : "gui.inbox-title", "&8我的邮箱 (%page%/%pages%)");
        String title = Text.color(titleTemplate
                .replace("%page%", String.valueOf(currentPage))
                .replace("%pages%", String.valueOf(pages))
                .replace("%player%", ownerName != null ? ownerName : ""));

        GuiHolder holder = new GuiHolder(GuiHolder.Type.INBOX);
        holder.setOwnerUuid(ownerUuid);
        holder.setOwnerName(ownerName);
        holder.setAdminView(adminView);
        holder.setPage(currentPage);

        Inventory inv = Bukkit.createInventory(holder, 54, title);
        holder.setInventory(inv);

        int from = (currentPage - 1) * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, all.size());
        List<Long> pageIds = new ArrayList<>();
        for (int i = from; i < to; i++) {
            Mail mail = all.get(i);
            inv.setItem(i - from, buildMailIcon(mail));
            pageIds.add(mail.getId());
        }
        holder.setPageMailIds(pageIds);

        ItemStack filler = glass(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 45; i < 54; i++) {
            inv.setItem(i, filler);
        }

        inv.setItem(45, item(Material.ARROW, "&e上一页",
                "&7当前第 &f" + currentPage + "&7/&f" + pages + " &7页",
                currentPage > 1 ? "&e点击前往上一页" : "&7已经是第一页了"));

        if (!adminView) {
            inv.setItem(48, item(Material.WRITABLE_BOOK, "&a写新邮件",
                    "&7点击后在聊天框输入收件人名字",
                    "&7可自由放入物品作为附件一起邮寄"));
        }

        int unread = mailManager.getUnreadCount(ownerUuid);
        int unclaimed = mailManager.getUnclaimedCount(ownerUuid);
        inv.setItem(49, item(Material.CHEST, "&6邮箱统计",
                "&7邮件总数: &f" + all.size(),
                "&7未读邮件: &e" + unread,
                "&7待领附件: &a" + unclaimed));

        if (!adminView) {
            inv.setItem(50, item(Material.HOPPER, "&a一键领取全部附件",
                    "&7自动领取邮箱内所有可领取的物品",
                    "&7背包放不下的邮件会保留附件"));
        }

        inv.setItem(53, item(Material.ARROW, "&e下一页",
                "&7当前第 &f" + currentPage + "&7/&f" + pages + " &7页",
                currentPage < pages ? "&e点击前往下一页" : "&7已经是最后一页了"));

        clearCursor(viewer);
        viewer.openInventory(inv);
    }

    public void openDetail(org.bukkit.entity.Player viewer, Mail mail, UUID ownerUuid, String ownerName,
                           boolean adminView, int returnPage) {
        String title = Text.color(plugin.getConfig().getString("gui.detail-title", "&8邮件详情 #%id%")
                .replace("%id%", String.valueOf(mail.getId())));

        GuiHolder holder = new GuiHolder(GuiHolder.Type.DETAIL);
        holder.setOwnerUuid(ownerUuid);
        holder.setOwnerName(ownerName);
        holder.setAdminView(adminView);
        holder.setPage(returnPage);
        holder.setMailId(mail.getId());

        Inventory inv = Bukkit.createInventory(holder, 36, title);
        holder.setInventory(inv);

        ItemStack filler = glass(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < 36; i++) {
            inv.setItem(i, filler);
        }

        String readStatus = mail.isRead() ? "&7已读" : "&e未读";
        String attachStatus;
        if (mail.getAttachments().isEmpty()) {
            attachStatus = "&7无附件";
        } else if (mail.isAttachmentsClaimed()) {
            attachStatus = "&7已领取";
        } else {
            attachStatus = "&a待领取";
        }

        inv.setItem(4, item(Material.NAME_TAG, "&6邮件 #" + mail.getId(),
                "&7发件人: &f" + mail.getSenderName(),
                "&7发送时间: &f" + Text.formatTime(mail.getSentAt()),
                "&7阅读状态: " + readStatus,
                "&7附件状态: " + attachStatus));

        List<String> contentLines = Text.wrapContent(mail.getContent(), 46, 22);
        List<String> lore = new ArrayList<>();
        lore.add("");
        lore.addAll(contentLines);
        inv.setItem(13, item(Material.WRITABLE_BOOK, "&e邮件正文", lore));

        List<ItemStack> attachments = mail.getAttachments();
        for (int i = 0; i < Math.min(attachments.size(), 9); i++) {
            ItemStack show = attachments.get(i).clone();
            ItemMeta meta = show.getItemMeta();
            if (meta != null) {
                List<String> itemLore = meta.getLore() != null ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                itemLore.add("");
                itemLore.add(mail.isAttachmentsClaimed() ? Text.color("&7附件已领取") : Text.color("&a附件待领取"));
                meta.setLore(itemLore);
                show.setItemMeta(meta);
            }
            inv.setItem(19 + i, show);
        }

        inv.setItem(28, item(Material.ARROW, "&e返回收件箱", "&7点击返回邮箱列表"));

        if (mail.getSenderUuid() != null) {
            inv.setItem(30, item(Material.FEATHER, "&b回复发件人",
                    "&7给 &f" + mail.getSenderName() + " &7写一封回信",
                    "&e点击开始写信（可附物品）"));
        }

        if (!adminView && mail.hasUnclaimedAttachments()) {
            inv.setItem(32, item(Material.EMERALD, "&a领取附件",
                    "&7将本邮件的所有附件领取到你的背包"));
        }

        inv.setItem(34, item(Material.RED_WOOL, "&c删除邮件",
                mail.hasUnclaimedAttachments() && !adminView
                        ? "&c含未领取附件，需先领取后才能删除"
                        : "&7点击删除这封邮件"));

        clearCursor(viewer);
        viewer.openInventory(inv);
    }

    public Inventory buildComposeInventory() {
        String title = Text.color(plugin.getConfig().getString("gui.compose-title", "&8写信 - 物品放入第一排"));
        GuiHolder holder = new GuiHolder(GuiHolder.Type.COMPOSE);
        Inventory inv = Bukkit.createInventory(holder, 27, title);
        holder.setInventory(inv);

        int slots = getComposeSlots();
        ItemStack filler = glass(Material.GRAY_STAINED_GLASS_PANE);
        for (int i = 0; i < 27; i++) {
            inv.setItem(i, filler);
        }
        // 第一排中允许放置的附件格留空，其余全部填玻璃板防止物品进入非附件区
        for (int i = 0; i < slots; i++) {
            inv.setItem(i, null);
        }

        inv.setItem(18, item(Material.BARRIER, "&c取消写信",
                "&7点击关闭界面并退还所有已放入的物品"));
        inv.setItem(22, item(Material.PAPER, "&e写信说明",
                "&7第一排前 &f" + slots + " &7格为附件区",
                "&7把想要邮寄的物品放进附件区",
                "&7然后点击右下角的 &a确认按钮",
                "",
                "&e接下来在聊天框输入邮件正文",
                "&7正文支持输入 \\n 进行换行"));
        inv.setItem(26, item(Material.EMERALD, "&a确认附件，下一步",
                "&7确认第一排物品后点击此按钮",
                "&7随后在聊天框输入邮件正文"));

        return inv;
    }

    public int getComposeSlots() {
        return Math.min(9, Math.max(1, plugin.getConfig().getInt("gui.compose-slots", 9)));
    }

    public List<ItemStack> extractComposeItems(Inventory inv) {
        List<ItemStack> result = new ArrayList<>();
        int slots = getComposeSlots();
        for (int i = 0; i < slots; i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getAmount() > 0) {
                result.add(item.clone());
                inv.setItem(i, null);
            }
        }
        return result;
    }

    private ItemStack buildMailIcon(Mail mail) {
        Material material;
        String name;
        if (mail.hasUnclaimedAttachments()) {
            material = Material.CHEST;
            name = "&e&l#" + mail.getId() + " &f来自: " + mail.getSenderName();
        } else if (!mail.isRead()) {
            material = Material.PAPER;
            name = "&b&l新邮件 &e#" + mail.getId() + " &f" + mail.getSenderName();
        } else {
            material = Material.BOOK;
            name = "&7邮件 #" + mail.getId() + " &f" + mail.getSenderName();
        }

        List<String> lore = new ArrayList<>();
        lore.add("&7时间: &f" + Text.formatTime(mail.getSentAt()));
        lore.add("&7状态: " + (mail.isRead() ? "&7已读" : "&e未读"));
        lore.add("&7预览: &f" + Text.preview(mail.getContent(), 24));
        if (!mail.getAttachments().isEmpty()) {
            lore.add("&7附件: " + (mail.isAttachmentsClaimed()
                    ? "&7已领取 (" + attachmentsCountText(mail) + ")"
                    : "&a待领取 " + mail.getAttachments().size() + " 组物品"));
        }
        lore.add("");
        lore.add("&e左键 &7- 阅读详情");
        if (!mail.getAttachments().isEmpty() && !mail.isAttachmentsClaimed()) {
            lore.add("&a右键 &7- 快捷领取附件");
        }
        lore.add("&cShift+左键 &7- 删除邮件");

        ItemStack icon = item(material, name, lore);
        if (!mail.isRead()) {
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.addEnchant(Enchantment.LUCK, 1, true);
                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                icon.setItemMeta(meta);
            }
        }
        return icon;
    }

    private String attachmentsCountText(Mail mail) {
        return mail.getAttachments().size() + " 组";
    }

    private ItemStack glass(Material material) {
        return item(material, " ", new String[0]);
    }

    private ItemStack item(Material material, String name, String... lore) {
        return item(material, name, Arrays.asList(lore));
    }

    private ItemStack item(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(Text.color(name));
            if (!lore.isEmpty()) {
                meta.setLore(Text.colorList(lore));
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void clearCursor(org.bukkit.entity.Player player) {
        ItemStack cursor = player.getItemOnCursor();
        if (cursor != null && cursor.getAmount() > 0) {
            player.setItemOnCursor(null);
            MailManager.giveBackOrDrop(player, List.of(cursor));
        }
    }

    public record PlayerHolderContext(org.bukkit.entity.Player viewer, UUID ownerUuid, String ownerName, boolean adminView) {
    }
}

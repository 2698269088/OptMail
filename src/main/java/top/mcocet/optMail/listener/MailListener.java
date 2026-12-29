package top.mcocet.optMail.listener;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.gui.GuiHandler;
import top.mcocet.optMail.gui.GuiHolder;
import top.mcocet.optMail.gui.MailGui;
import top.mcocet.optMail.manager.ComposeManager;
import top.mcocet.optMail.manager.MailManager;
import top.mcocet.optMail.manager.NoteManager;
import top.mcocet.optMail.util.SchedulerUtil;

import java.util.Map;

public class MailListener implements Listener {

    private final OptMail plugin;
    private final MailManager mailManager;
    private final MailGui mailGui;
    private final ComposeManager composeManager;
    private final NoteManager noteManager;
    private final GuiHandler guiHandler;

    public MailListener(OptMail plugin, MailManager mailManager, MailGui mailGui,
                        ComposeManager composeManager, NoteManager noteManager, GuiHandler guiHandler) {
        this.plugin = plugin;
        this.mailManager = mailManager;
        this.mailGui = mailGui;
        this.composeManager = composeManager;
        this.noteManager = noteManager;
        this.guiHandler = guiHandler;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        mailManager.recordPlayerJoin(event.getPlayer());
        noteManager.onPlayerJoin(event.getPlayer());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        composeManager.handleQuit(event.getPlayer());
        noteManager.onPlayerQuit(event.getPlayer());
        mailManager.recordPlayerQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!composeManager.hasChatSession(player.getUniqueId())) {
            return;
        }
        // 写信输入不广播到公共聊天，保护邮件正文隐私
        event.setCancelled(true);
        String message = PlainTextComponentSerializer.plainText().serialize(event.message());
        // 异步聊天事件切回该玩家所属的区域线程，才能安全操作背包与 GUI
        SchedulerUtil.runEntity(plugin, player, () -> {
            if (player.isOnline()) {
                composeManager.handleChatInput(player, message);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof GuiHolder holder)) {
            return;
        }
        if (!(event.getWhoClicked() instanceof Player player)) {
            event.setCancelled(true);
            return;
        }

        Inventory top = event.getView().getTopInventory();
        Inventory clicked = event.getClickedInventory();
        int rawSlot = event.getRawSlot();
        ClickType clickType = event.getClick();

        if (holder.getType() == GuiHolder.Type.INBOX || holder.getType() == GuiHolder.Type.DETAIL) {
            event.setCancelled(true);
            if (clicked != null && clicked.equals(top)) {
                guiHandler.handleClick(player, holder, rawSlot, clickType);
            }
            return;
        }

        // COMPOSE 写信界面防刷物品规则
        ComposeManager.Session session = composeManager.getSession(player.getUniqueId());
        if (session == null || session.getStage() != ComposeManager.Stage.AWAITING_GUI
                || session.getGui() != top) {
            event.setCancelled(true);
            return;
        }

        // 禁止创造模式直接拿取、双击收集、数字键交换与副手交换，杜绝任何绕过槽位校验的途径
        if (clickType == ClickType.CREATIVE || clickType == ClickType.DOUBLE_CLICK
                || clickType == ClickType.NUMBER_KEY || clickType == ClickType.SWAP_OFFHAND) {
            event.setCancelled(true);
            return;
        }

        int composeSlots = mailGui.getComposeSlots();

        if (clicked == null) {
            // 禁止点击窗口外丢弃光标物品
            event.setCancelled(true);
            return;
        }

        if (clicked.equals(top)) {
            if (rawSlot == 18) {
                event.setCancelled(true);
                composeManager.handleCancelClick(player);
                return;
            }
            if (rawSlot == 26) {
                event.setCancelled(true);
                composeManager.handleConfirmClick(player);
                return;
            }
            if (rawSlot >= 0 && rawSlot < composeSlots) {
                // 附件区：只允许左键/右键放置与拿取，或 Shift 移回自己的背包
                boolean allowed = clickType == ClickType.LEFT || clickType == ClickType.RIGHT
                        || clickType == ClickType.SHIFT_LEFT || clickType == ClickType.SHIFT_RIGHT;
                event.setCancelled(!allowed);
                return;
            }
            // 非附件区（玻璃板与说明格）一律禁止操作
            event.setCancelled(true);
            return;
        }

        // 底部玩家背包区域
        if (clickType == ClickType.SHIFT_LEFT || clickType == ClickType.SHIFT_RIGHT) {
            event.setCancelled(true);
            ItemStack current = event.getCurrentItem();
            if (current == null || current.getAmount() <= 0) {
                return;
            }
            // 手动移入顶部：由于非附件格均被玻璃板填满，top.addItem 只会进入附件区 0..composeSlots-1
            ItemStack toMove = current.clone();
            Map<Integer, ItemStack> leftover = top.addItem(toMove);
            int leftAmount = 0;
            for (ItemStack item : leftover.values()) {
                leftAmount += item.getAmount();
            }
            int moved = current.getAmount() - leftAmount;
            if (moved > 0) {
                int remain = current.getAmount() - moved;
                if (remain > 0) {
                    current.setAmount(remain);
                    event.setCurrentItem(current);
                } else {
                    event.setCurrentItem(null);
                }
            }
        }
        // 非 Shift 点击玩家自己的背包格子：默认放行（放入顶部附件区的行为已在上面的分支单独校验）
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof GuiHolder holder)) {
            return;
        }
        if (holder.getType() != GuiHolder.Type.COMPOSE) {
            event.setCancelled(true);
            return;
        }

        Player player = event.getWhoClicked() instanceof Player p ? p : null;
        ComposeManager.Session session = player != null
                ? composeManager.getSession(player.getUniqueId()) : null;
        if (session == null || session.getStage() != ComposeManager.Stage.AWAITING_GUI
                || session.getGui() != event.getView().getTopInventory()) {
            event.setCancelled(true);
            return;
        }

        int composeSlots = mailGui.getComposeSlots();
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < 0 || rawSlot >= composeSlots) {
                event.setCancelled(true);
                return;
            }
        }
        // 所有目标格均落在附件区内才允许默认拖拽分配
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof GuiHolder holder)) {
            return;
        }
        if (holder.getType() == GuiHolder.Type.COMPOSE && event.getPlayer() instanceof Player player) {
            composeManager.handleGuiClose(player, event.getInventory());
        }
    }
}

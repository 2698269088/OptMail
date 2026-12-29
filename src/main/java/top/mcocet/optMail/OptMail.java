package top.mcocet.optMail;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import top.mcocet.optMail.command.OMailCommand;
import top.mcocet.optMail.command.OptMailCommand;
import top.mcocet.optMail.gui.GuiHandler;
import top.mcocet.optMail.gui.MailGui;
import top.mcocet.optMail.listener.MailListener;
import top.mcocet.optMail.manager.ComposeManager;
import top.mcocet.optMail.manager.MailManager;
import top.mcocet.optMail.manager.NoteManager;
import top.mcocet.optMail.util.Messages;
import top.mcocet.optMail.util.SchedulerUtil;

public final class OptMail extends JavaPlugin {

    private Messages messages;
    private MailManager mailManager;
    private MailGui mailGui;
    private ComposeManager composeManager;
    private NoteManager noteManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        saveResourceIfMissing("messages.yml");

        this.messages = new Messages(this);
        this.mailManager = new MailManager(this);
        this.mailGui = new MailGui(this, mailManager);
        this.composeManager = new ComposeManager(this, mailManager, mailGui);
        this.noteManager = new NoteManager(this, mailManager);
        GuiHandler guiHandler = new GuiHandler(this, mailManager, mailGui, composeManager);

        Bukkit.getPluginManager().registerEvents(
                new MailListener(this, mailManager, mailGui, composeManager, noteManager, guiHandler), this);

        OMailCommand oMailCommand = new OMailCommand(this, mailManager, mailGui, composeManager, noteManager);
        PluginCommand omail = getCommand("omail");
        if (omail != null) {
            omail.setExecutor(oMailCommand);
            omail.setTabCompleter(oMailCommand);
        }

        OptMailCommand optMailCommand = new OptMailCommand(this, mailManager, mailGui, composeManager, noteManager);
        PluginCommand optmail = getCommand("optmail");
        if (optmail != null) {
            optmail.setExecutor(optMailCommand);
            optmail.setTabCompleter(optMailCommand);
        }

        mailManager.start();
        // 重启后若玩家早于异步数据加载完成进服，在数据就绪后补触发其未展示留言，避免本次在线漏弹
        mailManager.runWhenReady(() -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                noteManager.triggerDeliveryForOnline(online.getUniqueId());
            }
        });
        getLogger().info("OptMail 已启用（" + (SchedulerUtil.isFolia() ? "Folia 区域化调度模式" : "标准 Paper 调度模式")
                + "），邮件数据目录: " + new java.io.File(getDataFolder(), "data").getPath());
    }

    @Override
    public void onDisable() {
        if (composeManager != null) {
            composeManager.shutdownCleanup();
        }
        if (mailManager != null) {
            mailManager.shutdown();
        }
    }

    public synchronized void reloadPlugin() {
        reloadConfig();
        if (messages != null) {
            messages.reload();
        }
        if (mailManager != null) {
            mailManager.reloadTasks();
        }
    }

    private void saveResourceIfMissing(String name) {
        java.io.File target = new java.io.File(getDataFolder(), name);
        if (!target.exists()) {
            saveResource(name, false);
        }
    }

    public Messages getMessages() {
        return messages;
    }

    public MailManager getMailManager() {
        return mailManager;
    }

    public MailGui getMailGui() {
        return mailGui;
    }

    public ComposeManager getComposeManager() {
        return composeManager;
    }

    public NoteManager getNoteManager() {
        return noteManager;
    }
}

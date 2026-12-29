package top.mcocet.optMail.manager;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.model.NoteMessage;
import top.mcocet.optMail.util.Messages;
import top.mcocet.optMail.util.SchedulerUtil;
import top.mcocet.optMail.util.Text;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 消息留言管理器：
 * - 支持聊天留言（默认上限 50 字）与屏幕留言（默认上限 10 字）
 * - 默认每个玩家最多保存 5 条未展示留言，上线后每条间隔 5 秒逐条展示
 * - 拥有 optmail.admin 权限或管理员命令入口绕过字数、容量、冷却与仅离线限制
 * - 所有调度均通过 SchedulerUtil 绑定玩家所属实体区域线程，兼容 Folia
 */
public class NoteManager {

    private final OptMail plugin;
    private final MailManager mailManager;

    private final Map<UUID, Long> lastSendTime = new ConcurrentHashMap<>();
    private final Set<UUID> displaying = ConcurrentHashMap.newKeySet();

    public NoteManager(OptMail plugin, MailManager mailManager) {
        this.plugin = plugin;
        this.mailManager = mailManager;
    }

    public boolean isEnabled() {
        return plugin.getConfig().getBoolean("note.enabled", true);
    }

    public int getChatMaxLength() {
        return Math.max(1, plugin.getConfig().getInt("note.chat-max-length", 50));
    }

    public int getScreenMaxLength() {
        return Math.max(1, plugin.getConfig().getInt("note.screen-max-length", 10));
    }

    public int getMaxPerPlayer() {
        return Math.max(1, plugin.getConfig().getInt("note.max-per-player", 5));
    }

    public String getSystemSenderName() {
        String configured = plugin.getConfig().getString("note.system-sender-name", "");
        if (configured != null && !configured.isEmpty()) {
            return configured;
        }
        return mailManager.getSystemSenderName();
    }

    public boolean isAdminBypass(CommandSender sender) {
        return sender != null && sender.hasPermission("optmail.admin");
    }

    /**
     * 统一发送留言入口（玩家命令、管理员命令、控制台均可调用）。所有限制检查与落库均在此完成。
     */
    public void sendNote(CommandSender sender, UUID senderUuid, String senderName, NoteMessage.Type type,
                         String targetInput, String rawInput, boolean adminBypass) {
        Messages msg = plugin.getMessages();
        if (!isEnabled()) {
            msg.send(sender, "note-disabled");
            return;
        }
        if (!mailManager.isReady()) {
            msg.send(sender, "not-ready");
            return;
        }

        if (!adminBypass) {
            long cooldownLeft = getCooldownRemaining(senderUuid);
            if (cooldownLeft > 0L) {
                msg.send(sender, "note-send-cooldown", "%seconds%", String.valueOf(cooldownLeft));
                return;
            }
        }

        String content = normalizeContent(rawInput);
        if (content.isEmpty()) {
            msg.send(sender, "note-empty-content");
            return;
        }
        int length = content.codePointCount(0, content.length());
        int maxLength = type == NoteMessage.Type.SCREEN ? getScreenMaxLength() : getChatMaxLength();
        if (!adminBypass && length > maxLength) {
            msg.send(sender, type == NoteMessage.Type.SCREEN ? "note-screen-too-long" : "note-chat-too-long",
                    "%max%", String.valueOf(maxLength), "%length%", String.valueOf(length));
            return;
        }

        MailManager.PlayerRef ref = mailManager.resolvePlayer(targetInput);
        if (ref == null) {
            msg.send(sender, "receiver-not-found", "%player%", targetInput);
            return;
        }

        FileConfiguration config = plugin.getConfig();
        if (!adminBypass) {
            if (senderUuid != null && senderUuid.equals(ref.uuid()) && !config.getBoolean("note.allow-self", false)) {
                msg.send(sender, "note-self");
                return;
            }
            if (config.getBoolean("note.offline-only", true)) {
                Player targetOnline = Bukkit.getPlayer(ref.uuid());
                if (targetOnline != null && targetOnline.isOnline()) {
                    msg.send(sender, "note-target-online", "%player%", ref.name());
                    return;
                }
            }
        }

        MailManager.NoteAddResult result = mailManager.addNote(
                senderUuid, senderName, ref.uuid(), type, content, adminBypass);
        switch (result.status()) {
            case TARGET_FULL -> msg.send(sender, "note-target-full",
                    "%player%", ref.name(), "%max%", String.valueOf(getMaxPerPlayer()));
            case SENDER_LIMIT -> msg.send(sender, "note-sender-limit",
                    "%player%", ref.name(), "%max%", String.valueOf(config.getInt("note.max-per-sender-to-target", 0)));
            case SUCCESS -> {
                if (!adminBypass && senderUuid != null && config.getInt("note.send-cooldown-seconds", 0) > 0) {
                    lastSendTime.put(senderUuid, System.currentTimeMillis());
                }
                msg.send(sender, "note-send-success",
                        "%player%", ref.name(), "%type%", result.note().getTypeLabel());
                // 若目标玩家当前在线（管理员强制留言或关闭了仅离线限制），立即在其区域线程触发逐条展示
                triggerDeliveryForOnline(ref.uuid());
            }
        }
    }

    public long getCooldownRemaining(UUID senderUuid) {
        if (senderUuid == null) {
            return 0L;
        }
        int cooldown = plugin.getConfig().getInt("note.send-cooldown-seconds", 0);
        if (cooldown <= 0) {
            return 0L;
        }
        Long last = lastSendTime.get(senderUuid);
        if (last == null) {
            return 0L;
        }
        long elapsedSeconds = (System.currentTimeMillis() - last) / 1000L;
        return elapsedSeconds >= cooldown ? 0L : (cooldown - elapsedSeconds);
    }

    public void sendNoteList(CommandSender sender, UUID targetUuid, String targetName) {
        List<NoteMessage> notes = mailManager.getNotes(targetUuid);
        Messages msg = plugin.getMessages();
        if (notes.isEmpty()) {
            msg.send(sender, "note-list-empty", "%player%", targetName);
            return;
        }
        msg.send(sender, "note-list-header",
                "%player%", targetName, "%count%", String.valueOf(notes.size()));
        int index = 1;
        for (NoteMessage note : notes) {
            String preview = Text.preview(note.getContent(), 50);
            msg.sendNoPrefix(sender, "note-list-line",
                    "%index%", String.valueOf(index++),
                    "%type%", note.getTypeLabel(),
                    "%sender%", note.getSenderName(),
                    "%preview%", preview,
                    "%time%", Text.formatTime(note.getSentAt()));
        }
        msg.sendNoPrefix(sender, "note-list-footer");
    }

    public int clearNotes(UUID targetUuid) {
        return mailManager.clearNotes(targetUuid);
    }

    /**
     * 玩家上线事件调用（当前已在该玩家所属区域线程）。
     */
    public void onPlayerJoin(Player player) {
        if (!isEnabled()) {
            return;
        }
        startDisplayLoop(player);
    }

    /**
     * 玩家退出事件调用：仅停止后续展示调度，未展示的留言保留在队列中供下次上线继续展示。
     */
    public void onPlayerQuit(Player player) {
        displaying.remove(player.getUniqueId());
    }

    /**
     * 从任意线程调用：若目标在线则切到其所属区域线程启动展示循环。
     */
    public void triggerDeliveryForOnline(UUID uuid) {
        if (!isEnabled() || uuid == null) {
            return;
        }
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline()) {
            SchedulerUtil.runEntity(plugin, online, () -> startDisplayLoop(online));
        }
    }

    /**
     * 必须在玩家所属区域线程调用。保证同一玩家同一时间只有一个展示循环在运行。
     */
    private void startDisplayLoop(Player player) {
        if (!isEnabled() || !mailManager.isReady() || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!displaying.add(uuid)) {
            return;
        }
        long firstDelayTicks = secondsToTicks(plugin.getConfig().getDouble("note.first-delay-seconds", 1.0));
        SchedulerUtil.runEntityDelayed(plugin, player, () -> displayNext(player), firstDelayTicks);
    }

    private void displayNext(Player player) {
        UUID uuid = player.getUniqueId();
        if (!displaying.contains(uuid)) {
            return;
        }
        if (!player.isOnline() || !isEnabled() || !mailManager.isReady()) {
            displaying.remove(uuid);
            return;
        }

        NoteMessage note = mailManager.pollNextNote(uuid);
        if (note == null) {
            displaying.remove(uuid);
            return;
        }
        if (!player.isOnline()) {
            // 展示前玩家已掉线的兜底：放回队首，下次上线继续展示，绝不丢失
            mailManager.requeueNoteFront(uuid, note);
            displaying.remove(uuid);
            return;
        }

        renderAndShow(player, note);

        // 无条件预约下一次间隔展示；若届时队列为空会自动结束循环，中途有新留言也能无缝衔接
        long intervalTicks = secondsToTicks(plugin.getConfig().getDouble("note.interval-seconds", 5.0));
        SchedulerUtil.runEntityDelayed(plugin, player, () -> displayNext(player), intervalTicks);
    }

    private void renderAndShow(Player player, NoteMessage note) {
        FileConfiguration config = plugin.getConfig();
        boolean allowColor = config.getBoolean("note.allow-color-codes", true);
        String content = allowColor ? note.getContent() : note.getContent().replace("&", "＆");
        String sender = note.getSenderName();
        String time = Text.formatTime(note.getSentAt());
        Messages msg = plugin.getMessages();

        if (note.isScreen()) {
            String mode = config.getString("note.screen-mode", "TITLE");
            if (mode != null && mode.equalsIgnoreCase("ACTION_BAR")) {
                String raw = msg.raw("note-screen-actionbar",
                        "%content%", content, "%sender%", sender, "%time%", time);
                player.sendActionBar(Text.component(raw));
            } else {
                String titleRaw = msg.raw("note-screen-title",
                        "%content%", content, "%sender%", sender, "%time%", time);
                String subtitleRaw = msg.raw("note-screen-subtitle",
                        "%content%", content, "%sender%", sender, "%time%", time);
                long fadeInMs = Math.max(0L, config.getLong("note.title-fade-in-ms", 500L));
                long stayMs = Math.max(100L, config.getLong("note.title-stay-ms", 3500L));
                long fadeOutMs = Math.max(0L, config.getLong("note.title-fade-out-ms", 500L));
                Title title = Title.title(
                        Text.component(titleRaw),
                        Text.component(subtitleRaw),
                        Title.Times.times(Duration.ofMillis(fadeInMs), Duration.ofMillis(stayMs), Duration.ofMillis(fadeOutMs))
                );
                player.showTitle(title);
            }
        } else {
            msg.send(player, "note-chat-received",
                    "%content%", content, "%sender%", sender, "%time%", time);
        }

        if (config.getBoolean("note.play-sound", true)) {
            String soundName = config.getString("note.sound", "BLOCK_NOTE_BLOCK_PLING");
            try {
                Sound sound = Sound.valueOf(soundName != null ? soundName.toUpperCase(Locale.ROOT) : "BLOCK_NOTE_BLOCK_PLING");
                player.playSound(player.getLocation(), sound, 0.8f, 1.2f);
            } catch (IllegalArgumentException ignored) {
                // 配置了无效音效名时静默跳过播放
            }
        }
    }

    private static long secondsToTicks(double seconds) {
        double safe = Math.max(0.05D, seconds);
        return Math.max(1L, (long) (safe * 20.0D));
    }

    private static String normalizeContent(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\\n", " ").replace('\n', ' ').replace('\r', ' ').trim();
    }
}

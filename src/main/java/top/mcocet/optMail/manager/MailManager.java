package top.mcocet.optMail.manager;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.model.Mail;
import top.mcocet.optMail.model.NoteMessage;
import top.mcocet.optMail.storage.MainDatabase;
import top.mcocet.optMail.storage.MailStorage;
import top.mcocet.optMail.storage.PlayerCoreData;
import top.mcocet.optMail.util.SchedulerUtil;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MailManager {

    public record PlayerRef(UUID uuid, String name) {
    }

    public enum DeleteResult {
        SUCCESS,
        NOT_FOUND,
        HAS_ATTACHMENTS
    }

    public enum ClaimResult {
        SUCCESS,
        NOT_FOUND,
        NO_ATTACHMENTS,
        INVENTORY_FULL
    }

    public enum NoteAddStatus {
        SUCCESS,
        TARGET_FULL,
        SENDER_LIMIT
    }

    public record NoteAddResult(NoteAddStatus status, NoteMessage note) {
    }

    private final OptMail plugin;
    private final MailStorage storage;
    private final Object lock = new Object();

    private final Map<UUID, List<Mail>> boxes = new HashMap<>();
    private final Map<UUID, List<NoteMessage>> noteBoxes = new HashMap<>();
    private final Map<UUID, PlayerCoreData> knownPlayers = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSendTime = new ConcurrentHashMap<>();

    private final ExecutorService ioExecutor;
    private final Set<UUID> queuedPlayers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean mainQueued = new AtomicBoolean(false);
    private final List<Runnable> readyCallbacks = new CopyOnWriteArrayList<>();

    private long nextId = 1L;
    private volatile boolean ready = false;
    private volatile SchedulerUtil.TaskHandle cleanupTask;

    public MailManager(OptMail plugin) {
        this.plugin = plugin;
        this.storage = new MailStorage(plugin);
        this.ioExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "OptMail-IO");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        ioExecutor.execute(() -> {
            try {
                MainDatabase db = storage.loadMainDatabase();
                Map<UUID, MailStorage.PlayerDataFile> loadedData = storage.loadAllPlayerData();

                long maxId = 0L;
                for (MailStorage.PlayerDataFile data : loadedData.values()) {
                    for (Mail mail : data.mails) {
                        maxId = Math.max(maxId, mail.getId());
                    }
                    for (NoteMessage note : data.notes) {
                        maxId = Math.max(maxId, note.getId());
                    }
                }

                synchronized (lock) {
                    boxes.clear();
                    noteBoxes.clear();
                    for (Map.Entry<UUID, MailStorage.PlayerDataFile> entry : loadedData.entrySet()) {
                        boxes.put(entry.getKey(), new ArrayList<>(entry.getValue().mails));
                        noteBoxes.put(entry.getKey(), new ArrayList<>(entry.getValue().notes));
                    }
                    nextId = Math.max(db.nextId, maxId + 1L);
                }

                knownPlayers.clear();
                for (Map.Entry<String, PlayerCoreData> entry : db.players.entrySet()) {
                    try {
                        UUID uuid = UUID.fromString(entry.getKey());
                        PlayerCoreData core = entry.getValue();
                        if (core != null && core.name != null && !core.name.isEmpty()) {
                            knownPlayers.put(uuid, core.copy());
                        }
                    } catch (IllegalArgumentException ignored) {
                        plugin.getLogger().warning("主数据库中存在无效的 UUID 键: " + entry.getKey());
                    }
                }
                // 若存在玩家数据文件但主数据库尚未收录该 UUID，补全索引（名字稍后解析）
                for (UUID uuid : loadedData.keySet()) {
                    knownPlayers.computeIfAbsent(uuid, k -> new PlayerCoreData(null, 0L, 0L));
                }

                ready = true;
                SchedulerUtil.runGlobal(plugin, () -> {
                    for (Map.Entry<UUID, PlayerCoreData> entry : knownPlayers.entrySet()) {
                        PlayerCoreData core = entry.getValue();
                        if (core != null && (core.name == null || core.name.isEmpty())) {
                            String resolved = Bukkit.getOfflinePlayer(entry.getKey()).getName();
                            if (resolved != null) {
                                knownPlayers.computeIfPresent(entry.getKey(), (k, old) -> {
                                    if (old != null && (old.name == null || old.name.isEmpty())) {
                                        return new PlayerCoreData(resolved, old.firstSeen, old.lastSeen);
                                    }
                                    return old;
                                });
                            }
                        }
                    }
                    scheduleSaveMain();
                    notifyReadyCallbacks();
                });
                plugin.getLogger().info("已加载主数据库与 " + loadedData.size() + " 个玩家数据文件（data/*.json）。");
            } catch (Exception ex) {
                plugin.getLogger().severe("加载邮件数据时出现异常: " + ex.getMessage());
                ex.printStackTrace();
                ready = true;
                SchedulerUtil.runGlobal(plugin, this::notifyReadyCallbacks);
            }
        });

        scheduleCleanupTask();
    }

    public void reloadTasks() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
        if (ready) {
            scheduleCleanupTask();
        }
    }

    private void scheduleCleanupTask() {
        FileConfiguration config = plugin.getConfig();
        int intervalHours = Math.max(1, config.getInt("settings.cleanup-interval-hours", 24));
        long periodTicks = Math.max(20L, intervalHours * 3600L * 20L);
        cleanupTask = SchedulerUtil.runGlobalTimer(plugin, this::cleanupExpired, 6000L, periodTicks);
    }

    public boolean isReady() {
        return ready;
    }

    /**
     * 在数据加载完成后于全局区域线程执行回调；若已就绪则立即调度。
     * 用于服务器刚重启、玩家先于异步数据加载完成前进服时补触发离线留言展示。
     */
    public void runWhenReady(Runnable callback) {
        if (ready) {
            SchedulerUtil.runGlobal(plugin, callback);
            return;
        }
        readyCallbacks.add(callback);
        if (ready && readyCallbacks.remove(callback)) {
            SchedulerUtil.runGlobal(plugin, callback);
        }
    }

    private void notifyReadyCallbacks() {
        for (Runnable callback : readyCallbacks) {
            if (readyCallbacks.remove(callback)) {
                try {
                    callback.run();
                } catch (Exception ex) {
                    plugin.getLogger().warning("执行数据就绪回调失败: " + ex.getMessage());
                }
            }
        }
    }

    public int getMaxMailsPerPlayer() {
        return Math.max(1, plugin.getConfig().getInt("settings.max-mails-per-player", 200));
    }

    public int getMaxContentLength() {
        return Math.max(10, plugin.getConfig().getInt("settings.max-content-length", 500));
    }

    public String getSystemSenderName() {
        return plugin.getConfig().getString("settings.system-sender-name", "系统邮局");
    }

    /**
     * 投递邮件（内部已做并发保护，可在任意区域线程调用）。成功返回创建的邮件对象，收件箱已满返回 null。
     */
    public Mail deliverMail(UUID senderUuid, String senderName, UUID receiverUuid, String content,
                            List<ItemStack> attachments, boolean adminNotice) {
        return deliverMail(senderUuid, senderName, receiverUuid, content, attachments, adminNotice, false);
    }

    /**
     * 投递邮件。ignoreLimit 为 true 时允许突破邮箱容量上限，用于强制退回草稿附件等不可丢失物品的场景。
     */
    public Mail deliverMail(UUID senderUuid, String senderName, UUID receiverUuid, String content,
                            List<ItemStack> attachments, boolean adminNotice, boolean ignoreLimit) {
        Mail created;
        int maxSize = getMaxMailsPerPlayer();
        synchronized (lock) {
            List<Mail> list = boxes.computeIfAbsent(receiverUuid, k -> new ArrayList<>());
            if (!ignoreLimit && list.size() >= maxSize) {
                return null;
            }
            long id = nextId++;
            List<ItemStack> copied = Mail.copyItems(attachments);
            created = new Mail(id, senderUuid, senderName, receiverUuid, content, copied,
                    System.currentTimeMillis(), false, copied.isEmpty());
            list.add(created);
        }
        scheduleSaveMain();
        scheduleSavePlayer(receiverUuid);

        if (knownPlayers.putIfAbsent(receiverUuid, new PlayerCoreData(getKnownName(receiverUuid), 0L, 0L)) == null) {
            scheduleSaveMain();
        }
        notifyOnlineReceiver(receiverUuid, senderName, created.getId(), adminNotice);
        return created;
    }

    private String getKnownName(UUID uuid) {
        PlayerCoreData core = knownPlayers.get(uuid);
        if (core != null && core.name != null && !core.name.isEmpty()) {
            return core.name;
        }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
        return offline.getName() != null ? offline.getName() : uuid.toString();
    }

    private void upsertPlayerCore(UUID uuid, String name, boolean updateLastSeen) {
        long now = System.currentTimeMillis();
        knownPlayers.compute(uuid, (k, old) -> {
            if (old == null) {
                return new PlayerCoreData(name, now, updateLastSeen ? now : 0L);
            }
            PlayerCoreData copy = old.copy();
            if (name != null && !name.isEmpty()) {
                copy.name = name;
            }
            if (copy.firstSeen <= 0L && updateLastSeen) {
                copy.firstSeen = now;
            }
            if (updateLastSeen) {
                copy.lastSeen = now;
            }
            return copy;
        });
        scheduleSaveMain();
    }

    private void notifyOnlineReceiver(UUID receiverUuid, String senderName, long mailId, boolean adminNotice) {
        Player online = Bukkit.getPlayer(receiverUuid);
        if (online != null && online.isOnline()) {
            // Folia 下必须切换到收件人所属区域线程后才能发送消息、播放声音
            SchedulerUtil.runEntity(plugin, online, () -> {
                if (!online.isOnline()) {
                    return;
                }
                String key = adminNotice ? "admin-notify" : "new-mail-received";
                plugin.getMessages().sendClickable(online, key, "/omail inbox", "&e点击打开你的邮箱",
                        "%sender%", senderName, "%id%", String.valueOf(mailId));
                if (plugin.getConfig().getBoolean("settings.notify-sound", true)) {
                    online.playSound(online.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                }
            });
        }
    }

    public void recordPlayerJoin(Player player) {
        upsertPlayerCore(player.getUniqueId(), player.getName(), true);

        if (plugin.getConfig().getBoolean("settings.login-reminder", true)) {
            UUID uuid = player.getUniqueId();
            SchedulerUtil.runEntityDelayed(plugin, player, () -> {
                if (!player.isOnline() || !ready) {
                    return;
                }
                int unread = getUnreadCount(uuid);
                if (unread > 0) {
                    int unclaimed = getUnclaimedCount(uuid);
                    plugin.getMessages().sendClickable(player, "login-reminder", "/omail",
                            "&e点击打开邮箱", "%unread%", String.valueOf(unread), "%unclaimed%", String.valueOf(unclaimed));
                }
            }, 40L);
        }
    }

    public void recordPlayerQuit(Player player) {
        long now = System.currentTimeMillis();
        String playerName = player.getName();
        knownPlayers.compute(player.getUniqueId(), (k, old) -> {
            if (old == null) {
                return new PlayerCoreData(playerName, now, now);
            }
            PlayerCoreData copy = old.copy();
            copy.name = playerName;
            if (copy.firstSeen <= 0L) {
                copy.firstSeen = now;
            }
            copy.lastSeen = now;
            return copy;
        });
        scheduleSaveMain();
    }

    public PlayerRef resolvePlayer(String inputName) {
        if (inputName == null || inputName.isEmpty()) {
            return null;
        }
        Player online = Bukkit.getPlayerExact(inputName);
        if (online == null) {
            online = Bukkit.getPlayer(inputName);
        }
        if (online != null) {
            upsertPlayerCore(online.getUniqueId(), online.getName(), true);
            return new PlayerRef(online.getUniqueId(), online.getName());
        }

        for (Map.Entry<UUID, PlayerCoreData> entry : knownPlayers.entrySet()) {
            PlayerCoreData core = entry.getValue();
            if (core != null && core.name != null && core.name.equalsIgnoreCase(inputName)) {
                return new PlayerRef(entry.getKey(), core.name);
            }
        }

        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(inputName);
        if (cached != null && cached.getName() != null) {
            upsertPlayerCore(cached.getUniqueId(), cached.getName(), false);
            return new PlayerRef(cached.getUniqueId(), cached.getName());
        }

        // 若输入的是 UUID，也支持直接匹配主数据库或已知邮箱
        try {
            UUID uuid = UUID.fromString(inputName);
            PlayerCoreData core = knownPlayers.get(uuid);
            String name = core != null && core.name != null ? core.name : getKnownName(uuid);
            return new PlayerRef(uuid, name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public List<String> getKnownPlayerNames() {
        List<String> names = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (PlayerCoreData core : knownPlayers.values()) {
            if (core != null && core.name != null && !core.name.isEmpty() && seen.add(core.name.toLowerCase(java.util.Locale.ROOT))) {
                names.add(core.name);
            }
        }
        return names;
    }

    public Set<UUID> getAllKnownPlayerUuids() {
        Set<UUID> result = new HashSet<>(knownPlayers.keySet());
        synchronized (lock) {
            for (Map.Entry<UUID, List<Mail>> entry : boxes.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    result.add(entry.getKey());
                }
            }
        }
        return result;
    }

    /**
     * 获取邮箱快照列表，按编号从大到小（最新在前）排序。
     */
    public List<Mail> getMails(UUID ownerUuid) {
        synchronized (lock) {
            List<Mail> list = boxes.get(ownerUuid);
            if (list == null || list.isEmpty()) {
                return new ArrayList<>();
            }
            List<Mail> copy = new ArrayList<>(list);
            copy.sort(Comparator.comparingLong(Mail::getId).reversed());
            return copy;
        }
    }

    public Mail getMail(UUID ownerUuid, long mailId) {
        synchronized (lock) {
            List<Mail> list = boxes.get(ownerUuid);
            if (list == null) {
                return null;
            }
            for (Mail mail : list) {
                if (mail.getId() == mailId) {
                    return mail;
                }
            }
            return null;
        }
    }

    public int getUnreadCount(UUID ownerUuid) {
        int count = 0;
        for (Mail mail : getMails(ownerUuid)) {
            if (!mail.isRead()) {
                count++;
            }
        }
        return count;
    }

    public int getUnclaimedCount(UUID ownerUuid) {
        int count = 0;
        for (Mail mail : getMails(ownerUuid)) {
            if (mail.hasUnclaimedAttachments()) {
                count++;
            }
        }
        return count;
    }

    public void markRead(UUID ownerUuid, long mailId) {
        boolean changed = false;
        synchronized (lock) {
            List<Mail> list = boxes.get(ownerUuid);
            if (list != null) {
                for (Mail mail : list) {
                    if (mail.getId() == mailId && !mail.isRead()) {
                        mail.setRead(true);
                        changed = true;
                        break;
                    }
                }
            }
        }
        if (changed) {
            scheduleSavePlayer(ownerUuid);
        }
    }

    public DeleteResult deleteMail(UUID ownerUuid, long mailId, boolean force) {
        DeleteResult result;
        synchronized (lock) {
            List<Mail> list = boxes.get(ownerUuid);
            if (list == null) {
                return DeleteResult.NOT_FOUND;
            }
            Mail target = null;
            for (Mail mail : list) {
                if (mail.getId() == mailId) {
                    target = mail;
                    break;
                }
            }
            if (target == null) {
                return DeleteResult.NOT_FOUND;
            }
            if (!force && target.hasUnclaimedAttachments()) {
                return DeleteResult.HAS_ATTACHMENTS;
            }
            list.remove(target);
            result = DeleteResult.SUCCESS;
        }
        scheduleSavePlayer(ownerUuid);
        return result;
    }

    public int clearMail(UUID ownerUuid, boolean force) {
        int removed;
        synchronized (lock) {
            List<Mail> list = boxes.get(ownerUuid);
            if (list == null || list.isEmpty()) {
                return 0;
            }
            int before = list.size();
            if (force) {
                list.clear();
            } else {
                list.removeIf(mail -> !mail.hasUnclaimedAttachments());
            }
            removed = before - list.size();
        }
        if (removed > 0) {
            scheduleSavePlayer(ownerUuid);
        }
        return removed;
    }

    public boolean deleteGlobal(long mailId) {
        UUID foundOwner = null;
        synchronized (lock) {
            for (Map.Entry<UUID, List<Mail>> entry : boxes.entrySet()) {
                List<Mail> list = entry.getValue();
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).getId() == mailId) {
                        list.remove(i);
                        foundOwner = entry.getKey();
                        break;
                    }
                }
                if (foundOwner != null) {
                    break;
                }
            }
        }
        if (foundOwner != null) {
            scheduleSavePlayer(foundOwner);
            return true;
        }
        return false;
    }

    /**
     * 领取单封邮件附件（请在玩家所属区域线程调用，按邮件粒度加锁防止跨区域并发重复领取）。
     */
    public ClaimResult claimMail(Player player, long mailId) {
        Mail mail = getMail(player.getUniqueId(), mailId);
        if (mail == null) {
            return ClaimResult.NOT_FOUND;
        }
        synchronized (mail) {
            if (!mail.hasUnclaimedAttachments()) {
                return ClaimResult.NO_ATTACHMENTS;
            }
            List<ItemStack> toGive = Mail.copyItems(mail.getAttachments());
            if (!canFitAll(player, toGive)) {
                return ClaimResult.INVENTORY_FULL;
            }

            giveItems(player, toGive);
            mail.setAttachmentsClaimed(true);
        }
        scheduleSavePlayer(player.getUniqueId());
        return ClaimResult.SUCCESS;
    }

    /**
     * 一键领取玩家邮箱中所有可领取的附件，返回成功领取的邮件封数。
     */
    public int claimAll(Player player) {
        int claimedCount = 0;
        for (Mail mail : getMails(player.getUniqueId())) {
            boolean claimed = false;
            synchronized (mail) {
                if (!mail.hasUnclaimedAttachments()) {
                    continue;
                }
                List<ItemStack> toGive = Mail.copyItems(mail.getAttachments());
                if (!canFitAll(player, toGive)) {
                    continue;
                }
                giveItems(player, toGive);
                mail.setAttachmentsClaimed(true);
                claimed = true;
            }
            if (claimed) {
                claimedCount++;
            }
        }
        if (claimedCount > 0) {
            scheduleSavePlayer(player.getUniqueId());
        }
        return claimedCount;
    }

    private void giveItems(Player player, List<ItemStack> items) {
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(items.toArray(new ItemStack[0]));
        if (!leftover.isEmpty()) {
            // 理论上预检后不会触发，兜底掉落在脚下防止物品丢失
            for (ItemStack item : leftover.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), item);
            }
        }
    }

    /**
     * 将物品直接退回玩家背包，放不下则掉落在脚下。必须在目标玩家所属区域线程调用。
     */
    public static void giveBackOrDrop(Player player, List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(Mail.copyItems(items).toArray(new ItemStack[0]));
        for (ItemStack item : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
        }
    }

    private static boolean canFitAll(Player player, List<ItemStack> toAdd) {
        ItemStack[] storageContents = player.getInventory().getStorageContents();
        ItemStack[] simulated = new ItemStack[storageContents.length];
        for (int i = 0; i < storageContents.length; i++) {
            simulated[i] = storageContents[i] != null ? storageContents[i].clone() : null;
        }
        for (ItemStack item : toAdd) {
            if (!simulatePlace(simulated, item.clone())) {
                return false;
            }
        }
        return true;
    }

    private static boolean simulatePlace(ItemStack[] simulated, ItemStack remaining) {
        int maxStack = remaining.getMaxStackSize();

        for (int i = 0; i < simulated.length && remaining.getAmount() > 0; i++) {
            ItemStack slot = simulated[i];
            if (slot != null && slot.isSimilar(remaining) && slot.getAmount() < Math.min(maxStack, slot.getMaxStackSize())) {
                int limit = Math.min(maxStack, slot.getMaxStackSize());
                int space = limit - slot.getAmount();
                int move = Math.min(space, remaining.getAmount());
                slot.setAmount(slot.getAmount() + move);
                remaining.setAmount(remaining.getAmount() - move);
            }
        }

        for (int i = 0; i < simulated.length && remaining.getAmount() > 0; i++) {
            if (simulated[i] == null) {
                int move = Math.min(maxStack, remaining.getAmount());
                ItemStack placed = remaining.clone();
                placed.setAmount(move);
                simulated[i] = placed;
                remaining.setAmount(remaining.getAmount() - move);
            }
        }

        return remaining.getAmount() <= 0;
    }

    public long getCooldownRemaining(Player player) {
        if (player.hasPermission("optmail.admin")) {
            return 0L;
        }
        int cooldown = plugin.getConfig().getInt("settings.send-cooldown-seconds", 5);
        if (cooldown <= 0) {
            return 0L;
        }
        Long last = lastSendTime.get(player.getUniqueId());
        if (last == null) {
            return 0L;
        }
        long elapsedSeconds = (System.currentTimeMillis() - last) / 1000L;
        return elapsedSeconds >= cooldown ? 0L : (cooldown - elapsedSeconds);
    }

    public void markPlayerSent(Player player) {
        lastSendTime.put(player.getUniqueId(), System.currentTimeMillis());
    }

    public void cleanupExpired() {
        int expireDays = plugin.getConfig().getInt("settings.expire-days", 30);
        int noteExpireDays = plugin.getConfig().getInt("note.expire-days", 0);
        if (expireDays <= 0 && noteExpireDays <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        long threshold = now - expireDays * 86_400_000L;
        long noteThreshold = now - noteExpireDays * 86_400_000L;
        Set<UUID> dirty = new HashSet<>();
        synchronized (lock) {
            if (expireDays > 0) {
                for (Map.Entry<UUID, List<Mail>> entry : boxes.entrySet()) {
                    List<Mail> list = entry.getValue();
                    int before = list.size();
                    list.removeIf(mail -> mail.isRead() && !mail.hasUnclaimedAttachments() && mail.getSentAt() < threshold);
                    if (list.size() != before) {
                        dirty.add(entry.getKey());
                    }
                }
            }
            if (noteExpireDays > 0) {
                for (Map.Entry<UUID, List<NoteMessage>> entry : noteBoxes.entrySet()) {
                    List<NoteMessage> list = entry.getValue();
                    int before = list.size();
                    list.removeIf(note -> note.getSentAt() < noteThreshold);
                    if (list.size() != before) {
                        dirty.add(entry.getKey());
                    }
                }
            }
        }
        for (UUID uuid : dirty) {
            scheduleSavePlayer(uuid);
        }
    }

    /**
     * 原子地向目标玩家追加一条留言，并在锁内校验未展示容量与单发送者上限。
     * ignoreLimits 为 true（管理员）时跳过所有条数上限。
     */
    public NoteAddResult addNote(UUID senderUuid, String senderName, UUID receiverUuid, NoteMessage.Type type,
                                 String content, boolean ignoreLimits) {
        int maxPerPlayer = Math.max(1, plugin.getConfig().getInt("note.max-per-player", 5));
        int maxPerSender = plugin.getConfig().getInt("note.max-per-sender-to-target", 0);
        NoteMessage created;
        synchronized (lock) {
            List<NoteMessage> list = noteBoxes.computeIfAbsent(receiverUuid, k -> new ArrayList<>());
            if (!ignoreLimits) {
                if (list.size() >= maxPerPlayer) {
                    return new NoteAddResult(NoteAddStatus.TARGET_FULL, null);
                }
                if (maxPerSender > 0 && senderUuid != null) {
                    int fromSender = 0;
                    for (NoteMessage note : list) {
                        if (senderUuid.equals(note.getSenderUuid())) {
                            fromSender++;
                        }
                    }
                    if (fromSender >= maxPerSender) {
                        return new NoteAddResult(NoteAddStatus.SENDER_LIMIT, null);
                    }
                }
            }
            long id = nextId++;
            created = new NoteMessage(id, senderUuid, senderName, receiverUuid, type, content,
                    System.currentTimeMillis());
            list.add(created);
        }
        scheduleSavePlayer(receiverUuid);
        knownPlayers.putIfAbsent(receiverUuid, new PlayerCoreData(getKnownName(receiverUuid), 0L, 0L));
        scheduleSaveMain();
        return new NoteAddResult(NoteAddStatus.SUCCESS, created);
    }

    /**
     * 获取某玩家当前未展示留言的快照（按添加先后即展示先后顺序排列）。
     */
    public List<NoteMessage> getNotes(UUID ownerUuid) {
        synchronized (lock) {
            List<NoteMessage> list = noteBoxes.get(ownerUuid);
            return list == null ? new ArrayList<>() : new ArrayList<>(list);
        }
    }

    /**
     * 取出队首最早的一条未展示留言并从队列移除（FIFO）。若配置了有效期，同时清理已过期留言。
     */
    public NoteMessage pollNextNote(UUID ownerUuid) {
        int expireDays = plugin.getConfig().getInt("note.expire-days", 0);
        long threshold = expireDays > 0 ? System.currentTimeMillis() - expireDays * 86_400_000L : 0L;
        NoteMessage next;
        boolean removedExpired = false;
        synchronized (lock) {
            List<NoteMessage> list = noteBoxes.get(ownerUuid);
            if (list == null || list.isEmpty()) {
                return null;
            }
            if (threshold > 0L) {
                int before = list.size();
                list.removeIf(note -> note.getSentAt() < threshold);
                removedExpired = list.size() != before;
            }
            if (list.isEmpty()) {
                next = null;
            } else {
                next = list.remove(0);
            }
        }
        if (next != null || removedExpired) {
            scheduleSavePlayer(ownerUuid);
        }
        return next;
    }

    /**
     * 将已取出但尚未展示的留言放回队首（例如取出瞬间玩家掉线的兜底保护）。
     */
    public void requeueNoteFront(UUID ownerUuid, NoteMessage note) {
        if (note == null) {
            return;
        }
        synchronized (lock) {
            noteBoxes.computeIfAbsent(ownerUuid, k -> new ArrayList<>()).add(0, note);
        }
        scheduleSavePlayer(ownerUuid);
    }

    public int clearNotes(UUID ownerUuid) {
        int removed;
        synchronized (lock) {
            List<NoteMessage> list = noteBoxes.get(ownerUuid);
            if (list == null || list.isEmpty()) {
                return 0;
            }
            removed = list.size();
            list.clear();
        }
        scheduleSavePlayer(ownerUuid);
        return removed;
    }

    public void saveAllSync() {
        Map<UUID, List<Mail>> snapshotBoxes = new HashMap<>();
        Map<UUID, List<NoteMessage>> snapshotNotes = new HashMap<>();
        long snapshotNextId;
        synchronized (lock) {
            for (Map.Entry<UUID, List<Mail>> entry : boxes.entrySet()) {
                snapshotBoxes.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
            for (Map.Entry<UUID, List<NoteMessage>> entry : noteBoxes.entrySet()) {
                snapshotNotes.put(entry.getKey(), new ArrayList<>(entry.getValue()));
            }
            snapshotNextId = nextId;
        }
        Set<UUID> allOwners = new HashSet<>(snapshotBoxes.keySet());
        allOwners.addAll(snapshotNotes.keySet());
        for (UUID uuid : allOwners) {
            List<Mail> mails = snapshotBoxes.getOrDefault(uuid, new ArrayList<>());
            List<NoteMessage> notes = snapshotNotes.getOrDefault(uuid, new ArrayList<>());
            storage.savePlayerData(uuid, mails, notes);
        }
        storage.saveMainDatabase(snapshotNextId, new HashMap<>(knownPlayers));
    }

    public void shutdown() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
        }
        ready = false;
        ioExecutor.shutdown();
        try {
            if (!ioExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                ioExecutor.shutdownNow();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            ioExecutor.shutdownNow();
        }
        saveAllSync();
    }

    private void scheduleSavePlayer(UUID uuid) {
        if (ioExecutor.isShutdown()) {
            return;
        }
        if (queuedPlayers.add(uuid)) {
            try {
                ioExecutor.execute(() -> {
                    try {
                        // 先移除队列标记再读取快照，避免快照读取期间的新修改被漏掉
                        queuedPlayers.remove(uuid);
                        List<Mail> mailSnapshot;
                        List<NoteMessage> noteSnapshot;
                        synchronized (lock) {
                            List<Mail> list = boxes.get(uuid);
                            mailSnapshot = list == null ? new ArrayList<>() : new ArrayList<>(list);
                            List<NoteMessage> nlist = noteBoxes.get(uuid);
                            noteSnapshot = nlist == null ? new ArrayList<>() : new ArrayList<>(nlist);
                        }
                        storage.savePlayerData(uuid, mailSnapshot, noteSnapshot);
                    } catch (Exception ex) {
                        plugin.getLogger().warning("异步保存玩家数据失败: " + ex.getMessage());
                    }
                });
            } catch (RejectedExecutionException ignored) {
                queuedPlayers.remove(uuid);
            }
        }
    }

    private void scheduleSaveMain() {
        if (ioExecutor.isShutdown()) {
            return;
        }
        if (mainQueued.compareAndSet(false, true)) {
            try {
                ioExecutor.execute(() -> {
                    try {
                        mainQueued.set(false);
                        long snapshotId;
                        synchronized (lock) {
                            snapshotId = nextId;
                        }
                        Map<UUID, PlayerCoreData> snapshotPlayers = new HashMap<>();
                        for (Map.Entry<UUID, PlayerCoreData> entry : knownPlayers.entrySet()) {
                            if (entry.getValue() != null && entry.getValue().name != null) {
                                snapshotPlayers.put(entry.getKey(), entry.getValue().copy());
                            }
                        }
                        storage.saveMainDatabase(snapshotId, snapshotPlayers);
                    } catch (Exception ex) {
                        plugin.getLogger().warning("异步保存主数据库失败: " + ex.getMessage());
                    }
                });
            } catch (RejectedExecutionException ignored) {
                mainQueued.set(false);
            }
        }
    }
}

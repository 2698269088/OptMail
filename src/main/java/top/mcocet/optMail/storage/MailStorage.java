package top.mcocet.optMail.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.model.Mail;
import top.mcocet.optMail.model.NoteMessage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * JSON 文件存储层：
 * - 主数据库：plugins/OptMail/database.json（玩家核心数据、全局邮件 ID）
 * - 玩家数据：plugins/OptMail/data/<玩家UUID>.json（按 UUID 分类的邮件与留言数据）
 */
public class MailStorage {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private final OptMail plugin;
    private final File dataDir;
    private final File mainDatabaseFile;

    public MailStorage(OptMail plugin) {
        this.plugin = plugin;
        this.dataDir = new File(plugin.getDataFolder(), "data");
        this.mainDatabaseFile = new File(plugin.getDataFolder(), "database.json");
        if (!dataDir.exists()) {
            dataDir.mkdirs();
        }
    }

    public MainDatabase loadMainDatabase() {
        if (!mainDatabaseFile.exists()) {
            return new MainDatabase();
        }
        try {
            String json = Files.readString(mainDatabaseFile.toPath(), StandardCharsets.UTF_8);
            MainDatabase db = GSON.fromJson(json, MainDatabase.class);
            if (db == null) {
                return new MainDatabase();
            }
            if (db.players == null) {
                db.players = new LinkedHashMap<>();
            }
            db.nextId = Math.max(1L, db.nextId);
            return db;
        } catch (Exception ex) {
            plugin.getLogger().severe("读取主数据库 database.json 失败: " + ex.getMessage());
            return new MainDatabase();
        }
    }

    public void saveMainDatabase(long nextId, Map<UUID, PlayerCoreData> players) {
        MainDatabase db = new MainDatabase();
        db.version = 1;
        db.nextId = Math.max(1L, nextId);
        for (Map.Entry<UUID, PlayerCoreData> entry : players.entrySet()) {
            if (entry.getValue() != null) {
                db.players.put(entry.getKey().toString(), entry.getValue().copy());
            }
        }
        writeAtomically(mainDatabaseFile, GSON.toJson(db));
    }

    public static class PlayerDataFile {
        public final List<Mail> mails;
        public final List<NoteMessage> notes;

        public PlayerDataFile(List<Mail> mails, List<NoteMessage> notes) {
            this.mails = mails;
            this.notes = notes;
        }
    }

    public Map<UUID, PlayerDataFile> loadAllPlayerData() {
        Map<UUID, PlayerDataFile> result = new HashMap<>();
        File[] files = dataDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null) {
            return result;
        }
        for (File file : files) {
            String baseName = file.getName().substring(0, file.getName().length() - 5);
            try {
                UUID uuid = UUID.fromString(baseName);
                PlayerDataFile data = loadPlayerDataFromFile(uuid, file);
                result.put(uuid, data);
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("跳过非 UUID 命名的玩家数据文件: " + file.getName());
            } catch (Exception ex) {
                plugin.getLogger().severe("加载玩家数据 JSON 失败 " + file.getName() + ": " + ex.getMessage());
            }
        }
        return result;
    }

    private PlayerDataFile loadPlayerDataFromFile(UUID uuid, File file) throws IOException {
        String json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        MailboxJson root = GSON.fromJson(json, MailboxJson.class);
        List<Mail> mails = new ArrayList<>();
        List<NoteMessage> notes = new ArrayList<>();
        if (root == null) {
            return new PlayerDataFile(mails, notes);
        }
        if (root.mails != null) {
            for (MailJson mj : root.mails) {
                try {
                    Mail mail = fromJson(mj, uuid);
                    if (mail != null) {
                        mails.add(mail);
                    }
                } catch (Exception ex) {
                    plugin.getLogger().warning("解析邮件条目失败 (" + file.getName() + "): " + ex.getMessage());
                }
            }
        }
        if (root.notes != null) {
            for (NoteJson nj : root.notes) {
                try {
                    NoteMessage note = noteFromJson(nj, uuid);
                    if (note != null) {
                        notes.add(note);
                    }
                } catch (Exception ex) {
                    plugin.getLogger().warning("解析留言条目失败 (" + file.getName() + "): " + ex.getMessage());
                }
            }
        }
        return new PlayerDataFile(mails, notes);
    }

    public void savePlayerData(UUID uuid, List<Mail> mails, List<NoteMessage> notes) {
        MailboxJson root = new MailboxJson();
        root.uuid = uuid.toString();
        for (Mail mail : mails) {
            try {
                root.mails.add(toJson(mail));
            } catch (Exception ex) {
                plugin.getLogger().severe("序列化邮件 #" + mail.getId() + " 失败: " + ex.getMessage());
            }
        }
        if (notes != null) {
            for (NoteMessage note : notes) {
                try {
                    root.notes.add(noteToJson(note));
                } catch (Exception ex) {
                    plugin.getLogger().severe("序列化留言 #" + note.getId() + " 失败: " + ex.getMessage());
                }
            }
        }
        writeAtomically(new File(dataDir, uuid.toString() + ".json"), GSON.toJson(root));
    }

    private NoteJson noteToJson(NoteMessage note) {
        NoteJson nj = new NoteJson();
        nj.id = note.getId();
        nj.senderUuid = note.getSenderUuid() != null ? note.getSenderUuid().toString() : null;
        nj.senderName = note.getSenderName();
        nj.type = note.getType().name();
        nj.content = note.getContent();
        nj.sentAt = note.getSentAt();
        return nj;
    }

    private NoteMessage noteFromJson(NoteJson nj, UUID fileOwnerUuid) {
        if (nj == null) {
            return null;
        }
        UUID senderUuid = (nj.senderUuid != null && !nj.senderUuid.isEmpty()) ? UUID.fromString(nj.senderUuid) : null;
        NoteMessage.Type type = NoteMessage.Type.CHAT;
        if (nj.type != null) {
            try {
                type = NoteMessage.Type.valueOf(nj.type.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return new NoteMessage(
                nj.id,
                senderUuid,
                nj.senderName != null ? nj.senderName : "未知",
                fileOwnerUuid,
                type,
                nj.content != null ? nj.content : "",
                nj.sentAt
        );
    }

    private MailJson toJson(Mail mail) throws IOException {
        MailJson mj = new MailJson();
        mj.id = mail.getId();
        mj.senderUuid = mail.getSenderUuid() != null ? mail.getSenderUuid().toString() : null;
        mj.senderName = mail.getSenderName();
        mj.receiverUuid = mail.getReceiverUuid().toString();
        mj.content = mail.getContent();
        mj.sentAt = mail.getSentAt();
        mj.read = mail.isRead();
        mj.claimed = mail.isAttachmentsClaimed();
        mj.attachments = encodeItems(mail.getAttachments());
        return mj;
    }

    private Mail fromJson(MailJson mj, UUID fileOwnerUuid) {
        if (mj == null) {
            return null;
        }
        UUID receiverUuid = mj.receiverUuid != null && !mj.receiverUuid.isEmpty()
                ? UUID.fromString(mj.receiverUuid) : fileOwnerUuid;
        UUID senderUuid = (mj.senderUuid != null && !mj.senderUuid.isEmpty()) ? UUID.fromString(mj.senderUuid) : null;
        List<ItemStack> items = decodeItems(mj.attachments);
        return new Mail(
                mj.id,
                senderUuid,
                mj.senderName != null ? mj.senderName : "未知",
                receiverUuid,
                mj.content != null ? mj.content : "",
                items,
                mj.sentAt,
                mj.read,
                mj.claimed
        );
    }

    private String encodeItems(List<ItemStack> items) throws IOException {
        if (items == null || items.isEmpty()) {
            return "";
        }
        ByteArrayOutputStream byteStream = new ByteArrayOutputStream();
        try (BukkitObjectOutputStream out = new BukkitObjectOutputStream(byteStream)) {
            out.writeInt(items.size());
            for (ItemStack item : items) {
                out.writeObject(item);
            }
            out.flush();
        }
        return Base64.getEncoder().encodeToString(byteStream.toByteArray());
    }

    private List<ItemStack> decodeItems(String base64) {
        List<ItemStack> result = new ArrayList<>();
        if (base64 == null || base64.isEmpty()) {
            return result;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            // BukkitObjectInputStream 内部自带 resolveClass 白名单校验，无需再叠加 JEP 290 过滤器
            try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(bytes))) {
                int count = in.readInt();
                for (int i = 0; i < count; i++) {
                    Object obj = in.readObject();
                    if (obj instanceof ItemStack item) {
                        result.add(item);
                    }
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("还原邮件附件物品失败，已跳过损坏附件: " + ex.getMessage());
        }
        return result;
    }

    private void writeAtomically(File target, String content) {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try {
            Files.writeString(tmp.toPath(), content, StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            plugin.getLogger().severe("写入数据文件失败 " + target.getName() + ": " + ex.getMessage());
        }
    }

    private static class MailboxJson {
        public String uuid;
        public List<MailJson> mails = new ArrayList<>();
        public List<NoteJson> notes = new ArrayList<>();
    }

    private static class NoteJson {
        public long id;
        public String senderUuid;
        public String senderName;
        public String type;
        public String content;
        public long sentAt;
    }

    private static class MailJson {
        public long id;
        public String senderUuid;
        public String senderName;
        public String receiverUuid;
        public String content;
        public long sentAt;
        public boolean read;
        public boolean claimed;
        public String attachments;
    }
}

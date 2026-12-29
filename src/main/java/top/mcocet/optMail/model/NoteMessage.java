package top.mcocet.optMail.model;

import java.util.UUID;

/**
 * 离线/在线消息留言：支持聊天消息（CHAT）与屏幕消息（SCREEN）两种类型。
 * 未展示的留言按先进先出顺序保存在接收者的 data/<UUID>.json 中，逐条间隔展示后移除。
 */
public class NoteMessage {

    public enum Type {
        CHAT,
        SCREEN
    }

    private final long id;
    private final UUID senderUuid;
    private final String senderName;
    private final UUID receiverUuid;
    private final Type type;
    private final String content;
    private final long sentAt;

    public NoteMessage(long id, UUID senderUuid, String senderName, UUID receiverUuid,
                       Type type, String content, long sentAt) {
        this.id = id;
        this.senderUuid = senderUuid;
        this.senderName = senderName;
        this.receiverUuid = receiverUuid;
        this.type = type != null ? type : Type.CHAT;
        this.content = content != null ? content : "";
        this.sentAt = sentAt;
    }

    public long getId() {
        return id;
    }

    public UUID getSenderUuid() {
        return senderUuid;
    }

    public String getSenderName() {
        return senderName;
    }

    public UUID getReceiverUuid() {
        return receiverUuid;
    }

    public Type getType() {
        return type;
    }

    public boolean isScreen() {
        return type == Type.SCREEN;
    }

    public String getContent() {
        return content;
    }

    public long getSentAt() {
        return sentAt;
    }

    public String getTypeLabel() {
        return isScreen() ? "屏幕" : "聊天";
    }
}

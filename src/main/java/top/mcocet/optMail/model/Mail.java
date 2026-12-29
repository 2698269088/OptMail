package top.mcocet.optMail.model;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class Mail {

    private final long id;
    private final UUID senderUuid;
    private final String senderName;
    private final UUID receiverUuid;
    private final String content;
    private final List<ItemStack> attachments;
    private final long sentAt;
    private volatile boolean read;
    private volatile boolean attachmentsClaimed;

    public Mail(long id, UUID senderUuid, String senderName, UUID receiverUuid, String content,
                List<ItemStack> attachments, long sentAt, boolean read, boolean attachmentsClaimed) {
        this.id = id;
        this.senderUuid = senderUuid;
        this.senderName = senderName;
        this.receiverUuid = receiverUuid;
        this.content = content;
        this.attachments = copyItems(attachments);
        this.sentAt = sentAt;
        this.read = read;
        this.attachmentsClaimed = attachmentsClaimed || this.attachments.isEmpty();
    }

    public static List<ItemStack> copyItems(List<ItemStack> items) {
        List<ItemStack> copy = new ArrayList<>();
        if (items != null) {
            for (ItemStack item : items) {
                if (item != null && item.getAmount() > 0) {
                    copy.add(item.clone());
                }
            }
        }
        return copy;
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

    public String getContent() {
        return content;
    }

    public List<ItemStack> getAttachments() {
        return attachments;
    }

    public long getSentAt() {
        return sentAt;
    }

    public boolean isRead() {
        return read;
    }

    public void setRead(boolean read) {
        this.read = read;
    }

    public boolean isAttachmentsClaimed() {
        return attachmentsClaimed;
    }

    public void setAttachmentsClaimed(boolean attachmentsClaimed) {
        this.attachmentsClaimed = attachmentsClaimed;
    }

    public boolean hasUnclaimedAttachments() {
        return !attachments.isEmpty() && !attachmentsClaimed;
    }
}

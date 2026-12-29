package top.mcocet.optMail.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class GuiHolder implements InventoryHolder {

    public enum Type {
        INBOX,
        DETAIL,
        COMPOSE
    }

    private final Type type;
    private Inventory inventory;

    private UUID ownerUuid;
    private String ownerName;
    private boolean adminView;
    private int page = 1;
    private long mailId;
    private List<Long> pageMailIds = new ArrayList<>();

    public GuiHolder(Type type) {
        this.type = type;
    }

    public Type getType() {
        return type;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    public UUID getOwnerUuid() {
        return ownerUuid;
    }

    public void setOwnerUuid(UUID ownerUuid) {
        this.ownerUuid = ownerUuid;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName;
    }

    public boolean isAdminView() {
        return adminView;
    }

    public void setAdminView(boolean adminView) {
        this.adminView = adminView;
    }

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public long getMailId() {
        return mailId;
    }

    public void setMailId(long mailId) {
        this.mailId = mailId;
    }

    public List<Long> getPageMailIds() {
        return pageMailIds;
    }

    public void setPageMailIds(List<Long> pageMailIds) {
        this.pageMailIds = pageMailIds;
    }
}

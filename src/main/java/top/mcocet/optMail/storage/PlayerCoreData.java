package top.mcocet.optMail.storage;

/**
 * 存储在主数据库 database.json 中的玩家核心数据。
 */
public class PlayerCoreData {

    public String name;
    public long firstSeen;
    public long lastSeen;

    public PlayerCoreData() {
    }

    public PlayerCoreData(String name, long firstSeen, long lastSeen) {
        this.name = name;
        this.firstSeen = firstSeen;
        this.lastSeen = lastSeen;
    }

    public PlayerCoreData copy() {
        return new PlayerCoreData(this.name, this.firstSeen, this.lastSeen);
    }
}

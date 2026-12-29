package top.mcocet.optMail.storage;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 主数据库结构（database.json），保存全局 ID 与玩家核心数据索引。
 */
public class MainDatabase {

    public int version = 1;
    public long nextId = 1L;
    public Map<String, PlayerCoreData> players = new LinkedHashMap<>();
}

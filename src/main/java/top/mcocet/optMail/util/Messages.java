package top.mcocet.optMail.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import top.mcocet.optMail.OptMail;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class Messages {

    private final OptMail plugin;
    private FileConfiguration config;
    private String prefix;

    public Messages(OptMail plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        YamlConfiguration loaded = YamlConfiguration.loadConfiguration(file);
        // 从 JAR 内置默认 messages.yml 补齐旧配置文件缺失的键（不覆盖服主已修改的文案），保证升级后新功能文案直接可用
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String key : defaults.getKeys(true)) {
                    if (!loaded.contains(key)) {
                        loaded.set(key, defaults.get(key));
                    }
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("合并默认消息配置失败: " + ex.getMessage());
        }
        config = loaded;
        prefix = config.getString("prefix", "&8[&6OptMail&8] &r");
    }

    public String raw(String key, String... placeholders) {
        String text = config.getString(key, "&c缺失消息配置: " + key);
        return applyPlaceholders(text, placeholders);
    }

    public String get(String key, String... placeholders) {
        return Text.color(prefix + raw(key, placeholders));
    }

    public String getNoPrefix(String key, String... placeholders) {
        return Text.color(raw(key, placeholders));
    }

    public void send(CommandSender sender, String key, String... placeholders) {
        String text = config.getString(key);
        if (text == null) {
            return;
        }
        sender.sendMessage(get(key, placeholders));
    }

    public void sendNoPrefix(CommandSender sender, String key, String... placeholders) {
        String text = config.getString(key);
        if (text == null) {
            return;
        }
        sender.sendMessage(getNoPrefix(key, placeholders));
    }

    public void sendList(CommandSender sender, String key, String... placeholders) {
        List<String> list = config.getStringList(key);
        for (String line : list) {
            sender.sendMessage(Text.color(applyPlaceholders(line, placeholders)));
        }
    }

    public void sendClickable(CommandSender sender, String key, String clickCommand, String hoverText, String... placeholders) {
        Component component = Text.component(prefix + raw(key, placeholders))
                .clickEvent(ClickEvent.runCommand(clickCommand))
                .hoverEvent(HoverEvent.showText(Text.component(hoverText)));
        sender.sendMessage(component);
    }

    private String applyPlaceholders(String text, String... placeholders) {
        if (text == null) {
            return "";
        }
        String result = text;
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            if (placeholders[i] != null && placeholders[i + 1] != null) {
                result = result.replace(placeholders[i], placeholders[i + 1]);
            }
        }
        return result;
    }
}

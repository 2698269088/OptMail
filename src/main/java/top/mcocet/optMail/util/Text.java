package top.mcocet.optMail.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.ChatColor;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Text {

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");
    private static final SimpleDateFormat TIME_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    private Text() {
    }

    public static String color(String text) {
        if (text == null) {
            return "";
        }
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                replacement.append('§').append(c);
            }
            matcher.appendReplacement(sb, replacement.toString());
        }
        matcher.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    public static Component component(String legacyText) {
        return LegacyComponentSerializer.legacySection().deserialize(color(legacyText));
    }

    public static String formatTime(long epochMillis) {
        synchronized (TIME_FORMAT) {
            return TIME_FORMAT.format(new Date(epochMillis));
        }
    }

    /**
     * 生成物品的可读名称（聊天栏展示用）。
     */
    public static Component itemDisplayName(ItemStack item) {
        if (item == null) {
            return Component.text("空气");
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName() && meta.getDisplayName() != null) {
            return LegacyComponentSerializer.legacySection().deserialize(meta.getDisplayName());
        }
        return LegacyComponentSerializer.legacySection().deserialize(prettyName(item));
    }

    public static String prettyName(ItemStack item) {
        String raw = item.getType().name().toLowerCase().replace('_', ' ');
        StringBuilder sb = new StringBuilder();
        boolean upperNext = true;
        for (char c : raw.toCharArray()) {
            if (upperNext && Character.isLetter(c)) {
                sb.append(Character.toUpperCase(c));
                upperNext = false;
            } else {
                sb.append(c);
                upperNext = (c == ' ');
            }
        }
        return sb.toString();
    }

    /**
     * 支持 \\n 换行并按显示宽度自动折行（中文按 2 宽度计算）。
     */
    public static List<String> wrapContent(String content, int maxWidth, int maxLines) {
        List<String> wrapped = new ArrayList<>();
        String normalized = content.replace("\\n", "\n").replace('\r', '\n');
        String[] paragraphs = normalized.split("\n", -1);

        for (String paragraph : paragraphs) {
            StringBuilder line = new StringBuilder();
            int width = 0;
            for (int i = 0; i < paragraph.length(); i++) {
                char c = paragraph.charAt(i);
                int cw = (c > 0xFF) ? 2 : 1;
                if (width + cw > maxWidth && line.length() > 0) {
                    wrapped.add(line.toString());
                    line.setLength(0);
                    width = 0;
                }
                line.append(c);
                width += cw;
            }
            wrapped.add(line.toString());
        }

        List<String> result;
        if (wrapped.size() > maxLines) {
            result = new ArrayList<>(wrapped.subList(0, Math.max(1, maxLines - 1)));
            result.add("...");
        } else {
            result = wrapped;
        }

        List<String> colored = new ArrayList<>(result.size());
        for (String line : result) {
            colored.add(color("&f" + line));
        }
        return colored;
    }

    public static String preview(String content, int maxLength) {
        String singleLine = content.replace("\\n", " ").replace('\n', ' ').replace('\r', ' ');
        if (singleLine.length() <= maxLength) {
            return singleLine;
        }
        return singleLine.substring(0, Math.max(1, maxLength - 3)) + "...";
    }

    public static List<String> colorList(List<String> lines) {
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            result.add(color(line));
        }
        return result;
    }
}

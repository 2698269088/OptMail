package top.mcocet.optMail.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import top.mcocet.optMail.OptMail;
import top.mcocet.optMail.gui.MailGui;
import top.mcocet.optMail.manager.ComposeManager;
import top.mcocet.optMail.manager.MailManager;
import top.mcocet.optMail.manager.NoteManager;
import top.mcocet.optMail.model.Mail;
import top.mcocet.optMail.model.NoteMessage;
import top.mcocet.optMail.util.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class OMailCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUB_COMMANDS = List.of(
            "inbox", "send", "compose", "read", "claim", "delete", "clear", "cancel", "note", "help"
    );

    private static final List<String> NOTE_TYPE_KEYWORDS = List.of(
            "chat", "c", "text", "send", "聊天", "screen", "s", "title", "actionbar", "屏幕"
    );

    private final OptMail plugin;
    private final MailManager mailManager;
    private final MailGui mailGui;
    private final ComposeManager composeManager;
    private final NoteManager noteManager;

    public OMailCommand(OptMail plugin, MailManager mailManager, MailGui mailGui,
                        ComposeManager composeManager, NoteManager noteManager) {
        this.plugin = plugin;
        this.mailManager = mailManager;
        this.mailGui = mailGui;
        this.composeManager = composeManager;
        this.noteManager = noteManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("optmail.use")) {
            plugin.getMessages().send(sender, "no-permission");
            return true;
        }

        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                plugin.getMessages().send(sender, "player-only");
                return true;
            }
            openInboxChecked(player, 1);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help") || sub.equals("?")) {
            plugin.getMessages().sendList(sender, "help-player");
            return true;
        }

        if (!(sender instanceof Player player)) {
            plugin.getMessages().send(sender, "player-only");
            return true;
        }

        if (!mailManager.isReady()) {
            plugin.getMessages().send(player, "not-ready");
            return true;
        }

        switch (sub) {
            case "inbox", "gui", "open" -> {
                int page = args.length >= 2 ? parseIntOr(args[1], 1) : 1;
                openInboxChecked(player, page);
            }
            case "send" -> handleSend(player, args);
            case "compose", "write" -> {
                if (!player.hasPermission("optmail.send")) {
                    plugin.getMessages().send(player, "no-permission");
                    return true;
                }
                String target = args.length >= 2 ? args[1] : null;
                composeManager.startCompose(player, target, false);
            }
            case "read" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(player, "read-usage");
                    return true;
                }
                Long id = parseLong(args[1]);
                if (id == null) {
                    plugin.getMessages().send(player, "mail-not-found", "%id%", args[1]);
                    return true;
                }
                handleRead(player, id);
            }
            case "claim" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(player, "claim-usage");
                    return true;
                }
                if (args[1].equalsIgnoreCase("all")) {
                    handleClaimAll(player);
                } else {
                    Long id = parseLong(args[1]);
                    if (id == null) {
                        plugin.getMessages().send(player, "mail-not-found", "%id%", args[1]);
                        return true;
                    }
                    sendClaimResult(player, mailManager.claimMail(player, id), id);
                }
            }
            case "delete" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(player, "delete-usage");
                    return true;
                }
                Long id = parseLong(args[1]);
                if (id == null) {
                    plugin.getMessages().send(player, "mail-not-found", "%id%", args[1]);
                    return true;
                }
                handleDelete(player, id);
            }
            case "clear" -> {
                int removed = mailManager.clearMail(player.getUniqueId(), false);
                if (removed > 0) {
                    plugin.getMessages().send(player, "clear-success", "%count%", String.valueOf(removed));
                } else {
                    plugin.getMessages().send(player, "clear-none");
                }
            }
            case "cancel" -> {
                if (!composeManager.cancelSession(player, true)) {
                    plugin.getMessages().send(player, "no-active-compose");
                }
            }
            case "note", "msg" -> handleNote(player, args);
            default -> plugin.getMessages().send(player, "unknown-subcommand");
        }
        return true;
    }

    private void openInboxChecked(Player player, int page) {
        if (!mailManager.isReady()) {
            plugin.getMessages().send(player, "not-ready");
            return;
        }
        mailGui.openInbox(player, player.getUniqueId(), player.getName(), false, page);
    }

    private void handleSend(Player player, String[] args) {
        if (!player.hasPermission("optmail.send")) {
            plugin.getMessages().send(player, "no-permission");
            return;
        }
        if (args.length < 3) {
            plugin.getMessages().send(player, "send-usage");
            return;
        }
        long cooldown = mailManager.getCooldownRemaining(player);
        if (cooldown > 0) {
            plugin.getMessages().send(player, "send-cooldown", "%seconds%", String.valueOf(cooldown));
            return;
        }
        String targetName = args[1];
        String content = String.join(" ", Arrays.copyOfRange(args, 2, args.length)).trim();
        if (!checkContent(player, content)) {
            return;
        }
        MailManager.PlayerRef ref = mailManager.resolvePlayer(targetName);
        if (ref == null) {
            plugin.getMessages().send(player, "receiver-not-found", "%player%", targetName);
            return;
        }
        Mail sent = mailManager.deliverMail(player.getUniqueId(), player.getName(), ref.uuid(),
                content, List.of(), false);
        if (sent == null) {
            plugin.getMessages().send(player, "send-fail-inbox-full",
                    "%player%", ref.name(), "%max%", String.valueOf(mailManager.getMaxMailsPerPlayer()));
            return;
        }
        mailManager.markPlayerSent(player);
        plugin.getMessages().send(player, "send-success", "%player%", ref.name());
    }

    private boolean checkContent(Player player, String content) {
        if (content.isEmpty()) {
            plugin.getMessages().send(player, "compose-empty-content");
            return false;
        }
        int maxLen = mailManager.getMaxContentLength();
        if (content.length() > maxLen) {
            plugin.getMessages().send(player, "compose-content-too-long",
                    "%max%", String.valueOf(maxLen), "%length%", String.valueOf(content.length()));
            return false;
        }
        return true;
    }

    private void handleRead(Player player, long mailId) {
        Mail mail = mailManager.getMail(player.getUniqueId(), mailId);
        if (mail == null) {
            plugin.getMessages().send(player, "mail-not-found", "%id%", String.valueOf(mailId));
            return;
        }
        mailManager.markRead(player.getUniqueId(), mailId);

        plugin.getMessages().sendNoPrefix(player, "read-header");
        plugin.getMessages().sendNoPrefix(player, "read-title",
                "%id%", String.valueOf(mail.getId()), "%sender%", mail.getSenderName());
        plugin.getMessages().sendNoPrefix(player, "read-time", "%time%", Text.formatTime(mail.getSentAt()));
        for (String line : Text.wrapContent(mail.getContent(), 50, 30)) {
            player.sendMessage(line);
        }
        if (!mail.getAttachments().isEmpty()) {
            if (mail.hasUnclaimedAttachments()) {
                String raw = plugin.getMessages().raw("read-attach-hint",
                        "%count%", String.valueOf(mail.getAttachments().size()), "%id%", String.valueOf(mail.getId()));
                Component hint = Text.component(raw)
                        .clickEvent(ClickEvent.runCommand("/omail claim " + mail.getId()))
                        .hoverEvent(HoverEvent.showText(Text.component("&e点击领取附件")));
                player.sendMessage(hint);
            } else {
                player.sendMessage(Text.color("&7附件: 已领取（共 " + mail.getAttachments().size() + " 组物品）"));
            }
        }
        plugin.getMessages().sendNoPrefix(player, "read-header");
    }

    private void handleClaimAll(Player player) {
        int count = mailManager.claimAll(player);
        if (count > 0) {
            plugin.getMessages().send(player, "claim-all-success", "%count%", String.valueOf(count));
        } else {
            plugin.getMessages().send(player, "claim-all-none");
        }
    }

    private void sendClaimResult(Player player, MailManager.ClaimResult result, long mailId) {
        switch (result) {
            case SUCCESS -> plugin.getMessages().send(player, "claim-success", "%id%", String.valueOf(mailId));
            case NOT_FOUND -> plugin.getMessages().send(player, "mail-not-found", "%id%", String.valueOf(mailId));
            case NO_ATTACHMENTS -> plugin.getMessages().send(player, "claim-none");
            case INVENTORY_FULL -> plugin.getMessages().send(player, "claim-inventory-full");
        }
    }

    private void handleDelete(Player player, long mailId) {
        MailManager.DeleteResult result = mailManager.deleteMail(player.getUniqueId(), mailId, false);
        switch (result) {
            case SUCCESS -> plugin.getMessages().send(player, "delete-success", "%id%", String.valueOf(mailId));
            case HAS_ATTACHMENTS -> plugin.getMessages().send(player, "delete-has-attachments");
            case NOT_FOUND -> plugin.getMessages().send(player, "mail-not-found", "%id%", String.valueOf(mailId));
        }
    }

    private void handleNote(Player player, String[] args) {
        if (!player.hasPermission("optmail.note.use")) {
            plugin.getMessages().send(player, "no-permission");
            return;
        }
        if (args.length < 2 || args[1].equalsIgnoreCase("help") || args[1].equals("?")) {
            plugin.getMessages().sendList(player, "help-note");
            return;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list", "l" -> noteManager.sendNoteList(player, player.getUniqueId(), player.getName());
            case "clear" -> {
                int removed = noteManager.clearNotes(player.getUniqueId());
                if (removed > 0) {
                    plugin.getMessages().send(player, "note-clear-success", "%count%", String.valueOf(removed));
                } else {
                    plugin.getMessages().send(player, "note-clear-none");
                }
            }
            case "chat", "c", "text", "send", "聊天" -> {
                if (args.length < 4) {
                    plugin.getMessages().send(player, "note-usage");
                    return;
                }
                String content = String.join(" ", Arrays.copyOfRange(args, 3, args.length)).trim();
                noteManager.sendNote(player, player.getUniqueId(), player.getName(), NoteMessage.Type.CHAT,
                        args[2], content, noteManager.isAdminBypass(player));
            }
            case "screen", "s", "title", "actionbar", "屏幕" -> {
                if (args.length < 4) {
                    plugin.getMessages().send(player, "note-usage");
                    return;
                }
                String content = String.join(" ", Arrays.copyOfRange(args, 3, args.length)).trim();
                noteManager.sendNote(player, player.getUniqueId(), player.getName(), NoteMessage.Type.SCREEN,
                        args[2], content, noteManager.isAdminBypass(player));
            }
            default -> {
                if (args.length < 3) {
                    plugin.getMessages().send(player, "note-usage");
                    return;
                }
                String content = String.join(" ", Arrays.copyOfRange(args, 2, args.length)).trim();
                noteManager.sendNote(player, player.getUniqueId(), player.getName(), NoteMessage.Type.CHAT,
                        args[1], content, noteManager.isAdminBypass(player));
            }
        }
    }

    private Long parseLong(String text) {
        try {
            long value = Long.parseLong(text);
            return value > 0 ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private int parseIntOr(String text, int fallback) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                               @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("optmail.use")) {
            return List.of();
        }
        if (args.length == 1) {
            return filterStartsWith(SUB_COMMANDS, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("send") || sub.equals("compose") || sub.equals("write")) {
                List<String> names = new ArrayList<>();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    names.add(online.getName());
                }
                return filterStartsWith(names, args[1]);
            }
            if (sub.equals("claim")) {
                List<String> options = new ArrayList<>();
                options.add("all");
                if (sender instanceof Player player) {
                    appendMailIds(player, options);
                }
                return filterStartsWith(options, args[1]);
            }
            if (sub.equals("read") || sub.equals("delete") || sub.equals("inbox")) {
                List<String> options = new ArrayList<>();
                if (sender instanceof Player player && !sub.equals("inbox")) {
                    appendMailIds(player, options);
                }
                return filterStartsWith(options, args[1]);
            }
            if (sub.equals("note") || sub.equals("msg")) {
                if (!sender.hasPermission("optmail.note.use")) {
                    return List.of();
                }
                List<String> options = new ArrayList<>(List.of("chat", "screen", "list", "clear", "help"));
                options.addAll(mailManager.getKnownPlayerNames());
                return filterStartsWith(options, args[1]);
            }
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ((sub.equals("note") || sub.equals("msg")) && sender.hasPermission("optmail.note.use")) {
                String action = args[1].toLowerCase(Locale.ROOT);
                if (NOTE_TYPE_KEYWORDS.contains(action)) {
                    return filterStartsWith(mailManager.getKnownPlayerNames(), args[2]);
                }
            }
        }
        return List.of();
    }

    private void appendMailIds(Player player, List<String> options) {
        List<Mail> mails = mailManager.getMails(player.getUniqueId());
        int limit = Math.min(mails.size(), 15);
        for (int i = 0; i < limit; i++) {
            options.add(String.valueOf(mails.get(i).getId()));
        }
    }

    private List<String> filterStartsWith(List<String> source, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String item : source) {
            if (item.toLowerCase(Locale.ROOT).startsWith(lower)) {
                result.add(item);
            }
        }
        return result;
    }
}

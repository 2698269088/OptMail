package top.mcocet.optMail.command;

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class OptMailCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUB_COMMANDS = List.of(
            "help", "reload", "send", "sendall", "sendonline", "compose", "view", "delete", "clear", "note"
    );

    private static final List<String> NOTE_SECOND_KEYWORDS = List.of(
            "chat", "c", "send", "聊天", "screen", "s", "title", "actionbar", "屏幕", "view", "list", "clear"
    );

    private final OptMail plugin;
    private final MailManager mailManager;
    private final MailGui mailGui;
    private final ComposeManager composeManager;
    private final NoteManager noteManager;

    public OptMailCommand(OptMail plugin, MailManager mailManager, MailGui mailGui,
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
        if (!sender.hasPermission("optmail.admin")) {
            plugin.getMessages().send(sender, "no-permission");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            plugin.getMessages().sendList(sender, "help-admin");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("reload")) {
            plugin.reloadPlugin();
            plugin.getMessages().send(sender, "reload-success");
            return true;
        }

        if (!mailManager.isReady()) {
            plugin.getMessages().send(sender, "not-ready");
            return true;
        }

        switch (sub) {
            case "send" -> handleSend(sender, args);
            case "sendall" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(sender, "admin-sendall-usage");
                    return true;
                }
                String content = joinFrom(args, 1);
                if (!checkContent(sender, content)) {
                    return true;
                }
                int count = 0;
                String systemName = mailManager.getSystemSenderName();
                for (UUID uuid : mailManager.getAllKnownPlayerUuids()) {
                    Mail mail = mailManager.deliverMail(null, systemName, uuid, content, List.of(), true);
                    if (mail != null) {
                        count++;
                    }
                }
                plugin.getMessages().send(sender, "admin-sendall-success", "%count%", String.valueOf(count));
            }
            case "sendonline" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(sender, "admin-sendonline-usage");
                    return true;
                }
                String content = joinFrom(args, 1);
                if (!checkContent(sender, content)) {
                    return true;
                }
                int count = 0;
                String systemName = mailManager.getSystemSenderName();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    Mail mail = mailManager.deliverMail(null, systemName, online.getUniqueId(), content, List.of(), true);
                    if (mail != null) {
                        count++;
                    }
                }
                plugin.getMessages().send(sender, "admin-sendonline-success", "%count%", String.valueOf(count));
            }
            case "compose" -> {
                if (!(sender instanceof Player player)) {
                    plugin.getMessages().send(sender, "player-only");
                    return true;
                }
                String target = args.length >= 2 ? args[1] : null;
                composeManager.startCompose(player, target, true);
            }
            case "view" -> {
                if (!(sender instanceof Player player)) {
                    plugin.getMessages().send(sender, "player-only");
                    return true;
                }
                if (args.length < 2) {
                    plugin.getMessages().send(sender, "admin-view-usage");
                    return true;
                }
                MailManager.PlayerRef ref = mailManager.resolvePlayer(args[1]);
                if (ref == null) {
                    plugin.getMessages().send(sender, "player-not-found", "%player%", args[1]);
                    return true;
                }
                int page = 1;
                if (args.length >= 3) {
                    try {
                        page = Integer.parseInt(args[2]);
                    } catch (NumberFormatException ignored) {
                        page = 1;
                    }
                }
                mailGui.openInbox(player, ref.uuid(), ref.name(), true, page);
            }
            case "delete" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(sender, "admin-delete-usage");
                    return true;
                }
                Long id = parseLong(args[1]);
                if (id == null) {
                    plugin.getMessages().send(sender, "admin-delete-not-found", "%id%", args[1]);
                    return true;
                }
                if (mailManager.deleteGlobal(id)) {
                    plugin.getMessages().send(sender, "admin-delete-success", "%id%", String.valueOf(id));
                } else {
                    plugin.getMessages().send(sender, "admin-delete-not-found", "%id%", String.valueOf(id));
                }
            }
            case "clear" -> {
                if (args.length < 2) {
                    plugin.getMessages().send(sender, "admin-clear-usage");
                    return true;
                }
                MailManager.PlayerRef ref = mailManager.resolvePlayer(args[1]);
                if (ref == null) {
                    plugin.getMessages().send(sender, "player-not-found", "%player%", args[1]);
                    return true;
                }
                int removed = mailManager.clearMail(ref.uuid(), true);
                plugin.getMessages().send(sender, "admin-clear-success",
                        "%player%", ref.name(), "%count%", String.valueOf(removed));
            }
            case "note", "msg" -> handleAdminNote(sender, args);
            default -> plugin.getMessages().send(sender, "admin-unknown-subcommand");
        }
        return true;
    }

    private void handleSend(CommandSender sender, String[] args) {
        if (args.length < 3) {
            plugin.getMessages().send(sender, "admin-send-usage");
            return;
        }
        MailManager.PlayerRef ref = mailManager.resolvePlayer(args[1]);
        if (ref == null) {
            plugin.getMessages().send(sender, "receiver-not-found", "%player%", args[1]);
            return;
        }
        String content = joinFrom(args, 2);
        if (!checkContent(sender, content)) {
            return;
        }
        String systemName = mailManager.getSystemSenderName();
        Mail mail = mailManager.deliverMail(null, systemName, ref.uuid(), content, List.of(), true);
        if (mail == null) {
            plugin.getMessages().send(sender, "send-fail-inbox-full",
                    "%player%", ref.name(), "%max%", String.valueOf(mailManager.getMaxMailsPerPlayer()));
            return;
        }
        plugin.getMessages().send(sender, "admin-send-success",
                "%player%", ref.name(), "%id%", String.valueOf(mail.getId()));
    }

    private void handleAdminNote(CommandSender sender, String[] args) {
        if (args.length < 2) {
            plugin.getMessages().send(sender, "admin-note-usage");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        String senderName = noteManager.getSystemSenderName();
        switch (action) {
            case "chat", "c", "send", "聊天" -> {
                if (args.length < 4) {
                    plugin.getMessages().send(sender, "admin-note-usage");
                    return;
                }
                noteManager.sendNote(sender, null, senderName, NoteMessage.Type.CHAT,
                        args[2], joinFrom(args, 3), true);
            }
            case "screen", "s", "title", "actionbar", "屏幕" -> {
                if (args.length < 4) {
                    plugin.getMessages().send(sender, "admin-note-usage");
                    return;
                }
                noteManager.sendNote(sender, null, senderName, NoteMessage.Type.SCREEN,
                        args[2], joinFrom(args, 3), true);
            }
            case "view", "list" -> {
                if (args.length < 3) {
                    plugin.getMessages().send(sender, "admin-note-usage");
                    return;
                }
                MailManager.PlayerRef ref = mailManager.resolvePlayer(args[2]);
                if (ref == null) {
                    plugin.getMessages().send(sender, "player-not-found", "%player%", args[2]);
                    return;
                }
                noteManager.sendNoteList(sender, ref.uuid(), ref.name());
            }
            case "clear" -> {
                if (args.length < 3) {
                    plugin.getMessages().send(sender, "admin-note-usage");
                    return;
                }
                MailManager.PlayerRef ref = mailManager.resolvePlayer(args[2]);
                if (ref == null) {
                    plugin.getMessages().send(sender, "player-not-found", "%player%", args[2]);
                    return;
                }
                int removed = noteManager.clearNotes(ref.uuid());
                plugin.getMessages().send(sender, "admin-note-clear-success",
                        "%player%", ref.name(), "%count%", String.valueOf(removed));
            }
            default -> {
                if (args.length < 3) {
                    plugin.getMessages().send(sender, "admin-note-usage");
                    return;
                }
                noteManager.sendNote(sender, null, senderName, NoteMessage.Type.CHAT,
                        args[1], joinFrom(args, 2), true);
            }
        }
    }

    private boolean checkContent(CommandSender sender, String content) {
        if (content.isEmpty()) {
            plugin.getMessages().send(sender, "compose-empty-content");
            return false;
        }
        int maxLen = mailManager.getMaxContentLength();
        if (content.length() > maxLen) {
            plugin.getMessages().send(sender, "compose-content-too-long",
                    "%max%", String.valueOf(maxLen), "%length%", String.valueOf(content.length()));
            return false;
        }
        return true;
    }

    private String joinFrom(String[] args, int startIndex) {
        return String.join(" ", Arrays.copyOfRange(args, startIndex, args.length)).trim();
    }

    private Long parseLong(String text) {
        try {
            long value = Long.parseLong(text);
            return value > 0 ? value : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                               @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("optmail.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return filterStartsWith(SUB_COMMANDS, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("send") || sub.equals("compose") || sub.equals("view") || sub.equals("clear")) {
                List<String> names = new ArrayList<>();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    names.add(online.getName());
                }
                return filterStartsWith(names, args[1]);
            }
            if (sub.equals("note") || sub.equals("msg")) {
                List<String> options = new ArrayList<>(List.of("chat", "screen", "view", "clear"));
                options.addAll(mailManager.getKnownPlayerNames());
                return filterStartsWith(options, args[1]);
            }
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ((sub.equals("note") || sub.equals("msg"))
                    && NOTE_SECOND_KEYWORDS.contains(args[1].toLowerCase(Locale.ROOT))) {
                return filterStartsWith(mailManager.getKnownPlayerNames(), args[2]);
            }
        }
        return List.of();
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

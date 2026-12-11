package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** /phone, /text, /reply and /call. */
public final class PhoneCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = List.of("help", "camera", "gallery", "accept", "decline", "hangup", "cancel");

    private final PocketPhone plugin;

    public PhoneCommand(PocketPhone plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (cmd.equals("phone") && args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("pocketphone.admin")) {
                sender.sendMessage(Msg.msg("Only admins can reload PocketPhone.", Msg.RED));
                return true;
            }
            plugin.reload();
            sender.sendMessage(Msg.msg("config.yml reloaded. Any problems are listed in the console.", Msg.GREEN));
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage(Msg.msg("Only players have phones.", Msg.RED));
            return true;
        }
        if (!p.hasPermission("pocketphone.use")) {
            p.sendMessage(Msg.msg("You don't have permission to use a phone.", Msg.RED));
            return true;
        }

        switch (cmd) {
            case "phone" -> phone(p, label, args);
            case "text" -> text(p, label, args);
            case "reply" -> reply(p, args);
            case "call" -> call(p, label, args);
            default -> { }
        }
        return true;
    }

    private void phone(Player p, String label, String[] args) {
        if (args.length == 0) {
            plugin.menu().pressed(p);
            return;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "cancel" -> {
                if (plugin.texting().cancelTyping(p)) p.sendMessage(Msg.msg("Text cancelled. Your chat goes to everyone again.", NamedTextColor.GRAY));
                else p.sendMessage(Msg.msg("You weren't typing a text.", NamedTextColor.GRAY));
            }
            case "accept", "answer" -> plugin.calls().accept(p);
            case "decline" -> plugin.calls().decline(p);
            case "hangup", "end" -> plugin.calls().hangUp(p);
            case "camera" -> plugin.camera().open(p);
            case "gallery" -> plugin.menu().openGallery(p, 0, null);
            case "photo" -> {
                Integer id = number(p, args);
                if (id == null) return;
                if (!plugin.photos().has(p.getUniqueId(), id)) {
                    p.sendMessage(Msg.msg("That photo isn't in your Gallery.", Msg.RED));
                    return;
                }
                plugin.photos().give(p, id, true);
            }
            case "sendphoto" -> {
                Integer id = number(p, args);
                if (id == null) return;
                if (!plugin.photos().has(p.getUniqueId(), id)) {
                    p.sendMessage(Msg.msg("That photo isn't in your Gallery.", Msg.RED));
                    return;
                }
                plugin.menu().openContacts(p, 0, id);
            }
            case "photofor" -> {
                Player to = args.length >= 2 ? online(p, args[1]) : null;
                if (to == null) {
                    if (args.length < 2) p.sendMessage(Msg.msg("Usage: /" + label + " photofor <player>", Msg.RED));
                    return;
                }
                plugin.menu().openGallery(p, 0, to.getUniqueId());
            }
            default -> help(p, label);
        }
    }

    private void help(Player p, String label) {
        int slot = plugin.settings().slot;
        p.sendMessage(Msg.msg("How to use your phone", Msg.LIGHT));
        line(p, "Press " + slot, "open your phone (it's in hotbar slot " + slot + ")");
        line(p, "/" + label, "open your phone too");
        line(p, "/text <player> [message]", "text someone who is online");
        line(p, "/reply [message]", "answer the last person who texted you");
        line(p, "/call <player>", "call someone (a voice call if you both have Simple Voice Chat)");
        line(p, "/" + label + " accept | decline | hangup", "answer or end a call");
        line(p, "/" + label + " camera", "take a photo (press " + slot + " or left-click to shoot)");
        line(p, "/" + label + " gallery", "your photos");
        line(p, "/" + label + " cancel", "stop typing a text");
        if (p.hasPermission("pocketphone.admin")) line(p, "/" + label + " reload", "reload config.yml");
    }

    private void text(Player p, String label, String[] args) {
        if (args.length == 0) {
            p.sendMessage(Msg.msg("Usage: /" + label + " <player> [message]  (or press " + plugin.settings().slot + " and open Contacts)", Msg.RED));
            return;
        }
        Player to = online(p, args[0]);
        if (to == null) return;
        if (args.length == 1) {
            plugin.texting().open(p, to.getUniqueId());
            return;
        }
        plugin.texting().send(p, to, String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
    }

    private void reply(Player p, String[] args) {
        PhoneData.Profile me = plugin.data().profile(p.getUniqueId(), p.getName());
        if (me.lastTexter == null) {
            p.sendMessage(Msg.msg("Nobody has texted you yet.", NamedTextColor.GRAY));
            return;
        }
        Player to = Bukkit.getPlayer(me.lastTexter);
        if (args.length == 0 || to == null) {
            plugin.texting().open(p, me.lastTexter); // shows the chat (and says if they're offline)
            return;
        }
        plugin.texting().send(p, to, String.join(" ", args));
    }

    private void call(Player p, String label, String[] args) {
        if (args.length == 0) {
            p.sendMessage(Msg.msg("Usage: /" + label + " <player>  (or press " + plugin.settings().slot + " and open Contacts)", Msg.RED));
            return;
        }
        Player to = online(p, args[0]);
        if (to != null) plugin.calls().call(p, to);
    }

    /** An online player this player can see, or null (and a message). */
    private static Player online(Player p, String name) {
        Player to = Bukkit.getPlayerExact(name);
        if (to == null) to = Bukkit.getPlayer(name);
        if (to == null || !p.canSee(to)) {
            p.sendMessage(Msg.msg(name + " isn't online. You can only reach players who are online.", Msg.RED));
            return null;
        }
        return to;
    }

    private static Integer number(Player p, String[] args) {
        if (args.length < 2) {
            p.sendMessage(Msg.msg("Which photo? Add its number.", Msg.RED));
            return null;
        }
        try {
            return Integer.parseInt(args[1].replace("#", ""));
        } catch (NumberFormatException ex) {
            p.sendMessage(Msg.msg("'" + args[1] + "' isn't a photo number.", Msg.RED));
            return null;
        }
    }

    private static void line(Player p, String what, String does) {
        p.sendMessage(Component.text("  " + what, NamedTextColor.YELLOW).append(Component.text("  " + does, NamedTextColor.GRAY)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (args.length != 1) return out;
        String start = args[0].toLowerCase(Locale.ROOT);
        if (cmd.equals("phone")) {
            List<String> subs = new ArrayList<>(SUBS);
            if (sender.hasPermission("pocketphone.admin")) subs.add("reload");
            for (String s : subs) if (s.startsWith(start)) out.add(s);
        } else if (cmd.equals("text") || cmd.equals("call")) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.equals(sender)) continue;
                if (sender instanceof Player p && !p.canSee(o)) continue;
                if (o.getName().toLowerCase(Locale.ROOT).startsWith(start)) out.add(o.getName());
            }
        }
        return out;
    }
}

package com.pocketphone;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Sending texts and photos, showing a conversation in chat and "type your text in chat" mode. */
public final class Texting implements Listener {

    /** A player who is typing a text to someone. */
    private record Typing(UUID target, String name, long until) {}

    private final PocketPhone plugin;
    private final Map<UUID, Typing> typing = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSent = new HashMap<>();

    public Texting(PocketPhone plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ who can reach whom

    /** Why `from` can't text, call or send a photo to `to`, or null if they can. */
    public String blockReason(Player from, Player to) {
        if (from.getUniqueId().equals(to.getUniqueId())) return "You can't do that to yourself.";
        PhoneData data = plugin.data();
        PhoneData.Profile fp = data.profile(from.getUniqueId(), from.getName());
        PhoneData.Profile tp = data.profile(to.getUniqueId(), to.getName());
        if (fp.blocked.contains(to.getUniqueId())) return "You blocked " + to.getName() + ". Unblock them first (in their contact card).";
        if (tp.blocked.contains(from.getUniqueId())) return to.getName() + " isn't taking texts or calls from you.";
        if (tp.dnd) return to.getName() + " has Do Not Disturb on. Try again later.";
        return null;
    }

    private boolean cooldown(Player from) {
        long now = System.currentTimeMillis();
        Long last = lastSent.get(from.getUniqueId());
        if (last != null && now - last < plugin.settings().cooldownMillis) {
            from.sendMessage(Msg.msg("Slow down! Wait a moment before your next text.", Msg.RED));
            return false;
        }
        lastSent.put(from.getUniqueId(), now);
        return true;
    }

    // ------------------------------------------------------------------ sending

    /** Sends a text from one online player to another. Tells the sender why if it can't. */
    public boolean send(Player from, Player to, String raw) {
        Settings s = plugin.settings();
        String text = clean(raw);
        if (text.isEmpty()) {
            from.sendMessage(Msg.msg("Your text is empty.", Msg.RED));
            return false;
        }
        if (text.length() > s.maxLength) {
            from.sendMessage(Msg.msg("A text can have at most " + s.maxLength + " letters (yours has " + text.length() + ").", Msg.RED));
            return false;
        }
        String why = blockReason(from, to);
        if (why != null) {
            from.sendMessage(Msg.msg(why, Msg.RED));
            return false;
        }
        if (!cooldown(from)) return false;

        plugin.data().add(from.getUniqueId(), to.getUniqueId(), text);
        delivered(from, to, Component.text(text, NamedTextColor.WHITE), Component.text(text, NamedTextColor.WHITE), "New text from ");
        if (s.logToConsole) plugin.getLogger().info("[Text] " + from.getName() + " -> " + to.getName() + ": " + text);
        return true;
    }

    /** Sends a photo from the sender's gallery. It goes into the receiver's gallery too. */
    public boolean sendPhoto(Player from, Player to, int photoId) {
        if (!plugin.settings().cameraEnabled) {
            from.sendMessage(Msg.msg("Photos are turned off on this server.", Msg.RED));
            return false;
        }
        if (!plugin.photos().has(from.getUniqueId(), photoId)) {
            from.sendMessage(Msg.msg("You don't have that photo anymore.", Msg.RED));
            return false;
        }
        String why = blockReason(from, to);
        if (why != null) {
            from.sendMessage(Msg.msg(why, Msg.RED));
            return false;
        }
        if (!cooldown(from)) return false;

        PhoneData data = plugin.data();
        data.addToGallery(to.getUniqueId(), photoId);
        data.add(from.getUniqueId(), to.getUniqueId(), PhoneData.PHOTO + photoId);
        delivered(from, to, photoLine(photoId, "Photo #" + photoId), photoLine(photoId, "sent you photo #" + photoId), "New photo from ");
        if (plugin.settings().logToConsole) plugin.getLogger().info("[Text] " + from.getName() + " -> " + to.getName() + ": photo #" + photoId);
        return true;
    }

    /** "◉ Photo #12 [View]" */
    private static Component photoLine(int photoId, String label) {
        return Component.text("◉ " + label + " ", Msg.GREEN)
                .append(Msg.button("[View]", Msg.BLUE, "/phone photo " + photoId, "Get a copy of the photo to hold"));
    }

    /** Tells both players, rings the receiver and updates their phones. */
    private void delivered(Player from, Player to, Component senderBody, Component receiverBody, String banner) {
        PhoneData data = plugin.data();
        data.markRead(from.getUniqueId(), to.getUniqueId()); // replying reads their texts
        Typing t = typing.get(from.getUniqueId());
        if (t != null && t.target().equals(to.getUniqueId())) typing.remove(from.getUniqueId(), t);

        from.sendMessage(Component.text("☎ ", Msg.BLUE)
                .append(Component.text("To " + to.getName() + ": ", NamedTextColor.GRAY))
                .append(senderBody));
        from.playSound(from.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 1.8f);
        plugin.phones().refresh(from);

        to.sendMessage(Component.text("☎ ", Msg.BLUE)
                .append(Component.text(from.getName(), Msg.LIGHT).decoration(TextDecoration.BOLD, true))
                .append(Component.text(": ", NamedTextColor.GRAY))
                .append(receiverBody)
                .append(Component.text("  "))
                .append(Msg.button("[Reply]", Msg.GREEN, "/text " + from.getName(), "Text " + from.getName() + " back")));
        if (plugin.settings().actionBar) {
            to.sendActionBar(Component.text("☎ ", Msg.BLUE).append(Component.text(banner, NamedTextColor.WHITE))
                    .append(Component.text(from.getName(), Msg.LIGHT).decoration(TextDecoration.BOLD, true)));
        }
        data.profile(to.getUniqueId(), to.getName()).ringtone.play(plugin, to);
        plugin.phones().refresh(to);
    }

    /** Takes out color codes and invisible characters, and trims the ends. */
    private static String clean(String raw) {
        if (raw == null) return "";
        return raw.replace("§", "").replaceAll("\\p{Cntrl}", "").trim();
    }

    // ------------------------------------------------------------------ opening a conversation

    /**
     * Shows the conversation with someone in chat and, if they're online, waits for the player to type a text
     * (with one-click quick replies, a photo and a call button). Their texts count as read.
     */
    public void open(Player p, UUID other) {
        PhoneData data = plugin.data();
        String name = data.name(other);
        Player target = Bukkit.getPlayer(other);
        data.markRead(p.getUniqueId(), other);
        plugin.phones().refresh(p);

        p.sendMessage(Component.empty());
        p.sendMessage(Component.text("☎ ─────── ", Msg.BLUE)
                .append(Component.text(name, Msg.LIGHT).decoration(TextDecoration.BOLD, true))
                .append(target != null ? Component.text("  ● online", Msg.GREEN) : Component.text("  ● offline", NamedTextColor.DARK_GRAY))
                .append(Component.text(" ───────", Msg.BLUE)));
        List<PhoneData.Text> chat = data.chat(p.getUniqueId(), other);
        int shown = plugin.settings().shownInChat;
        if (chat.isEmpty()) {
            p.sendMessage(Component.text("  No texts yet. Say hi!", NamedTextColor.GRAY));
        } else {
            for (int i = Math.max(0, chat.size() - shown); i < chat.size(); i++) {
                PhoneData.Text t = chat.get(i);
                boolean mine = t.from().equals(p.getUniqueId());
                int photo = t.photoId();
                Component body = photo >= 0 ? photoLine(photo, "Photo #" + photo) : Component.text(t.text(), NamedTextColor.WHITE);
                p.sendMessage(Component.text("  ")
                        .append(Component.text(mine ? "You" : name, mine ? Msg.BLUE : Msg.LIGHT).decoration(TextDecoration.BOLD, true))
                        .append(Component.text(": ", NamedTextColor.GRAY))
                        .append(body)
                        .append(Component.text("  " + Msg.ago(t.time()), NamedTextColor.DARK_GRAY)));
            }
        }

        if (target == null) {
            p.sendMessage(Msg.msg(name + " is offline. You can only text players who are online.", Msg.RED));
            return;
        }
        startTyping(p, other, target.getName());
    }

    /** "Type your text in chat now": the next chat message goes to that player as a text instead. */
    private void startTyping(Player p, UUID target, String name) {
        Settings s = plugin.settings();
        Typing t = new Typing(target, name, System.currentTimeMillis() + s.typingTimeout * 1000L);
        typing.put(p.getUniqueId(), t);

        p.sendMessage(Component.text("  ✎ Type your text in chat now", NamedTextColor.YELLOW)
                .append(Component.text(" (only " + name + " sees it)", NamedTextColor.GRAY)));
        Component quick = Component.text("  ");
        for (String reply : s.quickReplies) {
            quick = quick.append(Component.text("[" + reply + "]", Msg.BLUE)
                            .clickEvent(ClickEvent.runCommand("/text " + name + " " + reply))
                            .hoverEvent(HoverEvent.showText(Component.text("Send \"" + reply + "\" to " + name, Msg.BLUE))))
                    .append(Component.text(" "));
        }
        p.sendMessage(quick);
        Component actions = Component.text("  ");
        if (s.cameraEnabled) {
            actions = actions.append(Msg.button("[◉ Send a photo]", Msg.GREEN, "/phone photofor " + name, "Pick a photo from your Gallery for " + name))
                    .append(Component.text(" "));
        }
        if (s.callsEnabled) {
            actions = actions.append(Msg.button("[☏ Call]", Msg.GREEN, "/call " + name, "Call " + name))
                    .append(Component.text(" "));
        }
        actions = actions.append(Msg.button("[✖ Cancel]", Msg.RED, "/phone cancel", "Stop typing: your next chat message goes to everyone again"));
        p.sendMessage(actions);
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.6f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (typing.remove(p.getUniqueId(), t) && p.isOnline()) {
                p.sendMessage(Msg.msg("You took too long, so your text to " + name + " was cancelled.", NamedTextColor.GRAY));
            }
        }, s.typingTimeout * 20L);
    }

    /** Stops "type your text in chat" mode. False if the player wasn't typing. */
    public boolean cancelTyping(Player p) {
        return typing.remove(p.getUniqueId()) != null;
    }

    /**
     * While typing a text, the next chat message becomes the text. During a call, chat goes only to the other
     * player. Either way nobody else sees it.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        Typing t = typing.get(p.getUniqueId());
        if (t != null && System.currentTimeMillis() > t.until()) {
            typing.remove(p.getUniqueId(), t);
            t = null;
        }
        if (t != null) {
            e.setCancelled(true);
            typing.remove(p.getUniqueId(), t);
            String text = PlainTextComponentSerializer.plainText().serialize(e.message());
            Typing typed = t;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                if (text.trim().equalsIgnoreCase("cancel")) {
                    p.sendMessage(Msg.msg("Text cancelled.", NamedTextColor.GRAY));
                    return;
                }
                Player to = Bukkit.getPlayer(typed.target());
                if (to == null) {
                    p.sendMessage(Msg.msg(typed.name() + " went offline, so your text wasn't sent.", Msg.RED));
                    return;
                }
                send(p, to, text);
            });
            return;
        }
        if (plugin.calls().talking(p.getUniqueId())) {
            e.setCancelled(true);
            String text = PlainTextComponentSerializer.plainText().serialize(e.message());
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) plugin.calls().talk(p, text);
            });
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        typing.remove(e.getPlayer().getUniqueId());
        lastSent.remove(e.getPlayer().getUniqueId());
    }
}

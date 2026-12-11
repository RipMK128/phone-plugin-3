package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phone calls. The other player's phone rings (their ringtone, a title and Accept / Decline buttons). Once they
 * answer, the two are on a private line: everything either of them types in chat goes only to the other, with a
 * call timer above the hotbar, until one of them hangs up. Unanswered calls show up as missed calls.
 */
public final class Calls implements Listener {

    private enum End { HUNG_UP, DECLINED, CANCELLED, MISSED, LEFT }

    public static final class Call {
        public final UUID caller;
        public final UUID callee;
        public final String callerName;
        public final String calleeName;
        volatile boolean connected;
        /** A voice call (Simple Voice Chat) instead of a text line. */
        volatile boolean voice;
        long connectedAt;
        int rings;
        BukkitTask task;

        Call(UUID caller, UUID callee, String callerName, String calleeName) {
            this.caller = caller;
            this.callee = callee;
            this.callerName = callerName;
            this.calleeName = calleeName;
        }

        public boolean connected() {
            return connected;
        }

        public boolean voice() {
            return voice;
        }

        public boolean isCaller(UUID me) {
            return me.equals(caller);
        }

        public UUID other(UUID me) {
            return me.equals(caller) ? callee : caller;
        }

        public String otherName(UUID me) {
            return me.equals(caller) ? calleeName : callerName;
        }

        /** How long the call has been connected. */
        public int seconds() {
            return connected ? (int) ((System.currentTimeMillis() - connectedAt) / 1000) : 0;
        }
    }

    private final PocketPhone plugin;
    /** Both players of a call point to the same Call. Read from the chat thread too, so it's concurrent. */
    private final Map<UUID, Call> calls = new ConcurrentHashMap<>();

    public Calls(PocketPhone plugin) {
        this.plugin = plugin;
    }

    public Call get(UUID id) {
        return calls.get(id);
    }

    /** True while the player is in a connected text call (their chat goes only to the other player). */
    public boolean talking(UUID id) {
        Call c = calls.get(id);
        return c != null && c.connected && !c.voice;
    }

    // ------------------------------------------------------------------ starting a call

    public void call(Player from, Player to) {
        Settings s = plugin.settings();
        if (!s.callsEnabled) {
            from.sendMessage(Msg.msg("Calls are turned off on this server.", Msg.RED));
            return;
        }
        if (calls.containsKey(from.getUniqueId())) {
            from.sendMessage(Msg.msg("You're already in a call. Hang up first.", Msg.RED));
            return;
        }
        String why = plugin.texting().blockReason(from, to);
        if (why != null) {
            from.sendMessage(Msg.msg(why, Msg.RED));
            return;
        }
        if (calls.containsKey(to.getUniqueId())) {
            from.sendMessage(Msg.msg(to.getName() + " is busy on another call. Try again later.", Msg.RED));
            return;
        }

        Call c = new Call(from.getUniqueId(), to.getUniqueId(), from.getName(), to.getName());
        calls.put(c.caller, c);
        calls.put(c.callee, c);

        from.sendMessage(Msg.msg(Component.text("☏ Calling " + to.getName() + "... ", Msg.LIGHT)
                .append(Msg.button("[Hang up]", Msg.RED, "/phone hangup", "Cancel the call"))));
        to.sendMessage(Component.empty());
        to.sendMessage(Msg.msg(Component.text("☏ " + from.getName(), Msg.LIGHT).decoration(TextDecoration.BOLD, true)
                .append(Component.text(" is calling you!  ", Msg.GREEN))
                .append(Msg.button("[Accept]", Msg.GREEN, "/phone accept", "Answer the call"))
                .append(Component.text("  "))
                .append(Msg.button("[Decline]", Msg.RED, "/phone decline", "Don't answer"))));

        PhoneData.Profile tp = plugin.data().profile(to.getUniqueId(), to.getName());
        int maxRings = Math.max(1, (s.ringTime + 1) / 2);
        int slot = s.slot;
        c.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (c.connected) return;
            if (c.rings >= maxRings) {
                end(c, End.MISSED, null);
                return;
            }
            c.rings++;
            Player callee = Bukkit.getPlayer(c.callee);
            Player caller = Bukkit.getPlayer(c.caller);
            if (callee != null) {
                tp.ringtone.play(plugin, callee);
                callee.showTitle(Title.title(Component.text("☏ Incoming call", Msg.GREEN).decoration(TextDecoration.BOLD, true),
                        Component.text(c.callerName + "  ·  press " + slot + " to answer", NamedTextColor.WHITE),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(2200), Duration.ofMillis(200))));
            }
            if (caller != null) {
                caller.sendActionBar(Component.text("☏ Calling " + c.calleeName + "...", Msg.LIGHT));
                caller.playSound(caller.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 1.0f);
            }
        }, 0L, 40L);

        plugin.menu().callChanged(from);
        plugin.menu().callChanged(to);
    }

    // ------------------------------------------------------------------ answering and hanging up

    public void accept(Player p) {
        Call c = calls.get(p.getUniqueId());
        if (c == null || c.connected || !c.callee.equals(p.getUniqueId())) {
            p.sendMessage(Msg.msg("Nobody is calling you.", NamedTextColor.GRAY));
            return;
        }
        Player caller = Bukkit.getPlayer(c.caller);
        if (caller == null) {
            end(c, End.LEFT, null);
            return;
        }
        if (c.task != null) c.task.cancel();

        // a voice call if the server has Simple Voice Chat and both players have the mod; otherwise a text call
        Settings s = plugin.settings();
        Voice voice = plugin.voice();
        boolean voiceOn = s.callsEnabled && s.voiceCalls && voice.available();
        c.voice = voiceOn && voice.ready(c.caller) && voice.ready(c.callee) && voice.connect(c.caller, c.callee);

        c.connectedAt = System.currentTimeMillis();
        c.connected = true;
        p.clearTitle();
        for (Player pl : new Player[]{p, caller}) {
            String other = c.otherName(pl.getUniqueId());
            Component how = c.voice
                    ? Component.text("♪ Voice call with " + other + "! ", Msg.GREEN)
                            .append(Component.text("Talk into your microphone. People next to you can still hear you. ", NamedTextColor.GRAY))
                    : Component.text("☏ Connected with " + other + "! ", Msg.GREEN)
                            .append(Component.text("Everything you type in chat now goes only to " + other + ". ", NamedTextColor.GRAY));
            pl.sendMessage(Msg.msg(how.append(Msg.button("[Hang up]", Msg.RED, "/phone hangup", "End the call"))));
            if (!c.voice && voiceOn) {
                String why;
                if (!voice.ready(pl.getUniqueId())) {
                    why = "No voice: your Simple Voice Chat mod isn't connected (or you don't have it), so this is a text call.";
                } else if (!voice.ready(c.other(pl.getUniqueId()))) {
                    why = "No voice: " + other + " doesn't have the Simple Voice Chat mod connected, so this is a text call.";
                } else {
                    why = "No voice: the voice line couldn't be set up, so this is a text call.";
                }
                pl.sendMessage(Msg.msg(why, NamedTextColor.GRAY));
            }
            pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.5f);
        }
        int slot = s.slot;
        String kind = c.voice ? "♪ voice call" : "your chat goes only to them";
        c.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (UUID id : new UUID[]{c.caller, c.callee}) {
                Player pl = Bukkit.getPlayer(id);
                if (pl == null) continue;
                pl.sendActionBar(Component.text("☏ ", Msg.BLUE)
                        .append(Component.text(c.otherName(id), Msg.LIGHT).decoration(TextDecoration.BOLD, true))
                        .append(Component.text("  " + Msg.clock(c.seconds()), Msg.GREEN))
                        .append(Component.text("   ·   " + kind + "   ·   " + slot + ": call screen", NamedTextColor.GRAY)));
            }
        }, 0L, 20L);
        plugin.menu().callChanged(p);
        plugin.menu().callChanged(caller);
    }

    /** The person being called says no (or, for anyone else, the same as hanging up). */
    public void decline(Player p) {
        Call c = calls.get(p.getUniqueId());
        if (c == null) {
            p.sendMessage(Msg.msg("Nobody is calling you.", NamedTextColor.GRAY));
            return;
        }
        if (!c.connected && c.callee.equals(p.getUniqueId())) end(c, End.DECLINED, p);
        else hangUp(p);
    }

    public void hangUp(Player p) {
        Call c = calls.get(p.getUniqueId());
        if (c == null) {
            p.sendMessage(Msg.msg("You're not in a call.", NamedTextColor.GRAY));
            return;
        }
        if (c.connected) end(c, End.HUNG_UP, p);
        else if (c.isCaller(p.getUniqueId())) end(c, End.CANCELLED, p);
        else end(c, End.DECLINED, p);
    }

    private void end(Call c, End why, Player by) {
        boolean wasConnected = c.connected;
        boolean wasVoice = c.voice;
        c.connected = false;
        c.voice = false;
        calls.remove(c.caller, c);
        calls.remove(c.callee, c);
        if (c.task != null) c.task.cancel();
        if (wasVoice) {
            // off the voice line, back into the voice groups they were in before
            plugin.voice().disconnect(c.caller);
            plugin.voice().disconnect(c.callee);
        }

        PhoneData data = plugin.data();
        long now = System.currentTimeMillis();
        Player caller = Bukkit.getPlayer(c.caller);
        Player callee = Bukkit.getPlayer(c.callee);
        if (callee != null) callee.clearTitle();
        String byName = by == null ? null : by.getName();

        if (wasConnected) {
            int secs = (int) ((now - c.connectedAt) / 1000);
            data.logCall(c.caller, new PhoneData.CallLog(c.callee, now, PhoneData.CallType.OUTGOING, secs));
            data.logCall(c.callee, new PhoneData.CallLog(c.caller, now, PhoneData.CallType.INCOMING, secs));
            for (Player pl : new Player[]{caller, callee}) {
                if (pl == null || (why == End.LEFT && pl.equals(by))) continue;
                String other = c.otherName(pl.getUniqueId());
                String how = why == End.LEFT ? other + " left the game. "
                        : by != null && by.equals(pl) ? "You hung up. " : other + " hung up. ";
                pl.sendMessage(Msg.msg(Component.text("☏ " + how, NamedTextColor.GRAY)
                        .append(Component.text("Call with " + other + " ended (" + Msg.clock(secs) + ")."
                                + (wasVoice ? "" : " Your chat goes to everyone again."), NamedTextColor.GRAY))));
            }
        } else if (why == End.DECLINED) {
            data.logCall(c.caller, new PhoneData.CallLog(c.callee, now, PhoneData.CallType.NO_ANSWER, 0));
            data.logCall(c.callee, new PhoneData.CallLog(c.caller, now, PhoneData.CallType.DECLINED, 0));
            if (caller != null) caller.sendMessage(Msg.msg("☏ " + c.calleeName + " declined your call.", Msg.RED));
            if (callee != null) callee.sendMessage(Msg.msg("☏ You declined " + c.callerName + "'s call.", NamedTextColor.GRAY));
        } else {
            // cancelled, not answered in time, or someone left before it was answered
            data.logCall(c.caller, new PhoneData.CallLog(c.callee, now, PhoneData.CallType.NO_ANSWER, 0));
            data.logCall(c.callee, new PhoneData.CallLog(c.caller, now, PhoneData.CallType.MISSED, 0));
            boolean callerLeft = why == End.LEFT && by != null && by.getUniqueId().equals(c.caller);
            boolean calleeLeft = why == End.LEFT && by != null && by.getUniqueId().equals(c.callee);
            if (callerLeft) caller = null;
            if (calleeLeft) callee = null;
            if (caller != null) {
                String msg = why == End.CANCELLED ? "☏ Call cancelled."
                        : why == End.LEFT ? "☏ " + c.calleeName + " left the game."
                        : "☏ " + c.calleeName + " didn't answer.";
                caller.sendMessage(Msg.msg(msg, NamedTextColor.GRAY));
            }
            if (callee != null) {
                callee.sendMessage(Msg.msg(Component.text("☏ Missed call from " + c.callerName + "  ", Msg.RED)
                        .append(Msg.button("[Call back]", Msg.GREEN, "/call " + c.callerName, "Call " + c.callerName))));
            }
        }
        for (Player pl : new Player[]{caller, callee}) {
            if (pl == null || (why == End.LEFT && pl.equals(by))) continue;
            pl.sendActionBar(Component.empty());
            pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.5f);
            plugin.menu().callChanged(pl);
        }
        if (plugin.settings().logToConsole && byName != null && wasConnected) {
            plugin.getLogger().info("[Call] " + c.callerName + " <-> " + c.calleeName + " ended by " + byName);
        }
    }

    // ------------------------------------------------------------------ talking

    /** A chat message said during a call (on the main thread). It only goes to the other player. */
    public void talk(Player p, String raw) {
        Call c = calls.get(p.getUniqueId());
        if (c == null || !c.connected) {
            p.sendMessage(Msg.msg("The call ended, so that wasn't sent.", NamedTextColor.GRAY));
            return;
        }
        String text = raw == null ? "" : raw.replace("§", "").trim();
        if (text.isEmpty()) return;
        Player other = Bukkit.getPlayer(c.other(p.getUniqueId()));
        if (other == null) return;
        other.sendMessage(Component.text("☏ ", Msg.BLUE)
                .append(Component.text(p.getName(), Msg.LIGHT).decoration(TextDecoration.BOLD, true))
                .append(Component.text(": ", NamedTextColor.GRAY))
                .append(Component.text(text, NamedTextColor.WHITE)));
        p.sendMessage(Component.text("☏ ", Msg.BLUE)
                .append(Component.text("You", Msg.BLUE).decoration(TextDecoration.BOLD, true))
                .append(Component.text(": ", NamedTextColor.GRAY))
                .append(Component.text(text, NamedTextColor.WHITE)));
        other.playSound(other.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 1.6f);
        if (plugin.settings().logToConsole) plugin.getLogger().info("[Call] " + p.getName() + " -> " + other.getName() + ": " + text);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Call c = calls.get(e.getPlayer().getUniqueId());
        if (c != null) end(c, End.LEFT, e.getPlayer());
    }

    /** Ends every call quietly (the plugin is turning off). */
    public void endAll() {
        Set<Call> all = new HashSet<>(calls.values());
        for (Call c : all) {
            if (c.task != null) c.task.cancel();
            if (c.voice) {
                plugin.voice().disconnect(c.caller);
                plugin.voice().disconnect(c.callee);
            }
        }
        calls.clear();
    }
}

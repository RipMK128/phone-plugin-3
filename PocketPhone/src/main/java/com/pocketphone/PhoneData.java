package com.pocketphone;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Every conversation, photo, call and player's phone settings, saved in plugins/PocketPhone/phones.yml
 * (the pictures themselves are in plugins/PocketPhone/photos). Only used on the main server thread.
 */
public final class PhoneData {

    /** Texts that hold a photo start with this. Players can't type §, so it can't be faked. */
    public static final String PHOTO = "§photo:";

    /** One text (or a sent photo). */
    public record Text(UUID from, long time, String text) {
        /** The photo id if this text is a photo, otherwise -1. */
        public int photoId() {
            if (!text.startsWith(PHOTO)) return -1;
            try {
                return Integer.parseInt(text.substring(PHOTO.length()));
            } catch (NumberFormatException ex) {
                return -1;
            }
        }
    }

    /** One photo taken with a phone camera. mapId is the Minecraft map that shows it. */
    public record Photo(int id, UUID by, String byName, long time, String world, int x, int y, int z, int mapId) {}

    public enum CallType {
        OUTGOING("↗ Outgoing"),
        INCOMING("↙ Incoming"),
        MISSED("✖ Missed"),
        DECLINED("✖ Declined"),
        NO_ANSWER("↗ No answer");

        public final String label;

        CallType(String label) {
            this.label = label;
        }
    }

    /** One line in a player's recent calls. */
    public record CallLog(UUID other, long time, CallType type, int seconds) {}

    /** One player's phone. */
    public static final class Profile {
        public final UUID id;
        public String name;
        public Ringtone ringtone;
        public String wallpaper;
        public boolean dnd;
        public final Set<UUID> blocked = new HashSet<>();
        /** Who texted this player and how many of their texts are unread. */
        public final Map<UUID, Integer> unread = new HashMap<>();
        public UUID lastTexter;
        /** Photo ids, newest first. */
        public final List<Integer> gallery = new ArrayList<>();
        /** Recent calls, newest first. */
        public final Deque<CallLog> calls = new ArrayDeque<>();
        /** Missed calls since the Phone app was last opened. */
        public int missedCalls;

        Profile(UUID id, String name, Ringtone ringtone, String wallpaper) {
            this.id = id;
            this.name = name;
            this.ringtone = ringtone;
            this.wallpaper = wallpaper;
        }

        public int unreadTotal() {
            int n = 0;
            for (int v : unread.values()) n += v;
            return n;
        }
    }

    private static final int CALLS_KEPT = 30;

    private final PocketPhone plugin;
    private final File file;
    private final Map<UUID, Profile> profiles = new HashMap<>();
    /** "uuidA_uuidB" (the smaller id first) -> the texts between them, oldest first. */
    private final Map<String, Deque<Text>> chats = new HashMap<>();
    private final Map<Integer, Photo> photos = new HashMap<>();
    private int nextPhotoId = 1;
    private boolean dirty;

    public PhoneData(PocketPhone plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "phones.yml");
    }

    // ------------------------------------------------------------------ players

    /** The player's phone, or null if they never joined. */
    public Profile profile(UUID id) {
        return profiles.get(id);
    }

    /** The player's phone, made with the default ringtone and wallpaper if they're new. */
    public Profile profile(UUID id, String name) {
        Profile p = profiles.get(id);
        if (p == null) {
            p = new Profile(id, name, plugin.settings().defaultRingtone, plugin.settings().defaultWallpaper);
            profiles.put(id, p);
            dirty = true;
        } else if (name != null && !name.equals(p.name)) {
            p.name = name;
            dirty = true;
        }
        return p;
    }

    /** A player's name, even when they're offline. */
    public String name(UUID id) {
        Profile p = profiles.get(id);
        if (p != null && p.name != null) return p.name;
        OfflinePlayer off = Bukkit.getOfflinePlayer(id);
        return off.getName() != null ? off.getName() : "Unknown";
    }

    public int unreadTotal(UUID id) {
        Profile p = profiles.get(id);
        return p == null ? 0 : p.unreadTotal();
    }

    public int unread(UUID id, UUID from) {
        Profile p = profiles.get(id);
        return p == null ? 0 : p.unread.getOrDefault(from, 0);
    }

    public void markRead(UUID id, UUID from) {
        Profile p = profiles.get(id);
        if (p != null && p.unread.remove(from) != null) dirty = true;
    }

    public void markDirty() {
        dirty = true;
    }

    // ------------------------------------------------------------------ texts

    private static String key(UUID a, UUID b) {
        String x = a.toString(), y = b.toString();
        return x.compareTo(y) < 0 ? x + "_" + y : y + "_" + x;
    }

    /** Saves a text, counts it as unread for the receiver and makes the sender their last texter. */
    public void add(UUID from, UUID to, String text) {
        Deque<Text> chat = chats.computeIfAbsent(key(from, to), k -> new ArrayDeque<>());
        chat.addLast(new Text(from, System.currentTimeMillis(), text));
        int keep = plugin.settings().history;
        while (chat.size() > keep) chat.removeFirst();
        Profile receiver = profiles.get(to);
        if (receiver != null) {
            receiver.unread.merge(from, 1, Integer::sum);
            receiver.lastTexter = from;
        }
        dirty = true;
    }

    /** The texts between two players, oldest first. */
    public List<Text> chat(UUID a, UUID b) {
        Deque<Text> chat = chats.get(key(a, b));
        return chat == null ? List.of() : new ArrayList<>(chat);
    }

    /** Everyone this player has texts with, the most recent conversation first. */
    public List<UUID> conversations(UUID id) {
        String me = id.toString();
        List<UUID> others = new ArrayList<>();
        Map<UUID, Long> last = new HashMap<>();
        for (Map.Entry<String, Deque<Text>> e : chats.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            String[] ids = e.getKey().split("_", 2);
            if (ids.length != 2) continue;
            String other;
            if (ids[0].equals(me)) other = ids[1];
            else if (ids[1].equals(me)) other = ids[0];
            else continue;
            UUID o = uuid(other);
            if (o == null) continue;
            others.add(o);
            last.put(o, e.getValue().peekLast().time());
        }
        others.sort((x, y) -> Long.compare(last.get(y), last.get(x)));
        return others;
    }

    // ------------------------------------------------------------------ photos

    public int nextPhotoId() {
        dirty = true;
        return nextPhotoId++;
    }

    public void addPhoto(Photo photo) {
        photos.put(photo.id(), photo);
        dirty = true;
    }

    public Photo photo(int id) {
        return photos.get(id);
    }

    public Photo photoByMap(int mapId) {
        for (Photo p : photos.values()) if (p.mapId() == mapId) return p;
        return null;
    }

    public Collection<Photo> photos() {
        return new ArrayList<>(photos.values());
    }

    /** Puts a photo at the front of a player's gallery (the oldest drop off when it's full). */
    public void addToGallery(UUID player, int photoId) {
        Profile p = profiles.get(player);
        if (p == null) return;
        p.gallery.remove(Integer.valueOf(photoId));
        p.gallery.add(0, photoId);
        int max = plugin.settings().gallerySize;
        while (p.gallery.size() > max) p.gallery.remove(p.gallery.size() - 1);
        dirty = true;
    }

    // ------------------------------------------------------------------ calls

    public void logCall(UUID player, CallLog log) {
        Profile p = profiles.get(player);
        if (p == null) return;
        p.calls.addFirst(log);
        while (p.calls.size() > CALLS_KEPT) p.calls.removeLast();
        if (log.type() == CallType.MISSED) p.missedCalls++;
        dirty = true;
    }

    // ------------------------------------------------------------------ the file

    public void load() {
        profiles.clear();
        chats.clear();
        photos.clear();
        nextPhotoId = 1;
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);

        ConfigurationSection players = yml.getConfigurationSection("players");
        if (players != null) {
            for (String k : players.getKeys(false)) {
                UUID id = uuid(k);
                ConfigurationSection s = players.getConfigurationSection(k);
                if (id == null || s == null) continue;
                Ringtone ring = Ringtone.parse(s.getString("ringtone", ""));
                String wall = Settings.upper(s.getString("wallpaper", ""));
                if (!PhoneMenu.WALLPAPERS.contains(wall)) wall = plugin.settings().defaultWallpaper;
                Profile p = new Profile(id, s.getString("name", "Unknown"),
                        ring != null ? ring : plugin.settings().defaultRingtone, wall);
                p.dnd = s.getBoolean("dnd", false);
                for (String b : s.getStringList("blocked")) {
                    UUID bid = uuid(b);
                    if (bid != null) p.blocked.add(bid);
                }
                ConfigurationSection unread = s.getConfigurationSection("unread");
                if (unread != null) {
                    for (String u : unread.getKeys(false)) {
                        UUID uid = uuid(u);
                        int n = unread.getInt(u, 0);
                        if (uid != null && n > 0) p.unread.put(uid, n);
                    }
                }
                p.lastTexter = uuid(s.getString("last-texter", ""));
                p.gallery.addAll(s.getIntegerList("gallery"));
                for (String line : s.getStringList("calls")) {
                    String[] parts = line.split("\\|");
                    if (parts.length != 4) continue;
                    UUID other = uuid(parts[0]);
                    if (other == null) continue;
                    try {
                        p.calls.addLast(new CallLog(other, Long.parseLong(parts[1]), CallType.valueOf(parts[2]), Integer.parseInt(parts[3])));
                    } catch (IllegalArgumentException ignored) {
                        // a broken line in phones.yml (NumberFormatException is an IllegalArgumentException too)
                    }
                }
                p.missedCalls = Math.max(0, s.getInt("missed-calls", 0));
                profiles.put(id, p);
            }
        }

        ConfigurationSection chatSec = yml.getConfigurationSection("chats");
        if (chatSec != null) {
            for (String k : chatSec.getKeys(false)) {
                Deque<Text> chat = new ArrayDeque<>();
                for (String line : chatSec.getStringList(k)) {
                    String[] parts = line.split("\\|", 3);
                    if (parts.length != 3) continue;
                    UUID from = uuid(parts[0]);
                    if (from == null) continue;
                    try {
                        chat.addLast(new Text(from, Long.parseLong(parts[1]), parts[2]));
                    } catch (NumberFormatException ignored) {
                        // a broken line in phones.yml
                    }
                }
                if (!chat.isEmpty()) chats.put(k, chat);
            }
        }

        ConfigurationSection photoSec = yml.getConfigurationSection("photos");
        int highest = 0;
        if (photoSec != null) {
            for (String k : photoSec.getKeys(false)) {
                ConfigurationSection s = photoSec.getConfigurationSection(k);
                UUID by = s == null ? null : uuid(s.getString("by", ""));
                if (by == null) continue;
                int id;
                try {
                    id = Integer.parseInt(k);
                } catch (NumberFormatException ex) {
                    continue;
                }
                photos.put(id, new Photo(id, by, s.getString("by-name", "Unknown"), s.getLong("time", 0L),
                        s.getString("world", "world"), s.getInt("x"), s.getInt("y"), s.getInt("z"), s.getInt("map", -1)));
                highest = Math.max(highest, id);
            }
        }
        nextPhotoId = Math.max(yml.getInt("next-photo-id", 1), highest + 1);
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("next-photo-id", nextPhotoId);
        for (Profile p : profiles.values()) {
            String base = "players." + p.id;
            yml.set(base + ".name", p.name);
            yml.set(base + ".ringtone", p.ringtone.name());
            yml.set(base + ".wallpaper", p.wallpaper);
            if (p.dnd) yml.set(base + ".dnd", true);
            if (!p.blocked.isEmpty()) {
                List<String> b = new ArrayList<>();
                for (UUID id : p.blocked) b.add(id.toString());
                yml.set(base + ".blocked", b);
            }
            for (Map.Entry<UUID, Integer> u : p.unread.entrySet()) {
                yml.set(base + ".unread." + u.getKey(), u.getValue());
            }
            if (p.lastTexter != null) yml.set(base + ".last-texter", p.lastTexter.toString());
            if (!p.gallery.isEmpty()) yml.set(base + ".gallery", new ArrayList<>(p.gallery));
            if (!p.calls.isEmpty()) {
                List<String> lines = new ArrayList<>();
                for (CallLog c : p.calls) lines.add(c.other() + "|" + c.time() + "|" + c.type().name() + "|" + c.seconds());
                yml.set(base + ".calls", lines);
            }
            if (p.missedCalls > 0) yml.set(base + ".missed-calls", p.missedCalls);
        }
        for (Map.Entry<String, Deque<Text>> e : chats.entrySet()) {
            List<String> lines = new ArrayList<>();
            for (Text t : e.getValue()) lines.add(t.from() + "|" + t.time() + "|" + t.text());
            yml.set("chats." + e.getKey(), lines);
        }
        for (Photo ph : photos.values()) {
            String base = "photos." + ph.id();
            yml.set(base + ".by", ph.by().toString());
            yml.set(base + ".by-name", ph.byName());
            yml.set(base + ".time", ph.time());
            yml.set(base + ".world", ph.world());
            yml.set(base + ".x", ph.x());
            yml.set(base + ".y", ph.y());
            yml.set(base + ".z", ph.z());
            yml.set(base + ".map", ph.mapId());
        }
        try {
            if (!plugin.getDataFolder().exists()) plugin.getDataFolder().mkdirs();
            yml.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save phones.yml", ex);
        }
    }

    public void saveIfDirty() {
        if (dirty) save();
    }

    private static UUID uuid(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}

package com.pocketphone;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/** Every setting from config.yml, read on start and on /phone reload. */
public final class Settings {

    /** The hotbar slot from 1 to 9, as players see it. */
    public final int slot;
    public final String material;
    public final int customModelData;

    public final int maxLength;
    public final long cooldownMillis;
    public final int typingTimeout;
    public final int history;
    public final int shownInChat;
    public final boolean logToConsole;
    public final List<String> quickReplies;

    public final boolean callsEnabled;
    public final int ringTime;
    public final boolean voiceCalls;

    public final boolean cameraEnabled;
    public final int cameraDistance;
    public final double fieldOfView;
    public final int rowsPerTick;
    public final int gallerySize;
    public final int cameraTimeout;

    public final Ringtone defaultRingtone;
    public final String defaultWallpaper;
    public final boolean actionBar;

    public Settings(FileConfiguration c, Logger log) {
        int s = c.getInt("phone.slot", 9);
        if (s < 1 || s > 9) {
            log.warning("config.yml: phone.slot must be 1 to 9 (it's " + s + "), so 9 is used.");
            s = 9;
        }
        slot = s;
        material = c.getString("phone.material", "BLACK_STAINED_GLASS_PANE");
        customModelData = Math.max(0, c.getInt("phone.custom-model-data", 0));

        maxLength = Math.max(1, c.getInt("texting.max-length", 200));
        cooldownMillis = Math.max(0L, Math.round(c.getDouble("texting.cooldown", 1) * 1000));
        typingTimeout = Math.max(5, c.getInt("texting.typing-timeout", 60));
        history = Math.max(1, c.getInt("texting.history", 50));
        shownInChat = Math.max(0, c.getInt("texting.shown-in-chat", 8));
        logToConsole = c.getBoolean("texting.log-to-console", true);
        List<String> replies = new ArrayList<>();
        for (String r : c.getStringList("texting.quick-replies")) {
            String t = r.trim();
            if (!t.isEmpty()) replies.add(t.length() > maxLength ? t.substring(0, maxLength) : t);
        }
        quickReplies = replies;

        callsEnabled = c.getBoolean("calls.enabled", true);
        ringTime = range(c.getInt("calls.ring-time", 30), 5, 120, "calls.ring-time", log);
        voiceCalls = c.getBoolean("calls.voice", true);

        cameraEnabled = c.getBoolean("camera.enabled", true);
        cameraDistance = range(c.getInt("camera.distance", 64), 8, 256, "camera.distance", log);
        fieldOfView = range(c.getInt("camera.field-of-view", 70), 30, 110, "camera.field-of-view", log);
        rowsPerTick = range(c.getInt("camera.rows-per-tick", 4), 1, 128, "camera.rows-per-tick", log);
        gallerySize = range(c.getInt("camera.gallery-size", 36), 1, 500, "camera.gallery-size", log);
        cameraTimeout = range(c.getInt("camera.timeout", 30), 5, 300, "camera.timeout", log);

        String ring = c.getString("notifications.default-ringtone", "BELL");
        Ringtone parsed = Ringtone.parse(ring);
        if (parsed == null) {
            log.warning("config.yml: notifications.default-ringtone '" + ring + "' isn't a ringtone, so BELL is used.");
            parsed = Ringtone.BELL;
        }
        defaultRingtone = parsed;
        String wall = upper(c.getString("notifications.default-wallpaper", "LIGHT_BLUE"));
        if (!PhoneMenu.WALLPAPERS.contains(wall)) {
            log.warning("config.yml: notifications.default-wallpaper '" + wall + "' isn't a wallpaper color, so LIGHT_BLUE is used.");
            wall = "LIGHT_BLUE";
        }
        defaultWallpaper = wall;
        actionBar = c.getBoolean("notifications.action-bar", true);
    }

    /** The hotbar slot as the game counts it (0 to 8). */
    public int index() {
        return slot - 1;
    }

    public static String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }

    private static int range(int v, int min, int max, String key, Logger log) {
        if (v >= min && v <= max) return v;
        int c = Math.max(min, Math.min(max, v));
        log.warning("config.yml: " + key + " must be " + min + " to " + max + " (it's " + v + "), so " + c + " is used.");
        return c;
    }
}

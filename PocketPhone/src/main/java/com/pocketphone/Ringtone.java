package com.pocketphone;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** The sound a phone makes when a text arrives. Each player picks theirs in Settings. */
public enum Ringtone {

    BELL("Bell", 1.0f, 1.26f, 1.5f),
    PLING("Pling", 1.5f, 2.0f),
    CHIME("Chime", 1.0f, 1.5f, 2.0f),
    XYLOPHONE("Xylophone", 2.0f, 1.5f, 2.0f),
    FLUTE("Flute", 1.0f, 1.33f),
    RETRO("Retro", 1.5f, 1.5f, 2.0f),
    CRYSTAL("Crystal", 1.2f, 1.6f),
    SILENT("Silent");

    public final String label;
    private final float[] pitches;

    Ringtone(String label, float... pitches) {
        this.label = label;
        this.pitches = pitches;
    }

    private Sound sound() {
        return switch (this) {
            case BELL -> Sound.BLOCK_NOTE_BLOCK_BELL;
            case PLING -> Sound.BLOCK_NOTE_BLOCK_PLING;
            case CHIME -> Sound.BLOCK_NOTE_BLOCK_CHIME;
            case XYLOPHONE -> Sound.BLOCK_NOTE_BLOCK_XYLOPHONE;
            case FLUTE -> Sound.BLOCK_NOTE_BLOCK_FLUTE;
            case RETRO -> Sound.BLOCK_NOTE_BLOCK_BIT;
            case CRYSTAL -> Sound.BLOCK_AMETHYST_BLOCK_CHIME;
            case SILENT -> null;
        };
    }

    /** Plays the ringtone's notes to one player, a few ticks apart. */
    public void play(Plugin plugin, Player p) {
        Sound sound = sound();
        if (sound == null) return;
        for (int i = 0; i < pitches.length; i++) {
            float pitch = pitches[i];
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) p.playSound(p.getLocation(), sound, 1f, pitch);
            }, i * 3L);
        }
    }

    public Ringtone next() {
        Ringtone[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public Ringtone previous() {
        Ringtone[] all = values();
        return all[(ordinal() - 1 + all.length) % all.length];
    }

    /** A ringtone by name (any case), or null. */
    public static Ringtone parse(String name) {
        String n = Settings.upper(name);
        for (Ringtone r : values()) if (r.name().equals(n)) return r;
        return null;
    }
}

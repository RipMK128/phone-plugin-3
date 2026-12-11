package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/** Chat text helpers. */
public final class Msg {

    public static final TextColor BLUE = TextColor.color(0x4DB8FF);
    public static final TextColor LIGHT = TextColor.color(0xBFE6FF);
    public static final TextColor GREEN = TextColor.color(0x5CFF7A);
    public static final TextColor RED = TextColor.color(0xFF5C5C);

    private Msg() {}

    public static Component prefix() {
        return Component.text("☎ ", BLUE)
                .append(Component.text("Phone", LIGHT).decoration(TextDecoration.BOLD, true))
                .append(Component.text(" » ", NamedTextColor.DARK_GRAY));
    }

    public static Component msg(String text, TextColor color) {
        return prefix().append(Component.text(text, color));
    }

    public static Component msg(Component body) {
        return prefix().append(body);
    }

    /** Removes the italic Minecraft puts on item names and lore. */
    public static Component plain(Component c) {
        return c.decoration(TextDecoration.ITALIC, false);
    }

    /** How long ago: "just now", "5m ago", "3h ago", "2d ago". */
    public static String ago(long time) {
        long s = Math.max(0, (System.currentTimeMillis() - time) / 1000);
        if (s < 60) return "just now";
        if (s < 3600) return (s / 60) + "m ago";
        if (s < 86400) return (s / 3600) + "h ago";
        return (s / 86400) + "d ago";
    }

    /** A clickable [button] in chat that runs a command. */
    public static Component button(String label, TextColor color, String command, String hover) {
        return Component.text(label, color).decoration(TextDecoration.BOLD, true)
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Component.text(hover, color)));
    }

    /** 83 -> "01:23" */
    public static String clock(int seconds) {
        return String.format(java.util.Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
    }

    /** Cuts long text down to a preview. */
    public static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, Math.max(0, max - 1)) + "…";
    }
}

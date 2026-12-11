package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The phone itself: a chest menu with a black phone frame, a status bar and a home button.
 * Home screen apps: Phone (calls), Messages, Contacts, Camera, Gallery and Settings.
 */
public final class PhoneMenu implements Listener {

    enum Screen { HOME, CALLS, MESSAGES, CONTACTS, CONTACT, GALLERY, SETTINGS, BLOCKED, CALL }

    /** Wallpaper colors players can pick (stained glass colors). */
    public static final List<String> WALLPAPERS = List.of("LIGHT_BLUE", "CYAN", "BLUE", "PURPLE", "MAGENTA", "PINK",
            "RED", "ORANGE", "YELLOW", "LIME", "GREEN", "WHITE", "LIGHT_GRAY", "GRAY", "BROWN");

    /** Marks our menus so their clicks can be handled and blocked. */
    public static final class Holder implements InventoryHolder {
        final Screen screen;
        final int page;
        final Map<Integer, UUID> heads = new HashMap<>();
        final Map<Integer, Integer> photos = new HashMap<>();
        /** CONTACT: whose card it is. GALLERY: the picked photo goes to this player. */
        UUID target;
        /** CONTACTS: the picked contact gets this photo (-1 = normal contacts). */
        int photo = -1;
        Inventory inv;

        Holder(Screen screen, int page) {
            this.screen = screen;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    /** The "screen" inside the phone frame: rows 2 to 5, columns 2 to 8. */
    private static final int[] SCREEN = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43};
    private static final int STATUS = 4, PREV = 48, HOME_BUTTON = 49, NEXT = 50;
    private static final int APP_PHONE = 11, APP_MESSAGES = 13, APP_CONTACTS = 15, NOTICE = 22,
            APP_CAMERA = 29, APP_GALLERY = 31, APP_SETTINGS = 33;
    private static final int CARD_HEAD = 13, CARD_TEXT = 29, CARD_CALL = 31, CARD_PHOTO = 33, CARD_BLOCK = 40;
    private static final int CALL_HEAD = 13, CALL_ACCEPT = 29, CALL_MIDDLE = 31, CALL_DECLINE = 33, CALL_INFO = 40;
    private static final int SET_RINGTONE = 20, SET_DND = 22, SET_BLOCKED = 24, SET_WALLPAPER = 31;

    private final PocketPhone plugin;

    public PhoneMenu(PocketPhone plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ opening

    /** Opens the phone on its home screen. */
    public void open(Player p) {
        openHome(p);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 2.0f);
    }

    /** Pressing 9: takes the photo with the camera open, shows a call, or opens the phone. */
    public void pressed(Player p) {
        if (plugin.camera().active(p)) {
            plugin.camera().shoot(p);
            return;
        }
        if (plugin.calls().get(p.getUniqueId()) != null) {
            openCall(p);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 2.0f);
            return;
        }
        open(p);
    }

    /** A call started, connected or ended: a player looking at their phone sees it straight away. */
    public void callChanged(Player p) {
        if (!(p.getOpenInventory().getTopInventory().getHolder(false) instanceof Holder h)) return;
        if (plugin.calls().get(p.getUniqueId()) != null) openCall(p);
        else if (h.screen == Screen.CALL) openHome(p);
    }

    // ------------------------------------------------------------------ home

    private void openHome(Player p) {
        Holder h = frame(Screen.HOME, 0, "Phone", p);
        Inventory inv = h.inv;
        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        wallpaper(inv, me);
        Settings s = plugin.settings();

        int missed = me.missedCalls;
        inv.setItem(APP_PHONE, app(Material.BELL, "Phone", missed,
                !s.callsEnabled ? List.of(gray("Calls are off on this server"))
                        : missed > 0 ? List.of(red("✖ " + missed + " missed call" + (missed == 1 ? "" : "s")), gray("Your recent calls"))
                        : List.of(gray("Your recent calls"), dark("Call someone from Contacts"))));

        int unread = me.unreadTotal();
        inv.setItem(APP_MESSAGES, app(Material.PAPER, "Messages", unread,
                unread > 0 ? List.of(green("✉ " + unread + " new text" + (unread == 1 ? "" : "s")), gray("Your conversations"))
                        : List.of(gray("No new texts"), dark("Your conversations"))));

        int online = contacts(p).size();
        inv.setItem(APP_CONTACTS, app(Material.PLAYER_HEAD, "Contacts", 0,
                List.of(gray(online + " player" + (online == 1 ? "" : "s") + " online"), dark("Text, call or send a photo"))));

        inv.setItem(APP_CAMERA, app(Material.SPYGLASS, "Camera", 0,
                s.cameraEnabled ? List.of(gray("Take a photo of what you see"), dark("Press " + s.slot + " or left-click to shoot"))
                        : List.of(gray("The camera is off on this server"))));

        inv.setItem(APP_GALLERY, app(Material.PAINTING, "Gallery", 0,
                List.of(gray(me.gallery.size() + " photo" + (me.gallery.size() == 1 ? "" : "s")), dark("Print, send or delete photos"))));

        inv.setItem(APP_SETTINGS, app(Material.COMPARATOR, "Settings", 0,
                List.of(gray("Ringtone: " + me.ringtone.label), gray("Wallpaper: " + pretty(me.wallpaper)),
                        gray("Do Not Disturb: " + (me.dnd ? "on" : "off")))));

        // the middle of the screen: an ongoing call, or a shortcut to reply
        Calls.Call call = plugin.calls().get(p.getUniqueId());
        if (call != null) {
            UUID other = call.other(p.getUniqueId());
            inv.setItem(NOTICE, head(other, Component.text("☏ " + (call.connected() ? "In a call · tap to open" : "Calling..."), Msg.GREEN)
                    .decoration(TextDecoration.BOLD, true), List.of(gray(call.otherName(p.getUniqueId())))));
        } else if (me.lastTexter != null) {
            String name = data.name(me.lastTexter);
            boolean isOnline = Bukkit.getPlayer(me.lastTexter) != null;
            inv.setItem(NOTICE, head(me.lastTexter, Component.text("Reply to " + name, Msg.GREEN).decoration(TextDecoration.BOLD, true),
                    List.of(gray("The last person who texted you"),
                            isOnline ? green("● online") : dark("● offline"))));
            h.heads.put(NOTICE, me.lastTexter);
        }

        inv.setItem(HOME_BUTTON, named(Material.STONE_BUTTON, Component.text("Lock phone", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true),
                List.of(gray("Close the phone")), false));
        p.openInventory(inv);
    }

    // ------------------------------------------------------------------ Phone app (recent calls)

    private void openCalls(Player p, int page) {
        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        if (me.missedCalls > 0) {
            me.missedCalls = 0;
            data.markDirty();
        }
        List<PhoneData.CallLog> logs = new ArrayList<>(me.calls);
        Holder h = frame(Screen.CALLS, page, "Recent calls", p);
        int start = paginate(h, logs.size(), "No calls yet. Call someone from Contacts!");
        for (int i = 0; start >= 0 && i < SCREEN.length && start + i < logs.size(); i++) {
            PhoneData.CallLog log = logs.get(start + i);
            String name = data.name(log.other());
            boolean online = Bukkit.getPlayer(log.other()) != null;
            List<Component> lore = new ArrayList<>();
            TextColor color = log.type() == PhoneData.CallType.MISSED || log.type() == PhoneData.CallType.DECLINED ? Msg.RED : Msg.LIGHT;
            lore.add(Component.text(log.type().label, color));
            lore.add(dark(Msg.ago(log.time()) + (log.seconds() > 0 ? "  ·  " + Msg.clock(log.seconds()) : "")));
            lore.add(online ? green("● online") : dark("● offline"));
            lore.add(Component.empty());
            lore.add(online && plugin.settings().callsEnabled ? click("Click", ": call back") : dark("Can only call players who are online"));
            inv(h).setItem(SCREEN[i], head(log.other(), Component.text(name, color).decoration(TextDecoration.BOLD, true), lore));
            h.heads.put(SCREEN[i], log.other());
        }
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ Messages

    private void openMessages(Player p, int page) {
        PhoneData data = plugin.data();
        List<UUID> ids = data.conversations(p.getUniqueId());
        Holder h = frame(Screen.MESSAGES, page, "Messages", p);
        int start = paginate(h, ids.size(), "No texts yet. Open Contacts to text someone.");
        for (int i = 0; start >= 0 && i < SCREEN.length && start + i < ids.size(); i++) {
            UUID id = ids.get(start + i);
            String name = data.name(id);
            List<PhoneData.Text> chat = data.chat(p.getUniqueId(), id);
            PhoneData.Text last = chat.isEmpty() ? null : chat.get(chat.size() - 1);
            int unread = data.unread(p.getUniqueId(), id);
            boolean online = Bukkit.getPlayer(id) != null;
            List<Component> lore = new ArrayList<>();
            if (last != null) {
                boolean mine = last.from().equals(p.getUniqueId());
                String preview = last.photoId() >= 0 ? "◉ Photo" : Msg.shorten(last.text(), 32);
                lore.add(gray(mine ? "You: " : name + ": ").append(Component.text(preview, NamedTextColor.WHITE)));
                lore.add(dark(Msg.ago(last.time())));
            }
            if (unread > 0) lore.add(green("✉ " + unread + " new text" + (unread == 1 ? "" : "s")));
            lore.add(online ? green("● online") : dark("● offline"));
            lore.add(Component.empty());
            lore.add(click("Click", online ? ": open and reply" : ": read"));
            inv(h).setItem(SCREEN[i], head(id, Component.text(name, Msg.LIGHT).decoration(TextDecoration.BOLD, true)
                    .append(Component.text(unread > 0 ? "  (" + unread + " new)" : "", Msg.GREEN)), lore));
            h.heads.put(SCREEN[i], id);
        }
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ Contacts and a contact's card

    /** Everyone online. With a photo id, clicking someone sends them that photo. */
    public void openContacts(Player p, int page, int photo) {
        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        List<Player> people = contacts(p);
        Holder h = frame(Screen.CONTACTS, page, photo >= 0 ? "Send photo #" + photo + " to..." : "Contacts", p);
        h.photo = photo;
        int start = paginate(h, people.size(), "Nobody else is online right now.");
        for (int i = 0; start >= 0 && i < SCREEN.length && start + i < people.size(); i++) {
            Player o = people.get(start + i);
            UUID id = o.getUniqueId();
            int unread = data.unread(p.getUniqueId(), id);
            boolean blocked = me.blocked.contains(id);
            List<Component> lore = new ArrayList<>();
            lore.add(green("● online"));
            if (unread > 0) lore.add(green("✉ " + unread + " new text" + (unread == 1 ? "" : "s")));
            if (blocked) lore.add(red("⛔ Blocked"));
            if (plugin.calls().get(id) != null) lore.add(dark("☏ on a call"));
            lore.add(Component.empty());
            if (photo >= 0) {
                lore.add(click("Click", ": send photo #" + photo + " to " + o.getName()));
            } else {
                lore.add(click("Click", ": text, call or send a photo"));
                lore.add(click("Shift-click", blocked ? ": unblock" : ": block"));
            }
            inv(h).setItem(SCREEN[i], head(id, Component.text(o.getName(), blocked ? Msg.RED : Msg.LIGHT).decoration(TextDecoration.BOLD, true)
                    .append(Component.text(unread > 0 ? "  (" + unread + " new)" : "", Msg.GREEN)), lore));
            h.heads.put(SCREEN[i], id);
        }
        p.openInventory(h.inv);
    }

    private void openContact(Player p, UUID id) {
        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        Settings s = plugin.settings();
        String name = data.name(id);
        boolean online = Bukkit.getPlayer(id) != null;
        boolean blocked = me.blocked.contains(id);
        Holder h = frame(Screen.CONTACT, 0, name, p);
        h.target = id;
        wallpaper(h.inv, me);
        int unread = data.unread(p.getUniqueId(), id);

        List<Component> info = new ArrayList<>();
        info.add(online ? green("● online") : dark("● offline"));
        if (unread > 0) info.add(green("✉ " + unread + " new text" + (unread == 1 ? "" : "s")));
        if (blocked) info.add(red("⛔ You blocked them"));
        h.inv.setItem(CARD_HEAD, head(id, Component.text(name, Msg.LIGHT).decoration(TextDecoration.BOLD, true), info));

        h.inv.setItem(CARD_TEXT, named(Material.PAPER, Component.text("✉ Text", Msg.LIGHT).decoration(TextDecoration.BOLD, true),
                List.of(gray("Open your chat with " + name), dark("and type a text")), unread > 0));
        List<Component> callLore = new ArrayList<>();
        if (!s.callsEnabled) {
            callLore.add(gray("Calls are off on this server"));
        } else {
            callLore.add(gray("Ring " + name + "'s phone"));
            Voice voice = plugin.voice();
            if (s.voiceCalls && voice.available()) {
                boolean both = voice.ready(p.getUniqueId()) && voice.ready(id);
                callLore.add(both ? green("♪ Voice call: you both have voice chat")
                        : dark("Text call (voice needs the Simple Voice Chat mod)"));
            }
        }
        h.inv.setItem(CARD_CALL, named(Material.BELL, Component.text("☏ Call", Msg.GREEN).decoration(TextDecoration.BOLD, true),
                callLore, false));
        h.inv.setItem(CARD_PHOTO, named(Material.PAINTING, Component.text("◉ Send a photo", Msg.LIGHT).decoration(TextDecoration.BOLD, true),
                List.of(s.cameraEnabled ? gray("Pick one from your Gallery") : gray("Photos are off on this server")), false));
        h.inv.setItem(CARD_BLOCK, named(blocked ? Material.LIME_DYE : Material.BARRIER,
                Component.text(blocked ? "Unblock" : "Block", blocked ? Msg.GREEN : Msg.RED).decoration(TextDecoration.BOLD, true),
                List.of(gray(blocked ? "Let " + name + " text and call you again" : name + " can't text or call you anymore")), false));
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ Gallery

    /** Your photos. With a target, clicking a photo sends it to them. */
    public void openGallery(Player p, int page, UUID sendTo) {
        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        List<Integer> ids = new ArrayList<>();
        for (int id : me.gallery) if (data.photo(id) != null) ids.add(id);
        String title = sendTo != null ? "Send a photo to " + data.name(sendTo) : "Gallery";
        Holder h = frame(Screen.GALLERY, page, title, p);
        h.target = sendTo;
        int start = paginate(h, ids.size(), "No photos yet. Open the Camera app to take one!");
        for (int i = 0; start >= 0 && i < SCREEN.length && start + i < ids.size(); i++) {
            int id = ids.get(start + i);
            ItemStack it = plugin.photos().item(id);
            if (it == null) continue;
            ItemMeta meta = it.getItemMeta();
            List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
            lore.add(Component.empty());
            if (sendTo != null) {
                lore.add(Msg.plain(click("Click", ": send it to " + data.name(sendTo))));
            } else {
                lore.add(Msg.plain(click("Click", ": print a copy to hold")));
                lore.add(Msg.plain(click("Right-click", ": send it to someone")));
                lore.add(Msg.plain(click("Shift + right-click", ": delete it")));
            }
            meta.lore(lore);
            it.setItemMeta(meta);
            h.inv.setItem(SCREEN[i], it);
            h.photos.put(SCREEN[i], id);
        }
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ Settings

    private void openSettings(Player p) {
        PhoneData.Profile me = plugin.data().profile(p.getUniqueId(), p.getName());
        Holder h = frame(Screen.SETTINGS, 0, "Settings", p);
        Inventory inv = h.inv;
        wallpaper(inv, me);

        List<Component> ring = new ArrayList<>();
        for (Ringtone r : Ringtone.values()) {
            boolean sel = r == me.ringtone;
            ring.add(Component.text((sel ? "▶ " : "   ") + r.label, sel ? Msg.GREEN : NamedTextColor.GRAY));
        }
        ring.add(Component.empty());
        ring.add(click("Click", ": next  ·  ").append(click("Right-click", ": back")));
        inv.setItem(SET_RINGTONE, named(Material.NOTE_BLOCK, Component.text("Ringtone: ", Msg.LIGHT).decoration(TextDecoration.BOLD, true)
                .append(Component.text(me.ringtone.label, NamedTextColor.WHITE)), ring, false));

        inv.setItem(SET_DND, named(me.dnd ? Material.LIME_DYE : Material.GRAY_DYE,
                Component.text("Do Not Disturb: ", Msg.LIGHT).decoration(TextDecoration.BOLD, true)
                        .append(Component.text(me.dnd ? "ON" : "OFF", me.dnd ? Msg.GREEN : NamedTextColor.GRAY)),
                List.of(gray("When it's on, nobody can text you,"), gray("call you or send you photos."),
                        Component.empty(), click("Click", ": turn " + (me.dnd ? "off" : "on"))), me.dnd));

        inv.setItem(SET_BLOCKED, named(Material.BARRIER, Component.text("Blocked players", Msg.LIGHT).decoration(TextDecoration.BOLD, true),
                List.of(gray(me.blocked.size() + " blocked"), dark("Blocked players can't reach you."),
                        Component.empty(), click("Click", ": see and unblock")), false));

        inv.setItem(SET_WALLPAPER, named(wallpaperPane(me.wallpaper), Component.text("Wallpaper: ", Msg.LIGHT).decoration(TextDecoration.BOLD, true)
                        .append(Component.text(pretty(me.wallpaper), NamedTextColor.WHITE)),
                List.of(gray("The color behind your apps"), Component.empty(),
                        click("Click", ": next  ·  ").append(click("Right-click", ": back"))), true));
        p.openInventory(inv);
    }

    private void openBlocked(Player p, int page) {
        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        List<UUID> ids = new ArrayList<>(me.blocked);
        ids.sort((a, b) -> data.name(a).compareToIgnoreCase(data.name(b)));
        Holder h = frame(Screen.BLOCKED, page, "Blocked", p);
        int start = paginate(h, ids.size(), "You haven't blocked anyone.");
        for (int i = 0; start >= 0 && i < SCREEN.length && start + i < ids.size(); i++) {
            UUID id = ids.get(start + i);
            h.inv.setItem(SCREEN[i], head(id, Component.text(data.name(id), Msg.RED).decoration(TextDecoration.BOLD, true),
                    List.of(gray("Can't text or call you"), Component.empty(), click("Click", ": unblock"))));
            h.heads.put(SCREEN[i], id);
        }
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ the call screen

    public void openCall(Player p) {
        Calls.Call c = plugin.calls().get(p.getUniqueId());
        if (c == null) {
            openHome(p);
            return;
        }
        UUID other = c.other(p.getUniqueId());
        String name = c.otherName(p.getUniqueId());
        boolean incoming = !c.connected() && !c.isCaller(p.getUniqueId());
        Holder h = frame(Screen.CALL, 0, incoming ? "Incoming call" : c.connected() ? "In a call" : "Calling...", p);
        ItemStack bg = named(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);
        for (int s : SCREEN) h.inv.setItem(s, bg);

        String status = c.connected() ? "In a call · " + Msg.clock(c.seconds()) : incoming ? "is calling you..." : "Ringing...";
        h.inv.setItem(CALL_HEAD, head(other, Component.text(name, Msg.LIGHT).decoration(TextDecoration.BOLD, true),
                List.of(Component.text("☏ " + status, c.connected() ? Msg.GREEN : NamedTextColor.GRAY))));
        if (incoming) {
            h.inv.setItem(CALL_ACCEPT, named(Material.LIME_CONCRETE, Component.text("✔ Accept", Msg.GREEN).decoration(TextDecoration.BOLD, true),
                    List.of(gray("Answer " + name + "'s call")), true));
            h.inv.setItem(CALL_DECLINE, named(Material.RED_CONCRETE, Component.text("✖ Decline", Msg.RED).decoration(TextDecoration.BOLD, true),
                    List.of(gray("Don't answer")), false));
        } else {
            h.inv.setItem(CALL_MIDDLE, named(Material.RED_CONCRETE, Component.text(c.connected() ? "✖ Hang up" : "✖ Cancel call", Msg.RED)
                    .decoration(TextDecoration.BOLD, true), List.of(gray(c.connected() ? "End the call" : "Stop ringing")), false));
        }
        if (c.connected() && c.voice()) {
            h.inv.setItem(CALL_INFO, named(Material.NOTE_BLOCK, Component.text("♪ Voice call", Msg.GREEN).decoration(TextDecoration.BOLD, true),
                    List.of(gray("Talk into your microphone."), gray("People next to you can still hear you.")), true));
        } else if (c.connected()) {
            h.inv.setItem(CALL_INFO, named(Material.PAPER, Component.text("Talk in chat", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true),
                    List.of(gray("Close the phone and type in chat:"), gray("only " + name + " sees it.")), false));
        }
        h.inv.setItem(HOME_BUTTON, named(Material.STONE_BUTTON, Component.text("Home", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true),
                List.of(gray("Use your apps (the call keeps going)")), false));
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ clicks

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;

        // pressing 9 again while the phone is open: show the call, or put the phone away
        if (e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() == plugin.settings().index()) {
            if (plugin.calls().get(p.getUniqueId()) != null && h.screen != Screen.CALL) later(() -> openCall(p));
            else later(p::closeInventory);
            return;
        }
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= h.inv.getSize()) return;
        ClickType click = e.getClick();

        if (slot == HOME_BUTTON) {
            switch (h.screen) {
                case HOME -> later(p::closeInventory);
                case BLOCKED -> later(() -> openSettings(p));
                case CONTACT -> later(() -> openContacts(p, 0, -1));
                default -> later(() -> openHome(p));
            }
            sound(p);
            return;
        }
        if ((slot == PREV || slot == NEXT) && e.getCurrentItem() != null && e.getCurrentItem().getType() == Material.ARROW) {
            int to = h.page + (slot == NEXT ? 1 : -1);
            switch (h.screen) {
                case CALLS -> later(() -> openCalls(p, to));
                case MESSAGES -> later(() -> openMessages(p, to));
                case CONTACTS -> later(() -> openContacts(p, to, h.photo));
                case GALLERY -> later(() -> openGallery(p, to, h.target));
                case BLOCKED -> later(() -> openBlocked(p, to));
                default -> { }
            }
            sound(p);
            return;
        }

        PhoneData data = plugin.data();
        PhoneData.Profile me = data.profile(p.getUniqueId(), p.getName());
        UUID id = h.heads.get(slot);
        Integer photo = h.photos.get(slot);
        switch (h.screen) {
            case HOME -> {
                if (slot == APP_PHONE) later(() -> openCalls(p, 0));
                else if (slot == APP_MESSAGES) later(() -> openMessages(p, 0));
                else if (slot == APP_CONTACTS) later(() -> openContacts(p, 0, -1));
                else if (slot == APP_CAMERA) later(() -> plugin.camera().open(p));
                else if (slot == APP_GALLERY) later(() -> openGallery(p, 0, null));
                else if (slot == APP_SETTINGS) later(() -> openSettings(p));
                else if (slot == NOTICE && plugin.calls().get(p.getUniqueId()) != null) later(() -> openCall(p));
                else if (slot == NOTICE && id != null) conversation(p, id);
                else return;
            }
            case CALLS -> {
                if (id == null) return;
                later(() -> call(p, id));
            }
            case MESSAGES -> {
                if (id == null) return;
                conversation(p, id);
            }
            case CONTACTS -> {
                if (id == null) return;
                if (h.photo >= 0) {
                    int ph = h.photo;
                    later(() -> {
                        p.closeInventory();
                        Player to = Bukkit.getPlayer(id);
                        if (to == null) p.sendMessage(Msg.msg(data.name(id) + " went offline.", Msg.RED));
                        else plugin.texting().sendPhoto(p, to, ph);
                    });
                } else if (click.isShiftClick()) {
                    toggleBlock(p, me, id);
                    later(() -> openContacts(p, h.page, -1));
                } else {
                    later(() -> openContact(p, id));
                }
            }
            case CONTACT -> {
                UUID t = h.target;
                if (t == null) return;
                if (slot == CARD_TEXT) conversation(p, t);
                else if (slot == CARD_CALL) later(() -> call(p, t));
                else if (slot == CARD_PHOTO) later(() -> openGallery(p, 0, t));
                else if (slot == CARD_BLOCK) {
                    toggleBlock(p, me, t);
                    later(() -> openContact(p, t));
                } else return;
            }
            case GALLERY -> {
                if (photo == null) return;
                int ph = photo;
                if (h.target != null) {
                    UUID t = h.target;
                    later(() -> {
                        p.closeInventory();
                        Player to = Bukkit.getPlayer(t);
                        if (to == null) p.sendMessage(Msg.msg(data.name(t) + " went offline.", Msg.RED));
                        else plugin.texting().sendPhoto(p, to, ph);
                    });
                } else if (click == ClickType.SHIFT_RIGHT) {
                    me.gallery.remove(Integer.valueOf(ph));
                    data.markDirty();
                    p.sendMessage(Msg.msg("Deleted photo #" + ph + " from your Gallery.", NamedTextColor.GRAY));
                    later(() -> openGallery(p, h.page, null));
                } else if (click.isRightClick()) {
                    later(() -> openContacts(p, 0, ph));
                } else {
                    later(() -> {
                        p.closeInventory();
                        plugin.photos().give(p, ph, true);
                    });
                }
            }
            case SETTINGS -> {
                if (slot == SET_RINGTONE) {
                    me.ringtone = click.isRightClick() ? me.ringtone.previous() : me.ringtone.next();
                    data.markDirty();
                    me.ringtone.play(plugin, p);
                    later(() -> openSettings(p));
                    return;
                } else if (slot == SET_DND) {
                    me.dnd = !me.dnd;
                    data.markDirty();
                    p.sendMessage(Msg.msg(me.dnd ? "Do Not Disturb is on: nobody can reach you." : "Do Not Disturb is off.",
                            me.dnd ? Msg.GREEN : NamedTextColor.GRAY));
                    later(() -> openSettings(p));
                } else if (slot == SET_BLOCKED) {
                    later(() -> openBlocked(p, 0));
                } else if (slot == SET_WALLPAPER) {
                    int i = Math.max(0, WALLPAPERS.indexOf(me.wallpaper));
                    int n = WALLPAPERS.size();
                    me.wallpaper = WALLPAPERS.get(click.isRightClick() ? (i - 1 + n) % n : (i + 1) % n);
                    data.markDirty();
                    later(() -> openSettings(p));
                } else return;
            }
            case BLOCKED -> {
                if (id == null) return;
                me.blocked.remove(id);
                data.markDirty();
                p.sendMessage(Msg.msg("Unblocked " + data.name(id) + ".", Msg.GREEN));
                later(() -> openBlocked(p, h.page));
            }
            case CALL -> {
                if (slot == CALL_ACCEPT) later(() -> plugin.calls().accept(p));
                else if (slot == CALL_DECLINE || slot == CALL_MIDDLE) later(() -> plugin.calls().hangUp(p));
                else return;
            }
        }
        sound(p);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof Holder) e.setCancelled(true);
    }

    private void toggleBlock(Player p, PhoneData.Profile me, UUID id) {
        String name = plugin.data().name(id);
        if (me.blocked.remove(id)) {
            p.sendMessage(Msg.msg("Unblocked " + name + ". They can reach you again.", Msg.GREEN));
        } else {
            me.blocked.add(id);
            p.sendMessage(Msg.msg("Blocked " + name + ". They can't text or call you anymore.", Msg.RED));
        }
        plugin.data().markDirty();
    }

    private void call(Player p, UUID id) {
        Player to = Bukkit.getPlayer(id);
        if (to == null) {
            p.sendMessage(Msg.msg(plugin.data().name(id) + " is offline. You can only call players who are online.", Msg.RED));
            return;
        }
        plugin.calls().call(p, to); // the call screen opens by itself
    }

    /** Closes the phone and opens the conversation in chat. */
    private void conversation(Player p, UUID id) {
        later(() -> {
            p.closeInventory();
            plugin.texting().open(p, id);
        });
    }

    private void later(Runnable r) {
        Bukkit.getScheduler().runTask(plugin, r);
    }

    private static void sound(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.5f);
    }

    // ------------------------------------------------------------------ building

    /** Online players this player can see, except themselves, by name. */
    private static List<Player> contacts(Player p) {
        List<Player> list = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (!o.equals(p) && p.canSee(o)) list.add(o);
        }
        list.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return list;
    }

    private static Inventory inv(Holder h) {
        return h.inv;
    }

    /** A 6-row menu with the black phone frame, the status bar and a Home button. */
    private Holder frame(Screen screen, int page, String title, Player p) {
        Holder h = new Holder(screen, page);
        Inventory inv = Bukkit.createInventory(h, 54, Component.text("☎ ", Msg.BLUE)
                .append(Component.text(title, NamedTextColor.DARK_GRAY).decoration(TextDecoration.BOLD, true)));
        h.inv = inv;
        ItemStack body = named(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);
        for (int i = 0; i < 54; i++) inv.setItem(i, body);
        for (int s : SCREEN) inv.setItem(s, null);

        // the status bar: the time in your world, signal and new texts, like a real phone
        World w = p.getWorld();
        long ticks = w.getTime();
        int hours = (int) ((ticks / 1000 + 6) % 24);
        int minutes = (int) ((ticks % 1000) * 60 / 1000);
        String time = String.format(Locale.US, "%02d:%02d", hours, minutes);
        int unread = plugin.data().unreadTotal(p.getUniqueId());
        int online = contacts(p).size();
        List<Component> status = new ArrayList<>();
        status.add(gray("▂▄▆ " + online + " online"));
        status.add(unread > 0 ? green("✉ " + unread + " new") : gray("✉ no new texts"));
        if (plugin.calls().get(p.getUniqueId()) != null) status.add(green("☏ call"));
        inv.setItem(STATUS, named(Material.CLOCK, Component.text(time, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true), status, false));

        if (screen != Screen.HOME) {
            String label = screen == Screen.BLOCKED || screen == Screen.CONTACT ? "Back" : "Home";
            inv.setItem(HOME_BUTTON, named(Material.STONE_BUTTON, Component.text(label, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true),
                    List.of(), false));
        }
        return h;
    }

    /** Fills the empty screen with the player's wallpaper color. */
    private static void wallpaper(Inventory inv, PhoneData.Profile me) {
        ItemStack pane = named(wallpaperPane(me.wallpaper), Component.text(" "), List.of(), false);
        for (int s : SCREEN) if (inv.getItem(s) == null) inv.setItem(s, pane);
    }

    private static Material wallpaperPane(String color) {
        Material m = Material.matchMaterial(color + "_STAINED_GLASS_PANE");
        return m != null ? m : Material.LIGHT_BLUE_STAINED_GLASS_PANE;
    }

    /** LIGHT_BLUE -> Light blue */
    private static String pretty(String color) {
        String s = color.toLowerCase(Locale.ROOT).replace('_', ' ');
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Page arrows; returns the index of the first item on this page, or -1 when there's nothing to show. */
    private int paginate(Holder h, int size, String empty) {
        int per = SCREEN.length;
        int pages = Math.max(1, (size + per - 1) / per);
        int page = Math.max(0, Math.min(h.page, pages - 1));
        if (size == 0) {
            h.inv.setItem(22, named(Material.GRAY_STAINED_GLASS_PANE, Component.text(empty, NamedTextColor.GRAY), List.of(), false));
            return -1;
        }
        if (page > 0) h.inv.setItem(PREV, named(Material.ARROW, Component.text("← Page " + page, NamedTextColor.YELLOW), List.of(), false));
        if (page < pages - 1) h.inv.setItem(NEXT, named(Material.ARROW, Component.text("Page " + (page + 2) + " →", NamedTextColor.YELLOW), List.of(), false));
        return page * per;
    }

    /** An app icon. A count above 0 makes it glow and shows the number on it, like a badge. */
    private static ItemStack app(Material mat, String name, int count, List<Component> lore) {
        Component title = Component.text(name, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true);
        if (count > 0) title = title.append(Component.text("  (" + count + ")", Msg.GREEN));
        ItemStack it = named(mat, title, lore, count > 0);
        if (count > 1 && mat.getMaxStackSize() >= 64) it.setAmount(Math.min(64, count));
        return it;
    }

    private static Component gray(String s) {
        return Component.text(s, NamedTextColor.GRAY);
    }

    private static Component dark(String s) {
        return Component.text(s, NamedTextColor.DARK_GRAY);
    }

    private static Component green(String s) {
        return Component.text(s, Msg.GREEN);
    }

    private static Component red(String s) {
        return Component.text(s, Msg.RED);
    }

    /** "Click: do something" */
    private static Component click(String key, String what) {
        return Component.text(key, NamedTextColor.YELLOW).append(Component.text(what, NamedTextColor.GRAY));
    }

    private static ItemStack named(Material mat, Component name, List<Component> lore, boolean glint) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.plain(name));
        List<Component> l = new ArrayList<>();
        for (Component c : lore) l.add(Msg.plain(c));
        meta.lore(l);
        if (glint) meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack head(UUID id, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        meta.displayName(Msg.plain(name));
        List<Component> l = new ArrayList<>();
        for (Component c : lore) l.add(Msg.plain(c));
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }
}

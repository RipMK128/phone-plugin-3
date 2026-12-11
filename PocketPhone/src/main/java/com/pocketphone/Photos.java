package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.MapInitializeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Photos: each one is a 128x128 picture saved as plugins/PocketPhone/photos/&lt;id&gt;.png and shown on its own
 * Minecraft map, so a printed photo is a map you can hold or hang in an item frame.
 */
public final class Photos implements Listener {

    /** Draws a photo on a map once (the map keeps it). */
    private static final class PhotoRenderer extends MapRenderer {
        private final BufferedImage image;
        private boolean drawn;

        PhotoRenderer(BufferedImage image) {
            super(false);
            this.image = image;
        }

        @Override
        public void render(MapView map, MapCanvas canvas, Player player) {
            if (drawn) return;
            canvas.drawImage(0, 0, image);
            drawn = true;
        }
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)
            .withZone(ZoneId.systemDefault());

    private final PocketPhone plugin;
    private final File dir;
    private final NamespacedKey key;

    public Photos(PocketPhone plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "photos");
        this.key = new NamespacedKey(plugin, "photo");
    }

    /** After a restart: puts every photo back on its map. */
    public void loadAll() {
        for (PhoneData.Photo ph : plugin.data().photos()) {
            if (ph.mapId() < 0) continue;
            MapView v = Bukkit.getMap(ph.mapId());
            if (v != null) attach(v, ph.id());
        }
    }

    /** A photo map that loads later gets its picture too. */
    @EventHandler
    public void onMapInit(MapInitializeEvent e) {
        PhoneData.Photo ph = plugin.data().photoByMap(e.getMap().getId());
        if (ph != null) attach(e.getMap(), ph.id());
    }

    private boolean attach(MapView v, int photoId) {
        BufferedImage img = read(photoId);
        if (img == null) return false;
        setRenderer(v, img);
        return true;
    }

    private static void setRenderer(MapView v, BufferedImage img) {
        for (MapRenderer r : new ArrayList<>(v.getRenderers())) v.removeRenderer(r);
        v.addRenderer(new PhotoRenderer(img));
        v.setTrackingPosition(false);
        v.setUnlimitedTracking(false);
        v.setLocked(true);
    }

    private BufferedImage read(int id) {
        File f = new File(dir, id + ".png");
        if (!f.exists()) return null;
        try {
            return ImageIO.read(f);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Couldn't read photo " + f.getName(), ex);
            return null;
        }
    }

    /** Saves a new photo, gives it a map and puts it in the player's gallery. Null if it couldn't be saved. */
    public PhoneData.Photo save(Player p, BufferedImage img, Location where) {
        PhoneData data = plugin.data();
        int id = data.nextPhotoId();
        try {
            if (!dir.exists()) dir.mkdirs();
            ImageIO.write(img, "png", new File(dir, id + ".png"));
        } catch (IOException ex) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save photo " + id, ex);
            p.sendMessage(Msg.msg("Your photo couldn't be saved. Tell an admin to check the console.", Msg.RED));
            return null;
        }
        World w = where.getWorld() != null ? where.getWorld() : Bukkit.getWorlds().get(0);
        MapView v = Bukkit.createMap(w);
        setRenderer(v, img);
        PhoneData.Photo ph = new PhoneData.Photo(id, p.getUniqueId(), p.getName(), System.currentTimeMillis(),
                w.getName(), where.getBlockX(), where.getBlockY(), where.getBlockZ(), v.getId());
        data.addPhoto(ph);
        data.addToGallery(p.getUniqueId(), id);
        return ph;
    }

    /** True if the player took this photo or has it in their gallery. */
    public boolean has(UUID player, int id) {
        PhoneData.Photo ph = plugin.data().photo(id);
        if (ph == null) return false;
        if (ph.by().equals(player)) return true;
        PhoneData.Profile p = plugin.data().profile(player);
        return p != null && p.gallery.contains(id);
    }

    /** A printed photo: a map item that shows the picture. Null if the photo is gone. */
    public ItemStack item(int id) {
        PhoneData data = plugin.data();
        PhoneData.Photo ph = data.photo(id);
        if (ph == null) return null;
        MapView v = ph.mapId() < 0 ? null : Bukkit.getMap(ph.mapId());
        if (v == null) {
            // the map was lost (a world was deleted...): make a new one from the saved picture
            BufferedImage img = read(id);
            if (img == null) return null;
            World w = Bukkit.getWorld(ph.world());
            if (w == null) w = Bukkit.getWorlds().get(0);
            v = Bukkit.createMap(w);
            setRenderer(v, img);
            ph = new PhoneData.Photo(ph.id(), ph.by(), ph.byName(), ph.time(), ph.world(), ph.x(), ph.y(), ph.z(), v.getId());
            data.addPhoto(ph);
        }
        ItemStack it = new ItemStack(Material.FILLED_MAP);
        MapMeta meta = (MapMeta) it.getItemMeta();
        meta.setMapView(v);
        meta.displayName(Msg.plain(Component.text("◉ ", Msg.BLUE)
                .append(Component.text("Photo #" + id, Msg.LIGHT).decoration(TextDecoration.BOLD, true))));
        List<Component> lore = new ArrayList<>();
        lore.add(Msg.plain(Component.text("By " + ph.byName(), NamedTextColor.GRAY)));
        lore.add(Msg.plain(Component.text(DATE.format(Instant.ofEpochMilli(ph.time())), NamedTextColor.DARK_GRAY)));
        lore.add(Msg.plain(Component.text(ph.world() + "  " + ph.x() + ", " + ph.y() + ", " + ph.z(), NamedTextColor.DARK_GRAY)));
        lore.add(Component.empty());
        lore.add(Msg.plain(Component.text("Hold it to see the photo.", NamedTextColor.YELLOW)));
        lore.add(Msg.plain(Component.text("Put it in an item frame to hang it up.", NamedTextColor.GRAY)));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, id);
        it.setItemMeta(meta);
        return it;
    }

    /** Puts a printed copy of a photo in the player's inventory (or at their feet if it's full). */
    public void give(Player p, int id, boolean tell) {
        ItemStack it = item(id);
        if (it == null) {
            p.sendMessage(Msg.msg("That photo is gone.", Msg.RED));
            return;
        }
        for (ItemStack left : p.getInventory().addItem(it).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        if (tell) {
            p.sendMessage(Msg.msg("Printed photo #" + id + ". Hold it to see it, or hang it in an item frame.", Msg.GREEN));
            p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1.2f);
        }
    }
}

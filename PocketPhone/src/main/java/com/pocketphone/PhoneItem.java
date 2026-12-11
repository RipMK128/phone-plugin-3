package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * The phone item. Every player has one in the same hotbar slot (9 by default). It can't be moved, dropped,
 * placed or lost on death. Selecting its slot (pressing 9) opens the phone instead of holding it.
 */
public final class PhoneItem implements Listener {

    private final PocketPhone plugin;
    private final NamespacedKey key;

    public PhoneItem(PocketPhone plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "phone");
    }

    private int index() {
        return plugin.settings().index();
    }

    // ------------------------------------------------------------------ the item

    public ItemStack create(int unread) {
        Settings s = plugin.settings();
        Material mat = Material.matchMaterial(s.material == null ? "" : s.material);
        if (mat == null || !mat.isItem() || mat.isAir()) mat = Material.BLACK_STAINED_GLASS_PANE;
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        Component name = Component.text("☎ ", Msg.BLUE)
                .append(Component.text("Phone", Msg.LIGHT).decoration(TextDecoration.BOLD, true));
        if (unread > 0) name = name.append(Component.text("  (" + unread + " new)", Msg.GREEN));
        meta.displayName(Msg.plain(name));
        List<Component> lore = new ArrayList<>();
        lore.add(Msg.plain(Component.text("Press ", NamedTextColor.GRAY)
                .append(Component.text(String.valueOf(s.slot), NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, true))
                .append(Component.text(" to open your phone.", NamedTextColor.GRAY))));
        lore.add(Msg.plain(Component.text("Call, text, take photos and send them.", NamedTextColor.GRAY)));
        if (unread > 0) {
            lore.add(Component.empty());
            lore.add(Msg.plain(Component.text("✉ " + unread + " new text" + (unread == 1 ? "" : "s") + "!", Msg.GREEN)));
        }
        meta.lore(lore);
        if (unread > 0) meta.setEnchantmentGlintOverride(true);
        meta.setMaxStackSize(1);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        if (s.customModelData > 0) meta.setCustomModelData(s.customModelData);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    public boolean isPhone(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    /**
     * Makes sure the player has exactly one phone, in the phone slot. Whatever was in that slot moves to
     * a free spot in their inventory (or drops at their feet if it's full).
     */
    public void ensure(Player p) {
        PlayerInventory inv = p.getInventory();
        int idx = index();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (i != idx && isPhone(contents[i])) inv.setItem(i, null);
        }
        ItemStack old = inv.getItem(idx);
        if (!isPhone(old)) {
            inv.setItem(idx, create(plugin.data().unreadTotal(p.getUniqueId())));
            if (old != null && !old.getType().isAir()) {
                boolean dropped = false;
                for (ItemStack left : inv.addItem(old).values()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), left);
                    dropped = true;
                }
                p.sendMessage(Msg.msg("Your phone lives in hotbar slot " + plugin.settings().slot + ", so the item that was there "
                        + (dropped ? "dropped at your feet (your inventory is full)." : "moved into your inventory."), NamedTextColor.GRAY));
            }
        }
        if (inv.getHeldItemSlot() == idx) inv.setHeldItemSlot(idx == 0 ? 1 : 0);
    }

    /** Updates the phone's name and glow with the player's unread texts. */
    public void refresh(Player p) {
        PlayerInventory inv = p.getInventory();
        if (isPhone(inv.getItem(index()))) inv.setItem(index(), create(plugin.data().unreadTotal(p.getUniqueId())));
    }

    /** Takes every phone out of a player's inventory (when the plugin turns off). */
    public void removeAll(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isPhone(contents[i])) inv.setItem(i, null);
        }
    }

    /** Runs every 2 seconds: puts the phone back if something took it (/clear, creative mode...). */
    public void check() {
        int idx = index();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.hasPermission("pocketphone.use")) continue;
            PlayerInventory inv = p.getInventory();
            if (!isPhone(inv.getItem(idx)) || inv.getHeldItemSlot() == idx) ensure(p);
        }
    }

    // ------------------------------------------------------------------ pressing 9 opens it

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onHotbar(PlayerItemHeldEvent e) {
        if (e.getNewSlot() != index() || e.getNewSlot() == e.getPreviousSlot()) return;
        Player p = e.getPlayer();
        if (!p.hasPermission("pocketphone.use")) return;
        e.setCancelled(true); // stay on the slot they had
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) plugin.menu().pressed(p); // opens the phone, answers the call screen or takes the photo
        });
    }

    /** Right-clicking with the phone (if it ever ends up in a hand) opens it too. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() == null || !isPhone(e.getPlayer().getInventory().getItem(e.getHand()))) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                ensure(p);
                plugin.menu().pressed(p);
            }
        });
    }

    // ------------------------------------------------------------------ the phone stays put

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof PhoneMenu.Holder) return; // the menu blocks everything itself
        int idx = index();
        boolean phoneSlot = e.getClickedInventory() instanceof PlayerInventory && e.getSlot() == idx;
        boolean phoneHere = isPhone(e.getCurrentItem());
        boolean phoneOnCursor = isPhone(e.getCursor());
        boolean swapIntoPhoneSlot = (e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() == idx);
        if (!phoneSlot && !phoneHere && !phoneOnCursor && !swapIntoPhoneSlot) return;
        e.setCancelled(true);

        // clicking the phone in your inventory opens it
        if ((phoneSlot || phoneHere) && (e.getClick() == ClickType.LEFT || e.getClick() == ClickType.RIGHT)
                && e.getWhoClicked() instanceof Player p && p.hasPermission("pocketphone.use")) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) plugin.menu().pressed(p);
            });
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrag(InventoryDragEvent e) {
        if (isPhone(e.getOldCursor())) {
            e.setCancelled(true);
            return;
        }
        InventoryView view = e.getView();
        for (int raw : e.getRawSlots()) {
            Inventory at = view.getInventory(raw);
            if (at instanceof PlayerInventory && view.convertSlot(raw) == index()) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrop(PlayerDropItemEvent e) {
        if (isPhone(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSwapHands(PlayerSwapHandItemsEvent e) {
        if (isPhone(e.getMainHandItem()) || isPhone(e.getOffHandItem())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlace(BlockPlaceEvent e) {
        if (isPhone(e.getItemInHand())) e.setCancelled(true);
    }

    /** The phone never drops on death; you get it back when you respawn. */
    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::isPhone);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && p.hasPermission("pocketphone.use")) ensure(p);
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.data().profile(p.getUniqueId(), p.getName());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            if (p.hasPermission("pocketphone.use")) ensure(p);
            int unread = plugin.data().unreadTotal(p.getUniqueId());
            if (unread > 0) {
                p.sendMessage(Msg.msg(Component.text("You have " + unread + " new text" + (unread == 1 ? "" : "s") + ". Press ", Msg.GREEN)
                        .append(Component.text(String.valueOf(plugin.settings().slot), NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, true))
                        .append(Component.text(" to read.", Msg.GREEN))));
            }
        });
    }
}

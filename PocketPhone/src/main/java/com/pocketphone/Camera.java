package com.pocketphone;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The Camera app. It takes a real 128x128 picture of what the player is looking at: one ray per pixel finds the
 * block or mob there, colored like a Minecraft map, with light, shadows on the sides, fog, sky, sun and moon.
 * The picture is worked out a few rows per tick, so a photo takes about a second and doesn't lag the server.
 */
public final class Camera implements Listener {

    private record Target(BoundingBox box, String type, boolean player) {}

    private final PocketPhone plugin;
    /** Players with the camera open -> when it closes by itself. */
    private final Map<UUID, Long> viewfinder = new HashMap<>();
    /** Players whose photo is being worked out. */
    private final Set<UUID> developing = new HashSet<>();

    public Camera(PocketPhone plugin) {
        this.plugin = plugin;
    }

    public boolean active(Player p) {
        Long until = viewfinder.get(p.getUniqueId());
        if (until == null) return false;
        if (System.currentTimeMillis() > until) {
            viewfinder.remove(p.getUniqueId());
            return false;
        }
        return true;
    }

    /** Opens the camera: the phone closes and the next press of 9 (or left-click) takes the photo. */
    public void open(Player p) {
        Settings s = plugin.settings();
        if (!s.cameraEnabled) {
            p.sendMessage(Msg.msg("The camera is turned off on this server.", Msg.RED));
            return;
        }
        UUID id = p.getUniqueId();
        if (developing.contains(id)) {
            p.sendMessage(Msg.msg("Your last photo is still developing. One moment!", NamedTextColor.GRAY));
            return;
        }
        long until = System.currentTimeMillis() + s.cameraTimeout * 1000L;
        viewfinder.put(id, until);
        p.closeInventory();
        p.showTitle(Title.title(Component.text("◉", NamedTextColor.WHITE),
                Component.text("Aim, then press " + s.slot + " or left-click", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1500), Duration.ofMillis(300))));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.2f);
        new BukkitRunnable() {
            @Override
            public void run() {
                Long now = viewfinder.get(id);
                if (!p.isOnline() || now == null || now != until) {
                    cancel();
                    return;
                }
                if (System.currentTimeMillis() > until) {
                    viewfinder.remove(id);
                    p.sendMessage(Msg.msg("The camera closed.", NamedTextColor.GRAY));
                    cancel();
                    return;
                }
                p.sendActionBar(Component.text("◉ CAMERA", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true)
                        .append(Component.text("    " + s.slot + " or left-click: take the photo   ·   sneak: close", NamedTextColor.GRAY)));
            }
        }.runTaskTimer(plugin, 0L, 10L);
    }

    public void close(Player p) {
        if (viewfinder.remove(p.getUniqueId()) == null) return;
        p.sendActionBar(Component.empty());
        p.sendMessage(Msg.msg("Camera closed.", NamedTextColor.GRAY));
    }

    /** Takes the photo (only while the camera is open). */
    public void shoot(Player p) {
        if (viewfinder.remove(p.getUniqueId()) == null) return;
        developing.add(p.getUniqueId());
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1.4f);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f, 2.0f);
        p.showTitle(Title.title(Component.text("✦", NamedTextColor.WHITE), Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(100), Duration.ofMillis(250))));
        p.sendActionBar(Component.text("◉ Developing the photo...", NamedTextColor.GRAY));
        new Capture(p).runTaskTimer(plugin, 1L, 1L);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        if (e.isSneaking() && active(e.getPlayer())) close(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onLeftClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_AIR && e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (!active(p)) return;
        e.setCancelled(true);
        shoot(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        viewfinder.remove(e.getPlayer().getUniqueId());
        developing.remove(e.getPlayer().getUniqueId());
    }

    private void done(Player p, BufferedImage img, Location where) {
        developing.remove(p.getUniqueId());
        if (!p.isOnline()) return;
        PhoneData.Photo ph = plugin.photos().save(p, img, where);
        if (ph == null) return;
        plugin.photos().give(p, ph.id(), false);
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1.0f);
        p.sendActionBar(Component.text("◉ Photo saved! Hold it to see it.", Msg.GREEN));
        p.sendMessage(Msg.msg(Component.text("Photo #" + ph.id() + " is in your inventory and your Gallery! ", Msg.GREEN)
                .append(Msg.button("[Send it]", Msg.BLUE, "/phone sendphoto " + ph.id(), "Send this photo to someone"))
                .append(Component.text(" "))
                .append(Msg.button("[Take another]", NamedTextColor.WHITE, "/phone camera", "Open the camera again"))));
    }

    // ------------------------------------------------------------------ making the picture

    private final class Capture extends BukkitRunnable {
        private final Player p;
        private final World world;
        private final Location where;
        private final Vector origin;
        private final Vector forward;
        private final Vector right;
        private final Vector up;
        private final Vector sun;
        private final double tan;
        private final double maxDist;
        private final double daylight;
        private final double ambient;
        private final boolean storm;
        private final boolean underwater;
        private final int minY;
        private final int maxY;
        private final World.Environment env;
        private final int horizon;
        private final List<Target> targets = new ArrayList<>();
        private final BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        private int row;

        // the last block a ray hit
        private int hitRgb;
        private BlockFace hitFace = BlockFace.UP;
        private double hitDist;
        private double hitLight;

        Capture(Player p) {
            this.p = p;
            Settings s = plugin.settings();
            Location eye = p.getEyeLocation();
            world = eye.getWorld();
            where = p.getLocation();
            origin = eye.toVector();
            forward = eye.getDirection().normalize();
            double yaw = Math.toRadians(eye.getYaw());
            right = new Vector(-Math.cos(yaw), 0, -Math.sin(yaw)).normalize();
            up = right.clone().crossProduct(forward).normalize();
            tan = Math.tan(Math.toRadians(s.fieldOfView) / 2);
            maxDist = Math.max(16, Math.min(s.cameraDistance, Bukkit.getViewDistance() * 16));
            env = world.getEnvironment();
            storm = world.hasStorm();
            minY = world.getMinHeight();
            maxY = world.getMaxHeight();
            underwater = eye.getBlock().isLiquid();

            long time = world.getTime() % 24000;
            double day;
            if (time < 12000) day = 1.0;
            else if (time < 13800) day = 1.0 - (time - 12000) / 1800.0 * 0.8;
            else if (time < 22200) day = 0.2;
            else day = 0.2 + (time - 22200) / 1800.0 * 0.8;
            if (storm) day *= 0.7;
            daylight = env == World.Environment.NORMAL ? day : 0;
            ambient = env == World.Environment.NORMAL ? 0.05 : 0.45;
            double a = time / 24000.0 * 2 * Math.PI;
            sun = env == World.Environment.NORMAL ? new Vector(Math.cos(a), Math.sin(a), 0) : null;
            horizon = switch (env) {
                case NETHER -> rgb(60, 24, 20);
                case THE_END -> rgb(22, 16, 34);
                default -> {
                    double k = Math.max(0.1, daylight);
                    yield rgb(192 * k, 216 * k, 255 * k);
                }
            };

            // mobs and players in view (where they are right now)
            for (Entity e : world.getNearbyEntities(eye, maxDist, maxDist, maxDist)) {
                if (e.equals(p)) continue;
                if (!(e instanceof LivingEntity le)) continue;
                if (le.isInvisible()) continue;
                if (e instanceof Player o && (o.getGameMode() == GameMode.SPECTATOR || !p.canSee(o))) continue;
                targets.add(new Target(e.getBoundingBox().clone(), e.getType().getKey().getKey(), e instanceof Player));
            }
        }

        @Override
        public void run() {
            if (!p.isOnline()) {
                developing.remove(p.getUniqueId());
                cancel();
                return;
            }
            int rows = plugin.settings().rowsPerTick;
            for (int i = 0; i < rows && row < 128; i++, row++) {
                for (int x = 0; x < 128; x++) img.setRGB(x, row, pixel(x, row));
            }
            if (row >= 128) {
                cancel();
                done(p, img, where);
            }
        }

        private int pixel(int x, int y) {
            double sx = ((x + 0.5) / 64.0 - 1.0) * tan;
            double sy = (1.0 - (y + 0.5) / 64.0) * tan;
            Vector d = forward.clone().add(right.clone().multiply(sx)).add(up.clone().multiply(sy)).normalize();

            // the closest mob or player on this ray
            double limit = maxDist;
            Target hit = null;
            Vector hitPos = null;
            BlockFace hitSide = BlockFace.UP;
            for (Target t : targets) {
                RayTraceResult r = t.box().rayTrace(origin, d, limit);
                if (r == null) continue;
                double dist = r.getHitPosition().distance(origin);
                if (dist < limit) {
                    limit = dist;
                    hit = t;
                    hitPos = r.getHitPosition();
                    if (r.getHitBlockFace() != null) hitSide = r.getHitBlockFace();
                }
            }
            // a block in front of it wins
            if (traceBlocks(d, limit)) return shade(hitRgb, hitFace, hitLight, hitDist);
            if (hit != null) {
                double l = light(hitPos.getBlockX(), hitPos.getBlockY(), hitPos.getBlockZ(), null);
                return shade(entityColor(hit, hitPos.getY()), hitSide, l, limit);
            }
            return sky(d);
        }

        /** Walks the ray block by block. True (and the hit* fields set) if it hits a visible block. */
        private boolean traceBlocks(Vector d, double limit) {
            double ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();
            double dx = d.getX(), dy = d.getY(), dz = d.getZ();
            int bx = (int) Math.floor(ox), by = (int) Math.floor(oy), bz = (int) Math.floor(oz);
            int stepX = dx > 0 ? 1 : -1, stepY = dy > 0 ? 1 : -1, stepZ = dz > 0 ? 1 : -1;
            double tDeltaX = dx == 0 ? Double.MAX_VALUE : Math.abs(1 / dx);
            double tDeltaY = dy == 0 ? Double.MAX_VALUE : Math.abs(1 / dy);
            double tDeltaZ = dz == 0 ? Double.MAX_VALUE : Math.abs(1 / dz);
            double tMaxX = dx > 0 ? (bx + 1 - ox) / dx : dx < 0 ? (ox - bx) / -dx : Double.MAX_VALUE;
            double tMaxY = dy > 0 ? (by + 1 - oy) / dy : dy < 0 ? (oy - by) / -dy : Double.MAX_VALUE;
            double tMaxZ = dz > 0 ? (bz + 1 - oz) / dz : dz < 0 ? (oz - bz) / -dz : Double.MAX_VALUE;
            double t = 0;
            BlockFace enter = BlockFace.UP;
            int lastCx = Integer.MIN_VALUE, lastCz = Integer.MIN_VALUE;
            boolean loaded = false;

            for (int steps = 0; steps < 1024 && t <= limit; steps++) {
                if (by >= minY && by < maxY) {
                    int cx = bx >> 4, cz = bz >> 4;
                    if (cx != lastCx || cz != lastCz) {
                        loaded = world.isChunkLoaded(cx, cz);
                        lastCx = cx;
                        lastCz = cz;
                    }
                    if (!loaded) return false; // never load chunks just for a photo
                    Block b = world.getBlockAt(bx, by, bz);
                    if (!b.getType().isAir()) {
                        double hitT = -1;
                        BlockFace face = enter;
                        if (b.isLiquid()) {
                            if (!underwater) hitT = t;
                        } else {
                            BoundingBox box = b.getBoundingBox();
                            if (box.getVolume() > 0) {
                                RayTraceResult r = box.rayTrace(origin, d, limit);
                                if (r != null) {
                                    hitT = r.getHitPosition().distance(origin);
                                    if (r.getHitBlockFace() != null) face = r.getHitBlockFace();
                                }
                            }
                        }
                        if (hitT >= 0 && hitT <= limit) {
                            int rgb = b.getBlockData().getMapColor().asRGB();
                            if (rgb != 0) { // 0 = see-through on maps (glass, barriers...)
                                hitRgb = rgb;
                                hitFace = face;
                                hitDist = hitT;
                                hitLight = light(bx + face.getModX(), by + face.getModY(), bz + face.getModZ(), b);
                                return true;
                            }
                        }
                    }
                } else if ((by < minY && stepY < 0) || (by >= maxY && stepY > 0)) {
                    return false; // left the world
                }
                if (tMaxX < tMaxY && tMaxX < tMaxZ) {
                    bx += stepX;
                    t = tMaxX;
                    tMaxX += tDeltaX;
                    enter = stepX > 0 ? BlockFace.WEST : BlockFace.EAST;
                } else if (tMaxY < tMaxZ) {
                    by += stepY;
                    t = tMaxY;
                    tMaxY += tDeltaY;
                    enter = stepY > 0 ? BlockFace.DOWN : BlockFace.UP;
                } else {
                    bz += stepZ;
                    t = tMaxZ;
                    tMaxZ += tDeltaZ;
                    enter = stepZ > 0 ? BlockFace.NORTH : BlockFace.SOUTH;
                }
            }
            return false;
        }

        /** How lit a spot is, 0 to 1 (sky light counts less at night). */
        private double light(int x, int y, int z, Block hit) {
            int sky = 0, blk = 0;
            if (y >= maxY) {
                sky = 15;
            } else if (y >= minY && world.isChunkLoaded(x >> 4, z >> 4)) {
                Block b = world.getBlockAt(x, y, z);
                sky = b.getLightFromSky();
                blk = b.getLightFromBlocks();
                if (hit != null && b.getType().isOccluding()) {
                    sky = Math.max(sky, hit.getLightFromSky());
                    blk = Math.max(blk, hit.getLightFromBlocks());
                }
            }
            double l = Math.max(blk / 15.0, sky / 15.0 * daylight);
            return Math.max(l, ambient);
        }

        private int shade(int rgb, BlockFace face, double light, double dist) {
            double side = switch (face) {
                case UP -> 1.0;
                case DOWN -> 0.55;
                case NORTH, SOUTH -> 0.82;
                default -> 0.7;
            };
            double k = side * (0.15 + 0.85 * light);
            double r = ((rgb >> 16) & 255) * k, g = ((rgb >> 8) & 255) * k, b = (rgb & 255) * k;
            double fog = Math.min(0.85, Math.pow(dist / maxDist, 2) * 0.85);
            r = r * (1 - fog) + ((horizon >> 16) & 255) * fog;
            g = g * (1 - fog) + ((horizon >> 8) & 255) * fog;
            b = b * (1 - fog) + (horizon & 255) * fog;
            if (underwater) {
                r = r * 0.6 + 40 * 0.4;
                g = g * 0.6 + 70 * 0.4;
                b = b * 0.6 + 200 * 0.4;
            }
            return rgb(r, g, b);
        }

        private int sky(Vector d) {
            if (env == World.Environment.NETHER) return rgb(60, 24, 20);
            if (env == World.Environment.THE_END) return rgb(22, 16, 34);
            if (sun != null && !underwater) {
                double dot = d.dot(sun);
                if (dot > 0.9975) return rgb(255, 244, 190); // the sun
                if (-dot > 0.998) return rgb(225, 228, 240); // the moon
            }
            double h = d.getY();
            double r, g, b;
            if (h >= 0) {
                double k = Math.pow(h, 0.6);
                r = 192 + (110 - 192) * k;
                g = 216 + (160 - 216) * k;
                b = 255;
            } else {
                double k = Math.min(1, -h * 3);
                r = 192 + (70 - 192) * k;
                g = 216 + (80 - 216) * k;
                b = 255 + (100 - 255) * k;
            }
            if (storm) {
                r = r * 0.55 + 150 * 0.45;
                g = g * 0.55 + 150 * 0.45;
                b = b * 0.55 + 160 * 0.45;
            }
            double day = Math.max(0.08, daylight);
            if (underwater) return rgb(40 * day + 10, 70 * day + 15, 200 * day + 20);
            return rgb(r * day, g * day, b * day);
        }
    }

    /** A rough color for a mob, and a Steve-like look for players (face, shirt, pants). */
    private static int entityColor(Target t, double y) {
        if (t.player()) {
            double rel = (y - t.box().getMinY()) / Math.max(0.01, t.box().getHeight());
            if (rel > 0.75) return 0xC8966E;
            if (rel > 0.375) return 0x3FA8B8;
            return 0x3B3F9E;
        }
        return switch (t.type()) {
            case "zombie", "husk", "drowned", "zombie_villager" -> 0x4E7A3A;
            case "skeleton", "stray", "bogged" -> 0xC8C8C8;
            case "creeper" -> 0x5DB548;
            case "spider", "cave_spider" -> 0x3A322C;
            case "enderman" -> 0x161616;
            case "cow", "mooshroom" -> 0x4A3424;
            case "pig" -> 0xF0A0A0;
            case "sheep" -> 0xE8E8E8;
            case "chicken" -> 0xF2F2F2;
            case "villager", "wandering_trader" -> 0x8C6A4E;
            case "iron_golem" -> 0xD8D0C8;
            case "horse", "donkey", "mule", "camel" -> 0x8B5A2B;
            case "wolf", "polar_bear" -> 0xDDDDDD;
            case "cat", "ocelot", "fox" -> 0xD9853B;
            case "slime" -> 0x7CC36A;
            case "blaze" -> 0xE8B030;
            case "squid" -> 0x34506A;
            case "glow_squid" -> 0x2FB8A8;
            default -> 0x9A7A5A;
        };
    }

    private static int rgb(double r, double g, double b) {
        return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }
}

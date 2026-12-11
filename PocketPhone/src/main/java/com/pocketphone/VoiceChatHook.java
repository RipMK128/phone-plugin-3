package com.pocketphone;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Voice calls through Simple Voice Chat. A connected call puts both players in a hidden, password-locked voice
 * group of the "normal" type: they hear each other anywhere in the world, and players standing next to them still
 * hear them, like a real phone call. When the call ends they go back to the voice group they were in before.
 * <p>
 * PocketPhone only loads this class (by name) when the server has the voice chat plugin, so servers without it
 * never touch the voice chat classes.
 */
public final class VoiceChatHook implements Voice, VoicechatPlugin {

    private static final String GROUP_NAME = "Phone call";

    private final PocketPhone plugin;
    private volatile VoicechatServerApi api;
    /** player -> the id of their call's voice group */
    private final Map<UUID, UUID> callGroup = new HashMap<>();
    /** player -> the voice group they were in before the call, to put them back */
    private final Map<UUID, UUID> before = new HashMap<>();

    public VoiceChatHook(PocketPhone plugin) {
        this.plugin = plugin;
        BukkitVoicechatService service = plugin.getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) throw new IllegalStateException("the voice chat plugin's service isn't there");
        service.registerPlugin(this);
    }

    // ------------------------------------------------------------------ the voice chat plugin calls these

    @Override
    public String getPluginId() {
        return "pocketphone";
    }

    @Override
    public void initialize(VoicechatApi api) {
        if (api instanceof VoicechatServerApi server) this.api = server;
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, e -> api = e.getVoicechat());
        // a backup way to find the voice server, in case it started before PocketPhone was registered
        registration.registerEvent(MicrophonePacketEvent.class, e -> {
            if (api == null) api = e.getVoicechat();
        });
    }

    // ------------------------------------------------------------------ Voice

    @Override
    public boolean available() {
        return api != null;
    }

    @Override
    public boolean ready(UUID player) {
        VoicechatServerApi a = api;
        if (a == null) return false;
        try {
            VoicechatConnection c = a.getConnectionOf(player);
            return c != null && c.isInstalled() && c.isConnected() && !c.isDisabled();
        } catch (RuntimeException | LinkageError ex) {
            return false;
        }
    }

    @Override
    public boolean connect(UUID x, UUID y) {
        VoicechatServerApi a = api;
        if (a == null) return false;
        try {
            VoicechatConnection cx = a.getConnectionOf(x);
            VoicechatConnection cy = a.getConnectionOf(y);
            if (cx == null || cy == null) return false;
            Group group = newGroup(a);
            if (group == null) return false;
            remember(x, cx);
            remember(y, cy);
            callGroup.put(x, group.getId());
            callGroup.put(y, group.getId());
            cx.setGroup(group);
            cy.setGroup(group);
            return true;
        } catch (RuntimeException | LinkageError ex) {
            plugin.getLogger().log(Level.WARNING, "Couldn't start a voice call, so it's a text call", ex);
            disconnect(x);
            disconnect(y);
            return false;
        }
    }

    private void remember(UUID player, VoicechatConnection c) {
        Group g = c.getGroup();
        if (g != null) before.put(player, g.getId());
        else before.remove(player);
    }

    /** A new hidden voice group with a random password, so nobody else can join the call. */
    private Group newGroup(VoicechatServerApi a) {
        String password = UUID.randomUUID().toString();
        try {
            Group.Builder b = a.groupBuilder()
                    .setName(GROUP_NAME)
                    .setPassword(password)
                    .setPersistent(false)
                    .setType(Group.Type.NORMAL);
            try {
                b = b.setHidden(true); // not in other players' group list
            } catch (LinkageError olderVoiceChat) {
                // an older voice chat without hidden groups: the group shows in the list, but it's locked
            }
            return b.build();
        } catch (LinkageError olderVoiceChat) {
            // a much older voice chat without the group builder
            return a.createGroup(GROUP_NAME, password, false);
        }
    }

    @Override
    public void disconnect(UUID player) {
        UUID group = callGroup.remove(player);
        UUID previous = before.remove(player);
        VoicechatServerApi a = api;
        if (group == null || a == null) return;
        try {
            VoicechatConnection c = a.getConnectionOf(player);
            if (c == null) return; // they left; the voice chat takes them out of the group by itself
            Group now = c.getGroup();
            if (now == null || !now.getId().equals(group)) return; // they already left the call's group themselves
            Group back = previous == null ? null : a.getGroup(previous);
            c.setGroup(back); // the empty call group is removed by the voice chat
        } catch (RuntimeException | LinkageError ex) {
            plugin.getLogger().log(Level.FINE, "Couldn't end a voice call cleanly", ex);
        }
    }

    @Override
    public void shutdown() {
        for (UUID p : new ArrayList<>(callGroup.keySet())) disconnect(p);
        try {
            plugin.getServer().getServicesManager().unregister(this);
        } catch (RuntimeException ignored) {
            // nothing to undo
        }
    }
}

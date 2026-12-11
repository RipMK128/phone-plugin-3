package com.pocketphone;

import java.util.UUID;

/**
 * Voice for calls. {@code VoiceChatHook} uses the Simple Voice Chat plugin when the server has it; without it,
 * {@link #NONE} is used and calls stay a private text line in chat. Only VoiceChatHook touches the voice chat
 * classes (and it's loaded by name), so PocketPhone also runs on servers without Simple Voice Chat.
 */
public interface Voice {

    /** True if Simple Voice Chat is installed and working on this server. */
    boolean available();

    /** True if the player has the voice chat mod and is connected to voice chat right now. */
    boolean ready(UUID player);

    /** Puts two players on a private voice line. False if it couldn't (then the call is a text call). */
    boolean connect(UUID a, UUID b);

    /** Takes a player off their call's voice line, back into the voice group they were in before the call. */
    void disconnect(UUID player);

    /** The plugin is turning off. */
    void shutdown();

    /** No voice chat on this server. */
    Voice NONE = new Voice() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public boolean ready(UUID player) {
            return false;
        }

        @Override
        public boolean connect(UUID a, UUID b) {
            return false;
        }

        @Override
        public void disconnect(UUID player) {
        }

        @Override
        public void shutdown() {
        }
    };
}

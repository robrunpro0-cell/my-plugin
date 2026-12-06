package com.smp.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

/** Small helper for prefixed chat messages that use & colour codes. */
final class Msg {
    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    static final String PREFIX = "&8[&6SMP&8]&r ";

    private Msg() {}

    static Component c(String text) {
        return AMP.deserialize(PREFIX + text);
    }

    static void send(CommandSender to, String text) {
        to.sendMessage(c(text));
    }

    static void broadcast(String text) {
        Bukkit.broadcast(c(text));
    }
}

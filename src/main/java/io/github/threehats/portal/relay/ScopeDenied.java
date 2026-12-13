package io.github.threehats.portal.relay;

/** Fired when the relay refuses a call of this guild because its key lacks a scope. */
public record ScopeDenied(String guildId) {}

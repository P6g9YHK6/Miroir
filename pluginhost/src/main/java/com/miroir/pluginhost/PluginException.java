package com.miroir.pluginhost;

/** A plugin that can't be installed or loaded, and why. */
public final class PluginException extends Exception {
    public PluginException(String message) { super(message); }

    public PluginException(String message, Throwable cause) { super(message, cause); }
}

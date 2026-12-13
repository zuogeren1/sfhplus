package me.aleksilassila.litematica.printer.config;

import fi.dy.masa.malilib.config.options.ConfigBoolean;
import fi.dy.masa.malilib.config.options.ConfigBooleanHotkeyed;

public class Configs {
    public static class Core {
        public static final ConfigBooleanHotkeyed WORK_SWITCH = new ConfigBooleanHotkeyed();
    }

    public static class Placement {
        public static final ConfigBoolean QUICK_SHULKER = new ConfigBoolean();
    }
}

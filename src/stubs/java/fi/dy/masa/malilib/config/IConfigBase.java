package fi.dy.masa.malilib.config;

public interface IConfigBase {
    String getName();

    String getTranslatedName();

    void markDirty();
}

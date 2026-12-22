package me.aleksilassila.litematica.printer.interaction;

public interface MiningInteractionPort {
    void isDestroying(boolean destroying);

    void destroyProgress(float progress);
}

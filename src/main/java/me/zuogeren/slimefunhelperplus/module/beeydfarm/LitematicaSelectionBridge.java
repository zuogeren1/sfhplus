package me.zuogeren.slimefunhelperplus.module.beeydfarm;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.AreaSelectionSimple;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.selection.SelectionManager;
import fi.dy.masa.litematica.selection.SelectionMode;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/**
 * 隔离对 Litematica 选区类的直接引用，保证未安装投影模组时不会触发类加载失败。
 */
final class LitematicaSelectionBridge {
    private LitematicaSelectionBridge() {}

    static boolean isLitematicaLoaded() {
        return FabricLoader.getInstance().isModLoaded("litematica")
                && FabricLoader.getInstance().isModLoaded("malilib");
    }

    static List<BeeWorkArea.IntBox> collectWoodenStickSelectionBoxes() {
        if (!isLitematicaLoaded()) {
            return List.of();
        }
        return Holder.readBoxes();
    }

    private static final class Holder {
        private static List<BeeWorkArea.IntBox> readBoxes() {
            List<BeeWorkArea.IntBox> result = new ArrayList<>();
            try {
                SelectionManager selectionManager = DataManager.getSelectionManager();
                if (selectionManager == null) {
                    return result;
                }
                AreaSelection selection = selectionManager.getCurrentSelection();
                if (selection == null) {
                    return result;
                }
                if (selectionManager.getSelectionMode() == SelectionMode.NORMAL) {
                    List<Box> regionBoxes = selection.getAllSubRegionBoxes();
                    if (regionBoxes != null) {
                        for (Box box : regionBoxes) {
                            BeeWorkArea.IntBox parsed = toIntBox(box);
                            if (parsed != null) {
                                result.add(parsed);
                            }
                        }
                    }
                } else {
                    AreaSelectionSimple simpleArea = DataManager.getSimpleArea();
                    if (simpleArea != null) {
                        BeeWorkArea.IntBox parsed = toIntBox(selection.getSubRegionBox(simpleArea.getName()));
                        if (parsed != null) {
                            result.add(parsed);
                        }
                    }
                }
            } catch (Throwable ignored) {
                return List.of();
            }
            return result;
        }

        @Nullable
        private static BeeWorkArea.IntBox toIntBox(@Nullable Box box) {
            if (box == null || box.getPos1() == null || box.getPos2() == null) {
                return null;
            }
            BlockPos p1 = box.getPos1();
            BlockPos p2 = box.getPos2();
            return new BeeWorkArea.IntBox(
                    Math.min(p1.getX(), p2.getX()),
                    Math.min(p1.getY(), p2.getY()),
                    Math.min(p1.getZ(), p2.getZ()),
                    Math.max(p1.getX(), p2.getX()),
                    Math.max(p1.getY(), p2.getY()),
                    Math.max(p1.getZ(), p2.getZ()));
        }
    }
}

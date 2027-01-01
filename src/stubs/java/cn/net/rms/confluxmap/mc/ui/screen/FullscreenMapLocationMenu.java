package cn.net.rms.confluxmap.mc.ui.screen;

import java.util.OptionalInt;

/**
 * conflux-map 右键位置菜单（编译期桩，不参与打包；0.1.16+）。
 * 真实类及其嵌套类型 {@link Bounds} / {@link Target} 均为包级私有，仅可在合并进目标包的 Mixin 内直接访问。
 */
public class FullscreenMapLocationMenu {
    public static class Bounds {
        private final int x;
        private final int y;
        private final int width;
        private final int height;

        public Bounds(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        public int x() {
            return x;
        }

        public int y() {
            return y;
        }

        public int width() {
            return width;
        }

        public int height() {
            return height;
        }

        int buttonX() {
            return x;
        }

        int buttonY(int index) {
            return y;
        }

        int buttonWidth() {
            return width;
        }

        boolean contains(double mouseX, double mouseY) {
            return false;
        }
    }

    public static class Target {
        private final int blockX;
        private final int blockZ;

        public Target(int blockX, int blockZ) {
            this.blockX = blockX;
            this.blockZ = blockZ;
        }

        public int blockX() {
            return blockX;
        }

        public int blockZ() {
            return blockZ;
        }

        OptionalInt blockY() {
            return OptionalInt.empty();
        }
    }
}

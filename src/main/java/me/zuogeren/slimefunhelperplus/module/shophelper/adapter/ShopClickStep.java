package me.zuogeren.slimefunhelperplus.module.shophelper.adapter;

import net.minecraft.world.inventory.ContainerInput;

/**
 * 描述一次发往服务端容器菜单的点击动作。
 *
 * @param slotIndex 容器全局槽位索引（含上下半区）
 * @param button 鼠标键：0=左键，1=右键
 * @param inputType 容器点击类型（通常为 {@link ContainerInput#PICKUP}）
 * @param amountHint 若为交易按钮，记录该按钮对应的交易数量；其他动作可为 0
 * @param description 调试日志用的简短说明
 */
public record ShopClickStep(
        int slotIndex, int button, ContainerInput inputType, int amountHint, String description) {}

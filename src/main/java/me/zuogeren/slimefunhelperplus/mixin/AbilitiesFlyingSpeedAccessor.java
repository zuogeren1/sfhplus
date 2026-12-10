package me.zuogeren.slimefunhelperplus.mixin;

import net.minecraft.world.entity.player.Abilities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 直接读写 {@link Abilities#flyingSpeed} 底层字段，避免触发其他 mod 对 getter/setter 的钩子。 */
@Mixin(Abilities.class)
public interface AbilitiesFlyingSpeedAccessor {

    @Accessor("flyingSpeed")
    float sfhplus$getRawFlyingSpeed();

    @Accessor("flyingSpeed")
    void sfhplus$setRawFlyingSpeed(float flyingSpeed);
}

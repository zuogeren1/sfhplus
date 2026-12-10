package me.zuogeren.slimefunhelperplus.mixin;

import me.matl114.events.Event;
import me.matl114.hacks.modules.move.Flight;
import me.matl114.hacks.utils.entity.LegalMovementManager;
import me.matl114.managers.config.EnumRef;
import me.matl114.managers.config.FlagRef;
import me.zuogeren.slimefunhelperplus.module.settings.PluginSettingsModule;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在插件 {@code Settings} 开启「重写宿主创造飞行」时，把宿主 {@link Flight} 的 {@code CREATIVE} 模式
 * 还原为原版创造飞行物理，并在未启用宿主「覆写飞行速度」时不再覆写 {@link Abilities#flyingSpeed}，
 * 以便 Tweakeroo 等其他 mod 正常调节飞行速度。
 */
@Mixin(value = Flight.class, remap = false)
public abstract class FlightCreativeRewriteMixin {

    @Shadow
    private Vec3 pendingFlightVelocity;

    @Shadow
    private Float overrideFlyingSpeed;

    @Shadow
    private float serverFlySpeed;

    @Shadow
    private Abilities modifiedAbilities;

    @Shadow
    private float originalFlySpeed;

    @Shadow
    @Final
    public EnumRef<Flight.Mode> flightMode;

    @Shadow
    @Final
    public EnumRef<Flight.AntiKickMode> antiKickMode;

    @Shadow
    @Final
    public FlagRef overrideFlySpeed;

    @Shadow
    public boolean serverSideCanFly;

    @Shadow
    public abstract double getOverridingFlySpeed();

    @Shadow
    public abstract void dispatchAntiKick(LocalPlayer player);

    @Inject(
            method = "onAbility(Lme/matl114/events/Event;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private void sfhplus$onAbility(
            Event<ClientboundPlayerAbilitiesPacket> event, CallbackInfo ci) {
        if (!PluginSettingsModule.isVanillaCreativeFlightEnabled()) {
            return;
        }
        ClientboundPlayerAbilitiesPacket packet = event.context();
        serverSideCanFly = packet.canFly();
        serverFlySpeed = packet.getFlyingSpeed();
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            Abilities abilities = player.getAbilities();
            abilities.instabuild = packet.canInstabuild();
            abilities.invulnerable = packet.isInvulnerable();
            if (!((Flight) (Object) this).isActive()) {
                abilities.mayfly = packet.canFly();
            }
            if (abilities == modifiedAbilities) {
                originalFlySpeed = serverFlySpeed;
            }
            if (overrideFlyingSpeed != null) {
                overrideFlyingSpeed = serverFlySpeed;
            } else if (!overrideFlySpeed.get()) {
                abilities.setFlyingSpeed(serverFlySpeed);
            }
            abilities.setWalkingSpeed(packet.getWalkingSpeed());
        }
        event.cancel();
        ci.cancel();
    }

    @Inject(
            method = "applyPreTickModify(Lme/matl114/events/Event;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private void sfhplus$rewriteCreativeFlight(
            Event<LegalMovementManager> movementManagerEvent, CallbackInfo ci) {
        if (!PluginSettingsModule.isVanillaCreativeFlightEnabled()) {
            return;
        }
        if (flightMode.get() != Flight.Mode.CREATIVE) {
            return;
        }
        LocalPlayer player = movementManagerEvent.context.playerStatus.entity;
        Abilities abilities = player.getAbilities();
        // 不设置 pendingFlightVelocity，让后续 Player#travel 与 LocalPlayer#aiStep 按原版物理推进
        pendingFlightVelocity = null;
        if (modifiedAbilities != null) {
            ((AbilitiesFlyingSpeedAccessor) modifiedAbilities).sfhplus$setRawFlyingSpeed(originalFlySpeed);
            modifiedAbilities = null;
        }
        if (((Flight) (Object) this).isActive()) {
            if (!abilities.mayfly) {
                abilities.mayfly = true;
            }
        } else {
            abilities.mayfly = serverSideCanFly;
        }
        if (overrideFlySpeed.get()) {
            if (overrideFlyingSpeed == null) {
                overrideFlyingSpeed = ((AbilitiesFlyingSpeedAccessor) abilities).sfhplus$getRawFlyingSpeed();
            }
            abilities.setFlyingSpeed((float) getOverridingFlySpeed());
        } else if (overrideFlyingSpeed != null) {
            ((AbilitiesFlyingSpeedAccessor) abilities).sfhplus$setRawFlyingSpeed(overrideFlyingSpeed);
            overrideFlyingSpeed = null;
        }
        if (antiKickMode.get() != Flight.AntiKickMode.PACKET) {
            dispatchAntiKick(player);
        }
        ci.cancel();
    }

    @Inject(
            method = "postTick(Lme/matl114/events/Event;Z)Z",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private void sfhplus$restoreRawFlyingSpeed(
            Event<LegalMovementManager> movementManagerEvent,
            boolean enabledThisTick,
            CallbackInfoReturnable<Boolean> cir) {
        if (!PluginSettingsModule.isVanillaCreativeFlightEnabled() || overrideFlyingSpeed == null) {
            return;
        }
        Abilities abilities = movementManagerEvent.context.playerStatus.entity.getAbilities();
        ((AbilitiesFlyingSpeedAccessor) abilities).sfhplus$setRawFlyingSpeed(overrideFlyingSpeed);
        overrideFlyingSpeed = null;
        cir.setReturnValue(true);
    }
}

package me.zuogeren.slimefunhelperplus.mixin;

import com.mojang.blaze3d.platform.InputConstants;
//#if MC >= 260300
//$$ import java.nio.ByteBuffer;
//$$ import me.zuogeren.slimefunhelperplus.module.patches.HostPatchesModule;
//$$ import org.lwjgl.sdl.SDLKeyboard;
//$$ import org.spongepowered.asm.mixin.injection.At;
//$$ import org.spongepowered.asm.mixin.injection.Inject;
//$$ import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//#endif
import org.spongepowered.asm.mixin.Mixin;

/**
 * 兜底拦截 26.3+（SDL）下传入 {@code InputConstants#isKeyDown(int)} 的越界键码（如 {@code -1}）。
 * SDL 下 {@code InputConstants.UNKNOWN} 为 {@code 0}，{@code KeyMapping#shouldSetOnIngameFocus()} 仅跳过 {@code 0}，
 * 传入负键码或越界键码会导致 {@code SDLKeyboard.SDL_GetKeyboardState().get(key)} 抛出 {@code IndexOutOfBoundsException}。
 */
@Mixin(InputConstants.class)
public abstract class InputConstantsKeyGuardMixin {

    //#if MC >= 260300
    //$$ @Inject(method = "isKeyDown(I)Z", at = @At("HEAD"), cancellable = true, require = 0)
    //$$ private static void sfhplus$guardInvalidScancode(int key, CallbackInfoReturnable<Boolean> cir) {
    //$$     if (!HostPatchesModule.isSdlKeyGuardEnabled()) {
    //$$         return;
    //$$     }
    //$$     ByteBuffer keyboardState = SDLKeyboard.SDL_GetKeyboardState();
    //$$     if (keyboardState == null || key < 0 || key >= keyboardState.limit()) {
    //$$         cir.setReturnValue(false);
    //$$     }
    //$$ }
    //#endif
}

package me.zuogeren.slimefunhelperplus.module.quickmenu;

/**
 * 挂到 Quick Menu {@code CommandActionData} 上的内部访问接口，用于标记并承载 SlimeFunHelper+ 界面打开动作。
 */
public interface QuickMenuSfhActionAccess {
    void sfhplus$setScreenId(String screenId);

    String sfhplus$getScreenId();
}

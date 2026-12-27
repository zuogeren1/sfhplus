package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.Locale;
import org.jetbrains.annotations.Nullable;

/**
 * 单个后台挂机小号的持久化档案。
 *
 * <p>{@code serverAddress} 与 {@code joinCommands} 留空时自动沿用 {@link AfkBotModule} 的全局默认配置。
 */
public final class AfkBotProfile {
    public static final int MAX_ID_LENGTH = 32;

    public String id = "AfkBot";
    public AfkBotModule.AccountMode accountMode = AfkBotModule.AccountMode.OFFLINE;
    public String offlineUsername = "AfkBot";
    public String iasAccount = "";
    public String iasPassword = "";
    public String serverAddress = "";
    public String joinCommands = "";

    public AfkBotProfile() {}

    public AfkBotProfile(
            String id,
            AfkBotModule.AccountMode accountMode,
            String offlineUsername,
            String iasAccount,
            String iasPassword,
            String serverAddress,
            String joinCommands) {
        this.id = id;
        this.accountMode = accountMode;
        this.offlineUsername = offlineUsername;
        this.iasAccount = iasAccount;
        this.iasPassword = iasPassword;
        this.serverAddress = serverAddress;
        this.joinCommands = joinCommands;
    }

    public AfkBotProfile copy() {
        return new AfkBotProfile(
                this.id,
                this.accountMode,
                this.offlineUsername,
                this.iasAccount,
                this.iasPassword,
                this.serverAddress,
                this.joinCommands);
    }

    public AfkBotProfile normalized() {
        AfkBotProfile out = copy();
        out.id = sanitizeId(out.id);
        if (out.id.isEmpty()) {
            out.id = "AfkBot";
        }
        if (out.accountMode == null) {
            out.accountMode = AfkBotModule.AccountMode.OFFLINE;
        }
        out.offlineUsername = safeTrim(out.offlineUsername);
        if (out.offlineUsername.isEmpty()) {
            out.offlineUsername = "AfkBot";
        }
        out.iasAccount = safeTrim(out.iasAccount);
        out.iasPassword = out.iasPassword == null ? "" : out.iasPassword;
        out.serverAddress = safeTrim(out.serverAddress);
        out.joinCommands = out.joinCommands == null ? "" : out.joinCommands.trim();
        return out;
    }

    public String accountDisplay() {
        if (accountMode == AfkBotModule.AccountMode.IAS) {
            String acc = safeTrim(iasAccount);
            return "IAS: " + (acc.isEmpty() ? "未填写" : acc);
        }
        String name = safeTrim(offlineUsername);
        return "离线: " + (name.isEmpty() ? "未填写" : name);
    }

    public String effectiveAccountKey() {
        if (accountMode == AfkBotModule.AccountMode.IAS) {
            return "ias:" + safeTrim(iasAccount).toLowerCase(Locale.ROOT);
        }
        return "offline:" + safeTrim(offlineUsername).toLowerCase(Locale.ROOT);
    }

    public static String sanitizeId(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.trim().replaceAll("\\s+", "_");
        if (cleaned.length() > MAX_ID_LENGTH) {
            cleaned = cleaned.substring(0, MAX_ID_LENGTH);
        }
        return cleaned;
    }

    public static @Nullable String validate(AfkBotProfile profile) {
        if (profile == null) {
            return "小号配置为空";
        }
        String cleanId = sanitizeId(profile.id);
        if (cleanId.isEmpty()) {
            return "小号名称不能为空";
        }
        if ("all".equalsIgnoreCase(cleanId)) {
            return "小号名称不能使用保留字 all";
        }
        AfkBotModule.AccountMode mode =
                profile.accountMode == null ? AfkBotModule.AccountMode.OFFLINE : profile.accountMode;
        if (mode == AfkBotModule.AccountMode.OFFLINE) {
            String user = safeTrim(profile.offlineUsername);
            if (user.isEmpty()) {
                return "离线用户名不能为空";
            }
            if (user.length() > 16) {
                return "离线用户名长度不能超过 16 个字符";
            }
        } else {
            String ias = safeTrim(profile.iasAccount);
            if (ias.isEmpty()) {
                return "IAS 账号名或序号不能为空";
            }
        }
        return null;
    }

    private static String safeTrim(@Nullable String s) {
        return s == null ? "" : s.trim();
    }
}

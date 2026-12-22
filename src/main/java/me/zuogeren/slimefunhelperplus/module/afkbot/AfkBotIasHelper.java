package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.UUIDUtil;

/**
 * 通过反射复用可选安装的 IAS (9.0.8+) 账号存储与登录流程，不增加硬依赖或编译桩。
 */
public final class AfkBotIasHelper {
    public record BotCredentials(String name, UUID uuid, String accessToken, boolean online) {}

    public record IasAccountInfo(
            int index, String name, UUID uuid, String type, boolean online, boolean requiresPassword) {}

    private AfkBotIasHelper() {}

    public static boolean isIasLoaded() {
        return FabricLoader.getInstance().isModLoaded("ias");
    }

    public static BotCredentials offline(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("离线用户名不能为空");
        }
        if (name.length() > 16) {
            throw new IllegalArgumentException("离线用户名长度不能超过 16 个字符");
        }
        return new BotCredentials(name, UUIDUtil.createOfflinePlayerUUID(name), "", false);
    }

    public static List<IasAccountInfo> listAccounts() {
        List<IasAccountInfo> result = new ArrayList<>();
        if (!isIasLoaded()) {
            return result;
        }
        try {
            List<?> accounts = readAccountsList();
            for (int i = 0; i < accounts.size(); i++) {
                Object acc = accounts.get(i);
                String name = String.valueOf(acc.getClass().getMethod("name").invoke(acc));
                UUID uuid = (UUID) acc.getClass().getMethod("uuid").invoke(acc);
                String type = String.valueOf(acc.getClass().getMethod("type").invoke(acc));
                boolean online = (boolean) acc.getClass().getMethod("online").invoke(acc);
                boolean requiresPwd = online && isPasswordEncrypted(acc);
                result.add(new IasAccountInfo(i, name, uuid, type, online, requiresPwd));
            }
        } catch (Throwable ignored) {
            // IAS 版本结构变化或尚未初始化时返回已解析条目
        }
        return result;
    }

    public static BotCredentials resolveIasAccount(String selector, String password, long timeoutMillis)
            throws Exception {
        if (!isIasLoaded()) {
            throw new IllegalStateException("未安装 In-Game Account Switcher (ias) 模组");
        }
        String key = selector == null ? "" : selector.trim();
        if (key.isEmpty()) {
            throw new IllegalArgumentException("请先在配置中填写 IAS 账号名或序号");
        }
        List<?> accounts = readAccountsList();
        if (accounts.isEmpty()) {
            throw new IllegalStateException("IAS 账号列表为空");
        }
        Object target = findAccount(accounts, key);
        if (target == null) {
            throw new IllegalArgumentException("找不到匹配的 IAS 账号: " + key);
        }
        String name = String.valueOf(target.getClass().getMethod("name").invoke(target));
        UUID uuid = (UUID) target.getClass().getMethod("uuid").invoke(target);
        boolean online = (boolean) target.getClass().getMethod("online").invoke(target);
        if (!online) {
            return new BotCredentials(name, uuid, "", false);
        }
        return loginMicrosoft(target, password, timeoutMillis);
    }

    private static List<?> readAccountsList() throws Exception {
        ClassLoader cl = AfkBotIasHelper.class.getClassLoader();
        Class<?> storageCls = Class.forName("ru.vidtu.ias.config.IASStorage", true, cl);
        Object value = storageCls.getField("ACCOUNTS").get(null);
        return value instanceof List<?> list ? list : List.of();
    }

    private static Object findAccount(List<?> accounts, String key) throws Exception {
        try {
            int idx = Integer.parseInt(key);
            if (idx >= 0 && idx < accounts.size()) {
                return accounts.get(idx);
            }
        } catch (NumberFormatException ignored) {
            // 非纯数字则按名字匹配
        }
        for (Object acc : accounts) {
            String name = String.valueOf(acc.getClass().getMethod("name").invoke(acc));
            if (name.equalsIgnoreCase(key)) {
                return acc;
            }
        }
        return null;
    }

    private static boolean isPasswordEncrypted(Object account) {
        try {
            var field = account.getClass().getDeclaredField("data");
            field.setAccessible(true);
            Object raw = field.get(account);
            if (!(raw instanceof byte[] bytes) || bytes.length < 2) {
                return false;
            }
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                return "ias:password_crypt_v1".equals(in.readUTF());
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static BotCredentials loginMicrosoft(Object account, String password, long timeoutMillis)
            throws Exception {
        ClassLoader cl = AfkBotIasHelper.class.getClassLoader();
        Class<?> handlerCls = Class.forName("ru.vidtu.ias.auth.LoginHandler", true, cl);
        Class<?> accountCls = Class.forName("ru.vidtu.ias.account.Account", true, cl);
        CompletableFuture<BotCredentials> future = new CompletableFuture<>();
        String pwd = password == null ? "" : password;

        InvocationHandler ih = (proxy, method, args) -> {
            String m = method.getName();
            if ("password".equals(m)) {
                if (pwd.isEmpty()) {
                    future.completeExceptionally(new IllegalStateException("该 IAS 账号使用密码加密，请填写 ias-password"));
                    return CompletableFuture.completedFuture(null);
                }
                return CompletableFuture.completedFuture(pwd.toCharArray());
            }
            if ("success".equals(m) && args != null && args.length >= 1 && args[0] != null) {
                Object data = args[0];
                String loginName = String.valueOf(data.getClass().getMethod("name").invoke(data));
                UUID loginUuid = (UUID) data.getClass().getMethod("uuid").invoke(data);
                String token = String.valueOf(data.getClass().getMethod("token").invoke(data));
                boolean isOnline = (boolean) data.getClass().getMethod("online").invoke(data);
                future.complete(new BotCredentials(loginName, loginUuid, token, isOnline));
                return null;
            }
            if ("error".equals(m) && args != null && args.length >= 1) {
                Throwable err = args[0] instanceof Throwable t ? t : new RuntimeException(String.valueOf(args[0]));
                future.completeExceptionally(err);
                return null;
            }
            if ("stage".equals(m) || "close".equals(m)) {
                return null;
            }
            if ("cancelled".equals(m)) {
                return false;
            }
            if ("toString".equals(m)) {
                return "AfkBotIasLoginHandler";
            }
            if ("hashCode".equals(m)) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(m)) {
                return proxy == (args != null && args.length > 0 ? args[0] : null);
            }
            return method.getReturnType() == boolean.class ? false : null;
        };

        Object handler = Proxy.newProxyInstance(cl, new Class<?>[] {handlerCls}, ih);
        try {
            Method login2 = accountCls.getMethod("login", handlerCls, Runnable.class);
            login2.invoke(account, handler, (Runnable) () -> {});
        } catch (NoSuchMethodException fallback) {
            Method login1 = accountCls.getMethod("login", handlerCls);
            login1.invoke(account, handler);
        }
        return future.get(Math.max(5_000L, timeoutMillis), TimeUnit.MILLISECONDS);
    }

    /** 保留给诊断用：把字节转为 UTF-8，不暴露任何敏感令牌。 */
    static String safeSummary(BotCredentials credentials) {
        if (credentials == null) {
            return "none";
        }
        return credentials.name()
                + " ("
                + (credentials.online() ? "正版" : "离线")
                + ", "
                + credentials.uuid()
                + ")";
    }

    static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }
}

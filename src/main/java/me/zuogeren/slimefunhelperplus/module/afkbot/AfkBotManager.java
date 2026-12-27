package me.zuogeren.slimefunhelperplus.module.afkbot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.matl114.utils.Debug;
import org.jetbrains.annotations.Nullable;

/**
 * 多小号会话协调器：负责同步持久化档案与运行时 {@link AfkBotSession}，提供单启停、错峰全启、全停与智能查找。
 */
public final class AfkBotManager {
    private final AfkBotModule module;
    private final AfkBotProfileStore store = new AfkBotProfileStore();
    private final Map<String, AfkBotSession> sessions = new LinkedHashMap<>();

    public AfkBotManager(AfkBotModule module) {
        this.module = module;
    }

    public synchronized void init() {
        store.loadOrMigrate(module.root.getConfig(), module.root);
        sessions.clear();
        for (AfkBotProfile profile : store.list()) {
            sessions.put(AfkBotProfileStore.keyOf(profile.id), new AfkBotSession(module, profile));
        }
    }

    public AfkBotProfileStore store() {
        return store;
    }

    public synchronized List<AfkBotSession> listSessions() {
        return new ArrayList<>(sessions.values());
    }

    public synchronized List<String> botIds() {
        List<String> out = new ArrayList<>(sessions.size());
        for (AfkBotSession session : sessions.values()) {
            out.add(session.botId());
        }
        return out;
    }

    public synchronized @Nullable AfkBotSession findSession(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String key = AfkBotProfileStore.keyOf(query);
        AfkBotSession exact = sessions.get(key);
        if (exact != null) {
            return exact;
        }
        // 回退按当前配置账号名或已登录用户名唯一匹配，便于在命令里直接敲游戏名
        String lower = query.trim().toLowerCase(Locale.ROOT);
        AfkBotSession matched = null;
        for (AfkBotSession session : sessions.values()) {
            AfkBotProfile p = session.profile();
            String configured = p.accountMode == AfkBotModule.AccountMode.IAS
                    ? p.iasAccount
                    : p.offlineUsername;
            String activeName = session.activeUsername();
            boolean hit = (configured != null && configured.equalsIgnoreCase(lower))
                    || (activeName != null && activeName.equalsIgnoreCase(lower));
            if (hit) {
                if (matched != null) {
                    return null;
                }
                matched = session;
            }
        }
        return matched;
    }

    public synchronized @Nullable AfkBotSession singleSessionOrNull() {
        return sessions.size() == 1 ? sessions.values().iterator().next() : null;
    }

    public synchronized @Nullable AfkBotSession singleOnlineSessionOrNull() {
        AfkBotSession only = null;
        for (AfkBotSession session : sessions.values()) {
            if (session.state() == AfkBotSession.State.ONLINE) {
                if (only != null) {
                    return null;
                }
                only = session;
            }
        }
        return only;
    }

    public synchronized List<AfkBotSession> onlineSessions() {
        List<AfkBotSession> out = new ArrayList<>();
        for (AfkBotSession session : sessions.values()) {
            if (session.state() == AfkBotSession.State.ONLINE) {
                out.add(session);
            }
        }
        return out;
    }

    public synchronized int totalCount() {
        return sessions.size();
    }

    public synchronized int onlineCount() {
        int count = 0;
        for (AfkBotSession session : sessions.values()) {
            if (session.state() == AfkBotSession.State.ONLINE) {
                count++;
            }
        }
        return count;
    }

    public synchronized int runningCount() {
        int count = 0;
        for (AfkBotSession session : sessions.values()) {
            if (session.isActiveOrQueued()) {
                count++;
            }
        }
        return count;
    }

    public synchronized AfkBotSession createBot(AfkBotProfile profile) {
        AfkBotProfile saved = store.add(profile);
        AfkBotSession session = new AfkBotSession(module, saved);
        sessions.put(AfkBotProfileStore.keyOf(saved.id), session);
        return session;
    }

    public synchronized AfkBotSession updateBot(String oldId, AfkBotProfile updated) {
        String oldKey = AfkBotProfileStore.keyOf(oldId);
        AfkBotSession existing = sessions.get(oldKey);
        if (existing == null) {
            throw new IllegalArgumentException("找不到小号: " + oldId);
        }
        AfkBotProfile saved = store.update(oldId, updated);
        existing.updateProfile(saved);
        String newKey = AfkBotProfileStore.keyOf(saved.id);
        if (!newKey.equals(oldKey)) {
            Map<String, AfkBotSession> reordered = new LinkedHashMap<>(sessions.size());
            for (Map.Entry<String, AfkBotSession> entry : sessions.entrySet()) {
                if (entry.getKey().equals(oldKey)) {
                    reordered.put(newKey, existing);
                } else {
                    reordered.put(entry.getKey(), entry.getValue());
                }
            }
            sessions.clear();
            sessions.putAll(reordered);
        }
        return existing;
    }

    public synchronized boolean deleteBot(String id) {
        AfkBotSession existing = findSession(id);
        if (existing == null) {
            return false;
        }
        String targetId = existing.botId();
        existing.stop(true);
        sessions.remove(AfkBotProfileStore.keyOf(targetId));
        store.remove(targetId);
        return true;
    }

    public boolean startBot(String id, @Nullable String overrideAddress) {
        AfkBotSession session = findSession(id);
        if (session == null) {
            Debug.chat("§c[AfkBot] 找不到小号: " + id);
            return false;
        }
        warnIfDuplicateActiveAccount(session, overrideAddress);
        ensureMasterEnabled();
        session.start(overrideAddress);
        return true;
    }

    public int startAll(@Nullable String overrideAddress) {
        List<AfkBotSession> idleBots = new ArrayList<>();
        synchronized (this) {
            for (AfkBotSession session : sessions.values()) {
                if (!session.isActiveOrQueued()) {
                    idleBots.add(session);
                }
            }
        }
        if (idleBots.isEmpty()) {
            if (totalCount() == 0) {
                Debug.chat("§e[AfkBot] 尚未配置任何小号，请先在管理界面或 /!!afkbot add 中添加。");
            } else {
                Debug.chat("§e[AfkBot] 所有已配置小号均已在运行或排队中。");
            }
            return 0;
        }
        ensureMasterEnabled();
        int intervalSec = Math.max(0, module.startIntervalSeconds.get());
        int started = 0;
        for (int i = 0; i < idleBots.size(); i++) {
            AfkBotSession bot = idleBots.get(i);
            warnIfDuplicateActiveAccount(bot, overrideAddress);
            int delayTicks = i * intervalSec * 20;
            bot.startDelayed(overrideAddress, delayTicks);
            started++;
        }
        if (started > 1 && intervalSec > 0) {
            Debug.chat("§b[AfkBot] 已安排启动 §f" + started + "§b 个小号（每号错峰 " + intervalSec + " 秒）。");
        }
        return started;
    }

    public boolean stopBot(String id, boolean silent) {
        AfkBotSession session = findSession(id);
        if (session == null) {
            if (!silent) {
                Debug.chat("§c[AfkBot] 找不到小号: " + id);
            }
            return false;
        }
        boolean stopped = session.stop(silent);
        if (!stopped && !silent) {
            Debug.chat("§7" + session.prefix() + " 当前未运行。");
        }
        return stopped;
    }

    public int stopAll(boolean silent) {
        List<AfkBotSession> snapshot = listSessions();
        int stopped = 0;
        for (AfkBotSession session : snapshot) {
            if (session.stop(true)) {
                stopped++;
            }
        }
        if (!silent) {
            if (stopped > 0) {
                Debug.chat("§e[AfkBot] 已断开并停止全部 §f" + stopped + "§e 个后台挂机小号。");
            } else {
                Debug.chat("§7[AfkBot] 当前没有正在运行的小号。");
            }
        }
        return stopped;
    }

    public void tickAll() {
        List<AfkBotSession> snapshot = listSessions();
        for (AfkBotSession session : snapshot) {
            if (session.isWantRunning() || session.connection() != null) {
                session.tick();
            }
        }
    }

    private void ensureMasterEnabled() {
        if (!module.enable.get()) {
            module.enable.set(true);
        }
    }

    private void warnIfDuplicateActiveAccount(AfkBotSession target, @Nullable String overrideAddress) {
        AfkBotProfile targetProfile = target.profile();
        String targetAccount = targetProfile.effectiveAccountKey();
        String targetAddr = target.previewResolvedAddress(overrideAddress);
        if (targetAddr == null || targetAddr.isBlank()) {
            return;
        }
        synchronized (this) {
            for (AfkBotSession other : sessions.values()) {
                if (other == target || !other.isActiveOrQueued()) {
                    continue;
                }
                if (!targetAccount.equals(other.profile().effectiveAccountKey())) {
                    continue;
                }
                String otherAddr = other.activeAddress();
                if (otherAddr != null && otherAddr.equalsIgnoreCase(targetAddr)) {
                    Debug.chat("§e[AfkBot] 注意：账号 §f" + targetProfile.accountDisplay()
                            + "§e 已在另一个小号（" + other.botId() + "）连接至同一服务器，可能会触发顶号。");
                    return;
                }
            }
        }
    }
}

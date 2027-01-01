package com.earth2me.essentials.userstorage;

import com.earth2me.essentials.OfflinePlayerStub;
import com.earth2me.essentials.User;
import com.earth2me.essentials.utils.NumberUtil;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.util.concurrent.UncheckedExecutionException;
import net.ess3.api.IEssentials;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

public class ModernUserMap extends CacheLoader<UUID, User> implements IUserMap {
    private final transient IEssentials ess;
    private final transient ModernUUIDCache uuidCache;
    private final transient LoadingCache<UUID, User> userCache;
    // The users of the connected players. Nearly every call is about one of them, and a plain map answers it without the
    // bookkeeping of the cache above.
    private final transient ConcurrentMap<UUID, User> onlineUserCache;
    // Every user that something still holds, cached or not: a player never has two of them, each with its own balance.
    private final transient Cache<UUID, User> liveUsers;

    private final boolean debugPrintStackWithWarn;
    private final long debugMaxWarnsPerType;
    private final boolean debugLogCache;
    private final ConcurrentMap<String, AtomicLong> debugNonPlayerWarnCounts;

    public ModernUserMap(final IEssentials ess) {
        this.ess = ess;
        this.uuidCache = new ModernUUIDCache(ess);
        this.userCache = CacheBuilder.newBuilder()
                .maximumSize(ess.getSettings().getMaxUserCacheCount())
                .expireAfterAccess(ess.getSettings().getMaxUserCacheValueExpiry(), TimeUnit.SECONDS)
                .softValues()
                .build(this);

        // -Dnet.essentialsx.usermap.print-stack=true
        final String printStackProperty = System.getProperty("net.essentialsx.usermap.print-stack", "false");
        // -Dnet.essentialsx.usermap.max-warns=20
        final String maxWarnProperty = System.getProperty("net.essentialsx.usermap.max-warns", "10");
        // -Dnet.essentialsx.usermap.log-cache=true
        final String logCacheProperty = System.getProperty("net.essentialsx.usermap.log-cache", "false");

        this.debugMaxWarnsPerType = NumberUtil.isLong(maxWarnProperty) ? Long.parseLong(maxWarnProperty) : -1;
        this.debugPrintStackWithWarn = Boolean.parseBoolean(printStackProperty);
        this.debugLogCache = Boolean.parseBoolean(logCacheProperty);
        this.debugNonPlayerWarnCounts = new ConcurrentHashMap<>();
        this.onlineUserCache = new ConcurrentHashMap<>();
        this.liveUsers = CacheBuilder.newBuilder().weakValues().build();
    }

    @Override
    public Set<UUID> getAllUserUUIDs() {
        return uuidCache.getCachedUUIDs();
    }

    @Override
    public long getCachedCount() {
        final Set<UUID> cached = new HashSet<>(userCache.asMap().keySet());
        cached.addAll(onlineUserCache.keySet());
        return cached.size();
    }

    @Override
    public boolean isCached(final UUID uuid) {
        if (uuid == null) {
            return false;
        }
        if (onlineUserCache.containsKey(uuid)) {
            return true;
        }
        try {
            return userCache.getIfPresent(uuid) != null;
        } catch (Exception e) {
            if (ess.getSettings().isDebug()) {
                ess.getLogger().log(Level.WARNING, "Exception while checking if user is cached for " + uuid, e);
            }
            return false;
        }
    }

    @Override
    public int getUserCount() {
        return uuidCache.getCacheSize();
    }

    @Override
    public User getUser(final UUID uuid) {
        if (uuid == null) {
            return null;
        }

        final User onlineUser = onlineUserCache.get(uuid);
        if (onlineUser != null) {
            return onlineUser;
        }

        try {
            return userCache.get(uuid);
        } catch (ExecutionException e) {
            if (ess.getSettings().isDebug()) {
                ess.getLogger().log(Level.WARNING, "Exception while getting user for " + uuid, e);
            }
            return null;
        }
    }

    @Override
    public User getUser(final Player base) {
        final UUID uuid = base.getUniqueId();
        final User onlineUser = onlineUserCache.get(uuid);
        if (onlineUser != null && onlineUser.getBase() == base) {
            return onlineUser;
        }

        User user = userCache.getIfPresent(uuid);
        if (user != null && user.getBase() == base) {
            uuidCache.updateCache(uuid, base.getName());
        } else {
            user = loadUncachedUser(base);
            userCache.put(user.getUUID(), user);
            debugLogCache(user);
        }

        if (user.getBase() == base && ess.getServer().getPlayer(uuid) == base) {
            onlineUserCache.put(uuid, user);
        }
        return user;
    }

    public ConcurrentMap<UUID, User> getOnlineUserCache() {
        return onlineUserCache;
    }

    @Override
    public User getUser(final String name) {
        if (name == null) {
            return null;
        }

        final User user = getUser(uuidCache.getCachedUUID(name));
        final Player base = user == null ? null : user.getBase();
        if (base instanceof OfflinePlayerStub) {
            final String lastName = user.getLastAccountName();
            ((OfflinePlayerStub) base).setName(lastName != null ? lastName : name);
        }
        return user;
    }

    public void addCachedNpcName(final UUID uuid, final String name) {
        if (uuid == null || name == null) {
            return;
        }

        uuidCache.updateCache(uuid, name);
    }

    @SuppressWarnings("NullableProblems")
    @Override
    public User load(final UUID uuid) throws Exception {
        final User user = loadUncachedUser(uuid);
        if (user != null) {
            debugLogCache(user);
            return user;
        }

        throw new Exception("User not found!");
    }

    @Override
    public User loadUncachedUser(final Player base) {
        if (base == null) {
            return null;
        }

        User user = getUser(base.getUniqueId());
        if (user == null) {
            debugLogUncachedNonPlayer(base);
            user = liveUser(base.getUniqueId(), () -> new User(base, ess));
        }
        if (user.getBase() != base) {
            if (ess.getSettings().isDebug()) {
                ess.getLogger().log(Level.INFO, "Essentials updated the underlying Player object for " + user.getUUID());
            }
            user.update(base);
        }
        uuidCache.updateCache(user.getUUID(), user.getName());

        return user;
    }

    @Override
    public User loadUncachedUser(final UUID uuid) {
        User user = onlineUserCache.get(uuid);
        if (user == null) {
            user = userCache.getIfPresent(uuid);
        }
        if (user == null) {
            user = liveUsers.getIfPresent(uuid);
        }
        if (user != null) {
            return user;
        }

        final Player player = ess.getServer().getPlayer(uuid);
        if (player != null) {
            // This is a real player, cache their UUID.
            user = liveUser(uuid, () -> new User(player, ess));
            uuidCache.updateCache(uuid, player.getName());
            return user;
        }

        final File userFile = getUserFile(uuid);
        if (userFile.exists()) {
            user = liveUser(uuid, () -> {
                final OfflinePlayerStub stub = new OfflinePlayerStub(uuid, ess.getServer());
                final User offlineUser = new User(stub, ess);
                stub.setName(offlineUser.getLastAccountName());
                return offlineUser;
            });
            final String accName = user.getLastAccountName();
            // Check to see if there is already a UUID mapping for the name in the name cache before updating it.
            // Since this code is ran for offline players, there's a chance we could be overriding the mapping
            // for a player who changed their name to an older player's name, let that be handled during join.
            //
            // Here is a senerio which could take place if didn't do the containsKey check;
            // "JRoyLULW" joins the server - "JRoyLULW" is mapped to 86f39a70-eda7-44a2-88f8-0ade4e1ec8c0
            // "JRoyLULW" changes their name to "mbax" - Nothing happens, they are yet to join the server
            // "mdcfe" changes their name to "JRoyLULW" - Nothing happens, they are yet to join the server
            // "JRoyLULW" (formally "mdcfe") joins the server -  "JRoyLULW" is mapped to 62a6a4bb-a2b8-4796-bfe6-63067250990a
            // The /baltop command is ran, iterating over all players.
            //
            // During the baltop iteration, two uuids have the `last-account-name` of "JRoyLULW" creating the
            // potential that "JRoyLULW" is mapped back to 86f39a70-eda7-44a2-88f8-0ade4e1ec8c0 when the true
            // bearer of that name is now 62a6a4bb-a2b8-4796-bfe6-63067250990a.
            uuidCache.updateCache(uuid, (accName == null || uuidCache.getNameCache().containsKey(accName)) ? null : accName);
            return user;
        }

        return null;
    }

    @Override
    public Map<String, UUID> getNameCache() {
        return uuidCache.getNameCache();
    }

    public String getSanitizedName(final String name) {
        return uuidCache.getSanitizedName(name);
    }

    public void blockingSave() {
        uuidCache.blockingSave();
    }

    /**
     * The user of this player that is still in use somewhere, or a new one.
     */
    private User liveUser(final UUID uuid, final Callable<User> loader) {
        try {
            return liveUsers.get(uuid, loader);
        } catch (final ExecutionException | UncheckedExecutionException e) {
            throw new RuntimeException("Unable to load the user " + uuid, e.getCause());
        }
    }

    public void invalidate(final UUID uuid) {
        onlineUserCache.remove(uuid);
        userCache.invalidate(uuid);
        liveUsers.invalidate(uuid);
        uuidCache.removeCache(uuid);
    }

    public void removeCache(final UUID uuid) {
        onlineUserCache.remove(uuid);
    }

    private File getUserFile(final UUID uuid) {
        return new File(new File(ess.getDataFolder(), "userdata"), uuid.toString() + ".yml");
    }

    public void shutdown() {
        uuidCache.shutdown();
        onlineUserCache.clear();
    }

    private void debugLogCache(final User user) {
        if (!debugLogCache) {
            return;
        }
        final Throwable throwable = new Throwable();
        ess.getLogger().log(Level.INFO, String.format("Caching user %s (%s)", user.getName(), user.getUUID()), throwable);
    }

    private void debugLogUncachedNonPlayer(final Player base) {
        final String typeName = base.getClass().getName();
        final long count = debugNonPlayerWarnCounts.computeIfAbsent(typeName, name -> new AtomicLong(0)).getAndIncrement();
        if (debugMaxWarnsPerType < 0 || count <= debugMaxWarnsPerType) {
            final Throwable throwable = debugPrintStackWithWarn ? new Throwable() : null;
            ess.getLogger().log(Level.INFO, "Created a User for " + base.getName() + " (" + base.getUniqueId() + ") for non Bukkit type: " + typeName, throwable);
            if (count == debugMaxWarnsPerType) {
                ess.getLogger().log(Level.WARNING, "Essentials will not log any more warnings for " + typeName + ". Please report this to the EssentialsX team.");
            }
        }
    }
}

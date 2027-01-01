package com.earth2me.essentials;

import com.earth2me.essentials.api.NoLoanPermittedException;
import net.ess3.api.Economy;
import net.ess3.api.MaxMoneyException;
import net.ess3.api.events.UserBalanceUpdateEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Several plugins, on several threads, moving the money of the same players at the same time.
 */
public class EconomyConcurrencyTest {
    private static final int THREADS = 8;
    private static final int ROUNDS = 400;

    private Essentials ess;
    private UUID first;
    private UUID second;

    @BeforeEach
    void setUp() {
        final ServerMock server = MockBukkit.mock();
        Essentials.TESTING = true;
        ess = MockBukkit.load(Essentials.class);
        new File(ess.getDataFolder(), "userdata").mkdirs();
        first = server.addPlayer("first").getUniqueId();
        second = server.addPlayer("second").getUniqueId();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void onEveryThread(final Callable<Void> work) throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            final CountDownLatch start = new CountDownLatch(1);
            final List<Future<?>> running = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                running.add(pool.submit(() -> {
                    start.await();
                    return work.call();
                }));
            }
            start.countDown();
            for (final Future<?> future : running) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertMoney(final long expected, final BigDecimal actual) {
        Assertions.assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    @Test
    public void depositsAreNeverLost() throws Exception {
        Economy.setMoney(first, BigDecimal.ZERO);
        onEveryThread(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                Economy.add(first, BigDecimal.ONE);
            }
            return null;
        });
        assertMoney((long) THREADS * ROUNDS, Economy.getMoneyExact(first));
    }

    @Test
    public void theSameMoneyIsNeverSpentTwice() throws Exception {
        final int balance = THREADS * ROUNDS / 2;
        Economy.setMoney(first, BigDecimal.valueOf(balance));
        final AtomicInteger spent = new AtomicInteger();
        onEveryThread(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                try {
                    Economy.subtract(first, BigDecimal.ONE);
                    spent.incrementAndGet();
                } catch (final NoLoanPermittedException ignored) {
                }
            }
            return null;
        });
        Assertions.assertEquals(balance, spent.get(), "withdrawals accepted");
        assertMoney(0, Economy.getMoneyExact(first));
    }

    @Test
    public void paymentsKeepTheTotal() throws Exception {
        Economy.setMoney(first, BigDecimal.valueOf(1000));
        Economy.setMoney(second, BigDecimal.valueOf(1000));
        final AtomicInteger turn = new AtomicInteger();
        onEveryThread(() -> {
            final User one = ess.getUser(first);
            final User two = ess.getUser(second);
            final boolean forward = turn.getAndIncrement() % 2 == 0;
            for (int i = 0; i < ROUNDS; i++) {
                try {
                    (forward ? one : two).payUser(forward ? two : one, BigDecimal.ONE);
                } catch (final ChargeException ignored) {
                }
            }
            return null;
        });
        assertMoney(2000, Economy.getMoneyExact(first).add(Economy.getMoneyExact(second)));
    }

    @Test
    public void onePlayerHasOneUser() throws Exception {
        final Player player = ess.getServer().getPlayer(first);
        final User user = ess.getUser(player);
        onEveryThread(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                Assertions.assertSame(user, ess.getUser(first));
                Assertions.assertSame(user, ess.getUser(player));
                Assertions.assertSame(user, ess.getUsers().loadUncachedUser(first));
            }
            return null;
        });
    }

    @Test
    public void aPaymentAFullAccountRefusesComesBack() throws Exception {
        final BigDecimal max = ess.getSettings().getMaxMoney();
        Economy.setMoney(first, BigDecimal.TEN);
        Economy.setMoney(second, max);
        Assertions.assertThrows(MaxMoneyException.class, () -> ess.getUser(first).payUser(ess.getUser(second), BigDecimal.ONE));
        assertMoney(10, Economy.getMoneyExact(first));
        Assertions.assertEquals(0, max.compareTo(Economy.getMoneyExact(second)));
    }

    @Test
    public void aListenerCanStillChangeTheBalance() throws Exception {
        Economy.setMoney(first, BigDecimal.ZERO);
        final List<BigDecimal> seen = new ArrayList<>();
        ess.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onChange(final UserBalanceUpdateEvent event) {
                seen.add(event.getOldBalance());
                seen.add(event.getNewBalance());
                event.setNewBalance(event.getNewBalance().multiply(BigDecimal.valueOf(2)));
            }
        }, ess);
        Economy.add(first, BigDecimal.TEN);
        assertMoney(0, seen.get(0));
        assertMoney(10, seen.get(1));
        assertMoney(20, Economy.getMoneyExact(first));
    }

    @Test
    public void aListenerAskingForTooMuchStopsAtTheLimit() throws Exception {
        final BigDecimal max = ess.getSettings().getMaxMoney();
        Economy.setMoney(first, BigDecimal.TEN);
        Economy.setMoney(second, BigDecimal.ZERO);
        final Player receiver = ess.getServer().getPlayer(second);
        ess.getServer().getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onChange(final UserBalanceUpdateEvent event) {
                if (event.getPlayer().equals(receiver)) {
                    event.setNewBalance(max.add(BigDecimal.TEN));
                }
            }
        }, ess);
        ess.getUser(first).payUser(ess.getUser(second), BigDecimal.ONE);
        assertMoney(9, Economy.getMoneyExact(first));
        Assertions.assertEquals(0, max.compareTo(Economy.getMoneyExact(second)));
    }

    @Test
    public void aConnectedPlayerIsCached() {
        ess.getUser(ess.getServer().getPlayer(first));
        Assertions.assertTrue(ess.getUsers().isCached(first));
        Assertions.assertFalse(ess.getUsers().isCached(UUID.randomUUID()));
    }

    @Test
    public void theFileEndsWithTheLastBalance() throws Exception {
        Economy.setMoney(first, BigDecimal.ZERO);
        final User user = ess.getUser(first);
        onEveryThread(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                Economy.add(first, BigDecimal.ONE);
                if (i % 50 == 0) {
                    user.setLastTeleportTimestamp(i);
                }
            }
            return null;
        });
        user.cleanup();
        final File file = new File(new File(ess.getDataFolder(), "userdata"), first + ".yml");
        final String saved = YamlConfiguration.loadConfiguration(file).getString("money");
        assertMoney((long) THREADS * ROUNDS, new BigDecimal(saved));
    }
}

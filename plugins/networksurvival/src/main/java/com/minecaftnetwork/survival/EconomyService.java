package com.minecaftnetwork.survival;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.scheduler.BukkitTask;

/**
 * Botanic Economy propia (T1.1): cartera en centavos ({@link Accounts}), ledger en MariaDB ({@link EconomyStore})
 * y proveedor único de Vault ({@link BotanicEconomy}, prioridad Highest). Reemplaza a la economía de EssentialsX.
 *
 * <p>Si la capa de datos no arranca, no se registra nada y sigue la economía anterior (EssentialsX vía Vault);
 * /dinero y /pagar funcionan igual sobre ella.
 */
final class EconomyService implements Listener, TabExecutor {

    private static final Pattern ESS_MONEY = Pattern.compile("(?m)^money:\\s*'?\"?(-?[0-9]+(?:\\.[0-9]+)?(?:[eE][-+]?[0-9]+)?)");
    private static final String IMPORT_MARK = "economia-importada.txt";

    private final NetworkSurvival plugin;
    private final ConcurrentLinkedQueue<Accounts.Entry> queue = new ConcurrentLinkedQueue<>();
    private final Accounts accounts = new Accounts(queue::add);
    private final EconomyStore store = new EconomyStore();
    private final AtomicBoolean flushing = new AtomicBoolean();
    /** Lo que no se pudo escribir (MariaDB caída): se reintenta antes que lo nuevo. Solo lo toca quien tiene flushing. */
    private final List<Accounts.Entry> retry = new ArrayList<>();
    private volatile boolean active;
    private BotanicEconomy vault;
    private BukkitTask flushTask;
    private final DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));

    EconomyService(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    /** true si el dinero vive en Botanic Economy (MariaDB); false si sigue en EssentialsX. */
    boolean active() {
        return active;
    }

    Accounts accounts() {
        return accounts;
    }

    /** El proveedor de Vault propio (null si no está activo). */
    Economy vault() {
        return active ? vault : null;
    }

    /**
     * Al encender. Espera (con límite) a la capa de datos, importa EssentialsX una vez, carga todas las carteras
     * y registra el proveedor de Vault antes de que otros plugins lo busquen.
     */
    void start() {
        DataLayer layer = plugin.dataLayer();
        int wait = plugin.getConfig().getInt("economia.espera-arranque-segundos", 20);
        try {
            layer.ready().get(wait, TimeUnit.SECONDS);
            AsyncDb db = layer.db();
            File essentials = new File(plugin.getDataFolder().getParentFile(), "Essentials/userdata");
            File mark = new File(plugin.getDataFolder(), IMPORT_MARK);
            if (plugin.getConfig().getBoolean("economia.importar-essentials", true) && !mark.exists()) {
                int created = db.transaction(c -> store.importWallets(c, readEssentials(essentials), "IMPORT_ESSENTIALS"))
                        .get(wait, TimeUnit.SECONDS);
                Files.writeString(mark.toPath(), "Saldos de EssentialsX copiados: " + created + " cuentas, "
                        + java.time.LocalDateTime.now() + "\n", StandardCharsets.UTF_8);
                plugin.getLogger().info("Economía: " + created + " saldos copiados de EssentialsX (una sola vez).");
            }
            Map<UUID, Long> all = db.query(store::loadAll).get(wait, TimeUnit.SECONDS);
            all.forEach(accounts::load);
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Botanic Economy no arrancó; se queda la economía anterior (EssentialsX).",
                    AsyncDb.unwrap(e instanceof java.util.concurrent.ExecutionException && e.getCause() != null ? e.getCause() : e));
            return;
        }
        vault = new BotanicEconomy(this);
        Bukkit.getServicesManager().register(Economy.class, vault, plugin, ServicePriority.Highest);
        long every = Math.max(1, plugin.getConfig().getLong("economia.guardar-cada-ticks", 20));
        flushTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> flush(), every, every);
        active = true;
        for (Player p : Bukkit.getOnlinePlayers()) {
            ensureAccount(p.getUniqueId());
        }
        plugin.getLogger().info("Botanic Economy activa: " + accounts.size() + " cuentas en centavos, proveedor de Vault registrado.");
    }

    /** Al apagar: deja de recibir pagos y escribe lo pendiente (espera hasta 10 s). */
    void stop() {
        if (!active) {
            return;
        }
        active = false;
        if (flushTask != null) {
            flushTask.cancel();
        }
        Bukkit.getServicesManager().unregister(Economy.class, vault);
        for (int i = 0; i < 100 && flushing.get(); i++) {
            sleep(100);   // un guardado en curso del temporizador
        }
        flush(10);
        if (!queue.isEmpty() || !retry.isEmpty()) {
            plugin.getLogger().severe("Economía: quedaron " + (queue.size() + retry.size()) + " movimientos sin guardar en MariaDB.");
        }
    }

    private void flush() {
        flush(30);
    }

    /** Escribe en MariaDB lo que haya en la cola (fuera del main thread). */
    private void flush(int seconds) {
        if (!flushing.compareAndSet(false, true)) {
            return;
        }
        try {
            List<Accounts.Entry> batch = new ArrayList<>(retry);
            retry.clear();
            int max = Math.max(1, plugin.getConfig().getInt("rendimiento.lote_ledger_max", 500));
            for (Accounts.Entry next = queue.peek(); next != null; next = queue.peek()) {
                boolean sameTransfer = next.txGroup() != null && !batch.isEmpty() && next.txGroup().equals(batch.getLast().txGroup());
                if (batch.size() >= max && !sameTransfer) {
                    break;   // las dos patas de una transferencia van siempre en el mismo lote
                }
                batch.add(queue.poll());
            }
            if (batch.isEmpty()) {
                return;
            }
            AsyncDb db = plugin.dataLayer().db();
            if (db == null) {
                retry.addAll(batch);
                return;
            }
            try {
                List<Accounts.Entry> failed = db.transaction(c -> store.flush(c, batch)).get(seconds, TimeUnit.SECONDS);
                for (Accounts.Entry f : failed) {
                    plugin.getLogger().severe("Economía: MariaDB rechazó un movimiento (saldo distinto al de memoria): " + f);
                }
            } catch (Exception ex) {
                retry.addAll(batch);
                plugin.getLogger().warning("Economía: no se pudo guardar en MariaDB, se reintenta: " + AsyncDb.unwrap(ex).getMessage());
            }
        } finally {
            flushing.set(false);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        if (active) {
            ensureAccount(e.getPlayer().getUniqueId());
        }
    }

    /** Crea la cuenta de un jugador con el saldo inicial si es nueva. */
    boolean ensureAccount(UUID id) {
        return ensureAccount(id, true);
    }

    /**
     * Crea la cuenta si es nueva. Las cuentas que no son de un jugador (p. ej. "Tax" de QuickShop) empiezan en 0:
     * el saldo inicial es solo para jugadores.
     */
    boolean ensureAccount(UUID id, boolean player) {
        if (accounts.has(id)) {
            return true;
        }
        accounts.create(id, player ? cents(plugin.getConfig().getDouble("economia.saldo-inicial", 500)) : 0);
        return true;
    }

    /** true si es una persona que ya entró al servidor (no una cuenta de un plugin). */
    static boolean isPlayer(OfflinePlayer o) {
        return o != null && (o.isOnline() || o.hasPlayedBefore());
    }

    // ------------------------------------------------------------------ dinero en dólares (para Shop y Vault)

    static long cents(double dollars) {
        if (Double.isNaN(dollars) || Double.isInfinite(dollars)) {
            return -1;
        }
        return BigDecimal.valueOf(dollars).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    static double dollars(long cents) {
        return BigDecimal.valueOf(cents, 2).doubleValue();
    }

    synchronized String format(long cents) {
        return "$" + format.format(BigDecimal.valueOf(cents, 2));
    }

    /** "1,500.25", "1500", "$20" → centavos; -1 si no es un número válido. */
    static long parse(String text) {
        try {
            BigDecimal v = new BigDecimal(text.replace("$", "").replace(",", "").trim());
            if (v.signum() <= 0 || v.scale() > 2) {
                return -1;
            }
            return v.movePointRight(2).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return -1;
        }
    }

    long balance(UUID id) {
        OptionalLong w = accounts.wallet(id);
        return w.isPresent() ? w.getAsLong() : 0;
    }

    Accounts.Result withdraw(UUID id, long cents, String reason, String ref) {
        return accounts.withdraw(id, cents, isBankMove(reason) ? Accounts.Flow.TRANSFER : Accounts.Flow.SUMIDERO, reason, ref);
    }

    Accounts.Result deposit(UUID id, long cents, String reason, String ref) {
        return accounts.deposit(id, cents, isBankMove(reason) ? Accounts.Flow.TRANSFER : Accounts.Flow.GRIFO, reason, ref);
    }

    /**
     * Depositar o retirar del banco no crea ni destruye dinero: solo lo mueve de la tarjeta al banco y al revés.
     * Lo mismo sacar o depositar efectivo (EFECTIVO_*): el dinero pasa a ser monedas y billetes ({@link Cash}).
     */
    static boolean isBankMove(String reason) {
        return reason != null && (reason.startsWith("BANCO_") || reason.startsWith("EFECTIVO_"));
    }

    // ------------------------------------------------------------------ /dinero /pagar /topdinero

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        switch (cmd.getName().toLowerCase(Locale.ROOT)) {
            case "dinero" -> balanceCommand(s, args);
            case "pagar" -> payCommand(s, args);
            case "topdinero" -> topCommand(s);
            default -> { }
        }
        return true;
    }

    private void balanceCommand(CommandSender s, String[] args) {
        if (args.length >= 1 && s.hasPermission(Commands.ADMIN)) {
            OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(args[0]);
            if (o == null) {
                plugin.send(s, "pay-unknown", "jugador", args[0]);
                return;
            }
            plugin.send(s, "money-balance-other", "jugador", String.valueOf(o.getName()), "dinero", money(o));
            return;
        }
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        plugin.send(p, "money-balance", "dinero", money(p));
        Cash cash = plugin.cash();
        if (cash != null && cash.enabled()) {
            plugin.send(p, "cash-balance-line", "efectivo", cash.money(cash.carried(p)));
        }
    }

    private String money(OfflinePlayer o) {
        if (active) {
            return format(balance(o.getUniqueId()));
        }
        Economy e = legacy();
        return e == null ? "?" : e.format(e.getBalance(o));
    }

    private void payCommand(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) {
            plugin.send(s, "only-players");
            return;
        }
        if (args.length < 2) {
            plugin.send(p, "pay-usage");
            return;
        }
        if (plugin.antiAlt() != null && !plugin.antiAlt().canPay(p)) {
            return;   // T1.3: cuentas nuevas
        }
        OfflinePlayer to = Bukkit.getOfflinePlayerIfCached(args[0]);
        if (to == null || (!to.hasPlayedBefore() && !to.isOnline())) {
            plugin.send(p, "pay-unknown", "jugador", args[0]);
            return;
        }
        if (to.getUniqueId().equals(p.getUniqueId())) {
            plugin.send(p, "pay-self");
            return;
        }
        long cents = parse(args[1]);
        long min = cents(plugin.getConfig().getDouble("economia.pago-minimo", 1));
        if (cents < Math.max(1, min)) {
            plugin.send(p, "pay-invalid", "minimo", format(Math.max(1, min)));
            return;
        }
        String name = String.valueOf(to.getName());
        if (active) {
            ensureAccount(to.getUniqueId());
            Accounts.Result r = accounts.transfer(p.getUniqueId(), to.getUniqueId(), cents, "PAY", p.getName() + "->" + name);
            if (r == Accounts.Result.INSUFFICIENT) {
                plugin.send(p, "pay-insufficient", "dinero", format(balance(p.getUniqueId())));
                return;
            }
            if (r != Accounts.Result.OK) {
                plugin.send(p, "pay-unknown", "jugador", name);
                return;
            }
        } else {
            Economy e = legacy();
            double d = dollars(cents);
            if (e == null || !e.has(p, d) || !e.withdrawPlayer(p, d).transactionSuccess()) {
                plugin.send(p, "pay-insufficient", "dinero", money(p));
                return;
            }
            e.depositPlayer(to, d);
        }
        plugin.send(p, "pay-sent", "jugador", name, "dinero", format(cents));
        Player online = to.getPlayer();
        if (online != null) {
            plugin.send(online, "pay-received", "jugador", p.getName(), "dinero", format(cents));
        }
    }

    private void topCommand(CommandSender s) {
        if (!active) {
            plugin.send(s, "money-unavailable");
            return;
        }
        plugin.send(s, "money-top-header");
        int i = 1;
        for (Map.Entry<UUID, Long> e : accounts.top(100)) {
            OfflinePlayer o = Bukkit.getOfflinePlayer(e.getKey());
            if (!isPlayer(o)) {
                continue;   // cuentas de plugins (impuestos de QuickShop…)
            }
            plugin.send(s, "money-top-line", "puesto", String.valueOf(i++), "jugador", String.valueOf(o.getName()),
                    "dinero", format(e.getValue()));
            if (i > 10) {
                break;
            }
        }
    }

    /** /ns dinero <dar|quitar|poner> <jugador> <cantidad> */
    void admin(CommandSender s, String[] args) {
        if (!active) {
            plugin.send(s, "money-unavailable");
            return;
        }
        if (args.length < 4) {
            plugin.send(s, "money-admin-usage");
            return;
        }
        OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(args[2]);
        long cents = "poner".equalsIgnoreCase(args[1]) && args[3].trim().equals("0") ? 0 : parse(args[3]);
        if (o == null || cents < 0) {
            plugin.send(s, "money-admin-usage");
            return;
        }
        ensureAccount(o.getUniqueId(), isPlayer(o));
        String ref = "por " + s.getName();
        Accounts.Result r = switch (args[1].toLowerCase(Locale.ROOT)) {
            case "dar" -> accounts.deposit(o.getUniqueId(), cents, Accounts.Flow.GRIFO, "ADMIN", ref);
            case "quitar" -> accounts.withdraw(o.getUniqueId(), cents, Accounts.Flow.SUMIDERO, "ADMIN", ref);
            case "poner" -> accounts.set(o.getUniqueId(), cents, "ADMIN");
            default -> Accounts.Result.INVALID;
        };
        if (r != Accounts.Result.OK) {
            plugin.send(s, "money-admin-failed", "motivo", r.name());
            return;
        }
        plugin.send(s, "money-balance-other", "jugador", String.valueOf(o.getName()), "dinero", format(balance(o.getUniqueId())));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1 && !cmd.getName().equalsIgnoreCase("topdinero")) {
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        } else if (args.length == 2 && cmd.getName().equalsIgnoreCase("pagar")) {
            out.addAll(List.of("10", "100", "1000"));
        }
        String last = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }

    /** La economía de Vault que no es la nuestra (EssentialsX), para cuando Botanic Economy no arrancó. */
    private Economy legacy() {
        try {
            for (var r : Bukkit.getServicesManager().getRegistrations(Economy.class)) {
                if (r.getProvider() != vault) {
                    return r.getProvider();
                }
            }
        } catch (NoClassDefFoundError ignored) {
            // sin Vault
        }
        return null;
    }

    /** money: de plugins/Essentials/userdata/&lt;uuid&gt;.yml (corre en el hilo de la base de datos). */
    static Map<UUID, Long> readEssentials(File dir) {
        Map<UUID, Long> out = new HashMap<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) {
            return out;
        }
        for (File f : files) {
            try {
                UUID id = UUID.fromString(f.getName().substring(0, f.getName().length() - 4));
                Matcher m = ESS_MONEY.matcher(Files.readString(f.toPath(), StandardCharsets.UTF_8));
                if (m.find()) {
                    out.put(id, Math.max(0, new BigDecimal(m.group(1)).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()));
                }
            } catch (IllegalArgumentException | IOException | ArithmeticException ignored) {
                // archivo que no es de un jugador o sin saldo
            }
        }
        return out;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

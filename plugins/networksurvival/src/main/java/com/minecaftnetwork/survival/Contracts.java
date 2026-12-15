package com.minecaftnetwork.survival;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

/**
 * Tablón de Contratos P2P (T3.7). Un jugador pide N de un material vanilla por un pago; el pago queda en garantía
 * (se descuenta al publicar). Quien entrega cobra al instante (menos la comisión, que se destruye) y los objetos van al
 * buzón de quien lo pidió. Si se cancela o vence, se devuelve todo el pago. Datos en {@code p2p_contracts}.
 */
final class Contracts implements TabExecutor {

    private final NetworkSurvival plugin;
    private final Set<UUID> busy = new HashSet<>();
    private BukkitTask sweep;

    Contracts(NetworkSurvival plugin) {
        this.plugin = plugin;
    }

    private AsyncDb db() {
        return plugin.dataLayer() == null ? null : plugin.dataLayer().db();
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("contratos.activo", true) && db() != null && plugin.economy() != null;
    }

    void start() {
        sweep = Bukkit.getScheduler().runTaskTimer(plugin, this::expireOld, 20L * 60, 20L * 600);
    }

    void stop() {
        if (sweep != null) {
            sweep.cancel();
            sweep = null;
        }
    }

    // ------------------------------------------------------------------ reglas

    private Material material(String name) {
        Material m = Material.matchMaterial(name == null ? "" : name.trim());
        if (m == null || !m.isItem() || m.isAir() || m.name().endsWith("_SPAWN_EGG")) {
            return null;
        }
        for (String banned : plugin.getConfig().getStringList("contratos.prohibidos")) {
            if (m.name().equalsIgnoreCase(banned)) {
                return null;
            }
        }
        return m;
    }

    /** Cuántos objetos normales (sin nombre ni encantamientos) de ese material lleva. */
    private int count(Player p, Material m) {
        ItemStack plain = new ItemStack(m);
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it != null && it.isSimilar(plain)) {
                n += it.getAmount();
            }
        }
        return n;
    }

    private void take(Player p, Material m, int amount) {
        ItemStack plain = new ItemStack(m);
        ItemStack[] contents = p.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && amount > 0; i++) {
            if (contents[i] != null && contents[i].isSimilar(plain)) {
                int t = Math.min(amount, contents[i].getAmount());
                contents[i].setAmount(contents[i].getAmount() - t);
                if (contents[i].getAmount() <= 0) {
                    contents[i] = null;
                }
                amount -= t;
            }
        }
        p.getInventory().setStorageContents(contents);
    }

    /** Los objetos en montones del tamaño máximo. */
    private static List<ItemStack> stacks(Material m, int amount) {
        List<ItemStack> out = new ArrayList<>();
        int max = Math.max(1, m.getMaxStackSize());
        while (amount > 0) {
            int n = Math.min(max, amount);
            out.add(new ItemStack(m, n));
            amount -= n;
        }
        return out;
    }

    private String money(long cents) {
        return plugin.shop().money(EconomyService.dollars(cents));
    }

    // ------------------------------------------------------------------ publicar, entregar, cancelar

    void create(Player p, String matName, String amountText, String payText) {
        if (!enabled()) {
            plugin.send(p, "contract-off");
            return;
        }
        Material m = material(matName);
        int amount;
        double pay;
        try {
            amount = Integer.parseInt(amountText);
            pay = Double.parseDouble(payText.replace(",", "").replace("$", ""));
        } catch (NumberFormatException e) {
            plugin.send(p, "contract-usage");
            return;
        }
        int maxAmount = plugin.getConfig().getInt("contratos.cantidad-maxima", 2304);
        double minPay = plugin.getConfig().getDouble("contratos.pago-minimo", 100);
        if (m == null || amount < 1 || amount > maxAmount || pay < minPay || pay > 100_000_000) {
            plugin.send(p, "contract-invalid", "max", String.valueOf(maxAmount), "min", plugin.shop().money(minPay));
            return;
        }
        if (!plugin.antiAlt().canPay(p) || !busy.add(p.getUniqueId())) {
            return;
        }
        UUID id = p.getUniqueId();
        long cents = EconomyService.cents(pay);
        long fee = ContractStore.fee(cents, plugin.getConfig().getDouble("contratos.comision", 0.02));
        int maxOpen = plugin.getConfig().getInt("contratos.maximo-abiertos", 3);
        db().onMain(db().query(c -> ContractStore.openCount(c, id)), open -> {
            if (open >= maxOpen) {
                busy.remove(id);
                plugin.send(p, "contract-too-many", "max", String.valueOf(maxOpen));
                return;
            }
            if (!plugin.shop().withdraw(p, EconomyService.dollars(cents), "contrato-garantia", amount + " " + m.name())) {
                busy.remove(id);
                plugin.send(p, "shop-no-money", "price", money(cents), "balance", plugin.shop().money(plugin.shop().balance(p)));
                return;
            }
            long now = System.currentTimeMillis();
            long expires = now + Math.max(1, plugin.getConfig().getInt("contratos.dias", 7)) * 86_400_000L;
            db().query(c -> ContractStore.insert(c, id, m.name(), amount, cents, fee, now, expires)).whenComplete((cid, err) ->
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        busy.remove(id);
                        if (err != null) {
                            plugin.shop().payOffline(p, EconomyService.dollars(cents), "contrato-devolucion", "no-guardado");
                            plugin.getLogger().warning("Contratos: no se pudo guardar el de " + p.getName() + ": " + AsyncDb.unwrap(err).getMessage());
                            plugin.send(p, "contract-error");
                            return;
                        }
                        plugin.send(p, "contract-created", "id", String.valueOf(cid), "amount", String.valueOf(amount),
                                "item", m.name().toLowerCase(Locale.ROOT), "price", money(cents));
                    }));
        }, "contratos abiertos de " + p.getName());
    }

    void deliver(Player p, ContractStore.Contract k) {
        UUID id = p.getUniqueId();
        Material m = Material.matchMaterial(k.material());
        if (!enabled() || m == null) {
            plugin.send(p, "contract-off");
            return;
        }
        if (k.poster().equals(id)) {
            plugin.send(p, "contract-own");
            return;
        }
        if (count(p, m) < k.amount()) {
            plugin.send(p, "contract-missing", "amount", String.valueOf(k.amount()), "item", m.name().toLowerCase(Locale.ROOT),
                    "have", String.valueOf(count(p, m)));
            return;
        }
        if (!busy.add(id)) {
            return;
        }
        take(p, m, k.amount());   // primero se quitan (así no se pueden entregar dos veces); si falla, se devuelven
        long now = System.currentTimeMillis();
        db().query(c -> ContractStore.fill(c, k.id(), id, now)).whenComplete((won, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null || won == null || !won) {
                for (ItemStack it : stacks(m, k.amount())) {
                    p.getInventory().addItem(it).values().forEach(left -> plugin.mailbox().send(id, left, "contrato-devuelto"));
                }
                if (err != null) {
                    plugin.getLogger().warning("Contratos: no se pudo cerrar #" + k.id() + ": " + AsyncDb.unwrap(err).getMessage());
                }
                if (p.isOnline()) {
                    plugin.send(p, "contract-gone");
                }
                return;
            }
            long net = k.reward() - k.fee();
            plugin.shop().payOffline(p, EconomyService.dollars(net), "contrato-cobro", "#" + k.id());
            for (ItemStack it : stacks(m, k.amount())) {
                plugin.mailbox().send(k.poster(), it, "contrato:" + k.id());
            }
            if (p.isOnline()) {
                plugin.send(p, "contract-delivered", "id", String.valueOf(k.id()), "price", money(net), "fee", money(k.fee()));
            }
            Player poster = Bukkit.getPlayer(k.poster());
            if (poster != null) {
                plugin.send(poster, "contract-filled", "id", String.valueOf(k.id()), "player", p.getName());
            }
        }));
    }

    void cancel(Player p, long contractId) {
        UUID id = p.getUniqueId();
        if (!enabled() || !busy.add(id)) {
            return;
        }
        long now = System.currentTimeMillis();
        db().query(c -> {
            ContractStore.Contract k = ContractStore.byId(c, contractId);
            return k != null && ContractStore.cancel(c, contractId, id, now) ? k : null;
        }).whenComplete((k, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            if (err != null || k == null) {
                if (p.isOnline()) {
                    plugin.send(p, "contract-gone");
                }
                return;
            }
            plugin.shop().payOffline(p, EconomyService.dollars(k.reward()), "contrato-devolucion", "#" + k.id());
            if (p.isOnline()) {
                plugin.send(p, "contract-cancelled", "id", String.valueOf(k.id()), "price", money(k.reward()));
            }
        }));
    }

    /** Barrido: vence los contratos pasados de fecha y devuelve la garantía a quien los publicó. */
    private void expireOld() {
        if (!enabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        db().query(c -> {
            List<ContractStore.Contract> won = new ArrayList<>();
            for (ContractStore.Contract k : ContractStore.expired(c, now)) {
                if (ContractStore.expire(c, k.id(), now)) {
                    won.add(k);
                }
            }
            return won;
        }).whenComplete((won, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err != null) {
                plugin.getLogger().warning("Contratos: no se pudo revisar los vencidos: " + AsyncDb.unwrap(err).getMessage());
                return;
            }
            for (ContractStore.Contract k : won) {
                OfflinePlayer owner = Bukkit.getOfflinePlayer(k.poster());
                plugin.shop().payOffline(owner, EconomyService.dollars(k.reward()), "contrato-devolucion", "#" + k.id() + " vencido");
                if (owner.getPlayer() != null) {
                    plugin.send(owner.getPlayer(), "contract-expired", "id", String.valueOf(k.id()), "price", money(k.reward()));
                }
            }
        }));
    }

    // ------------------------------------------------------------------ menús

    void open(Player p) {
        if (!enabled()) {
            plugin.send(p, "contract-off");
            return;
        }
        db().onMain(db().query(c -> ContractStore.open(c, System.currentTimeMillis())), list -> {
            if (p.isOnline()) {
                board(p, list, 0, false);
            }
        }, "tablón de contratos");
    }

    private void board(Player p, List<ContractStore.Contract> all, int page, boolean mine) {
        List<ContractStore.Contract> list = all.stream().filter(k -> mine == k.poster().equals(p.getUniqueId())).toList();
        int per = 5;
        int from = page * per;
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return mine ? "<gold>Mis contratos" : "<gold>Tablón de contratos";
            }

            @Override
            List<String> text(Player viewer) {
                return List.of(mine ? "Toca uno para cancelarlo y recuperar el pago." : "Entrega lo que piden y cobra al instante. Lo pagado ya está en garantía.",
                        "Publicar: /contrato crear <material> <cantidad> <pago>  (comisión "
                                + Math.round(plugin.getConfig().getDouble("contratos.comision", 0.02) * 100) + " %)");
            }

            @Override
            List<Button> buttons(Player viewer) {
                List<Button> out = new ArrayList<>();
                for (int i = from; i < list.size() && i < from + per; i++) {
                    ContractStore.Contract k = list.get(i);
                    Material m = Material.matchMaterial(k.material());
                    String owner = Bukkit.getOfflinePlayer(k.poster()).getName();
                    long days = Math.max(0, (k.expiresAt() - System.currentTimeMillis()) / 86_400_000L);
                    out.add(new Button("<white>" + k.amount() + " × " + k.material().toLowerCase(Locale.ROOT) + " <gold>" + money(k.reward() - k.fee()),
                            m == null ? Material.PAPER : m,
                            List.of("#" + k.id() + " · pide " + (owner == null ? "?" : owner), "Vence en " + days + " día(s)",
                                    mine ? "Toca para cancelar" : "Toca para entregar"),
                            v -> {
                                if (mine) {
                                    cancel(v, k.id());
                                } else {
                                    confirm(v, k);
                                }
                            }));
                }
                if (list.size() > from + per) {
                    out.add(new Button("<yellow>Más →", Material.ARROW, List.of(), v -> board(v, all, page + 1, mine)));
                }
                out.add(mine ? new Button("<gray>Ver el tablón", Material.OAK_SIGN, List.of(), v -> board(v, all, 0, false))
                        : new Button("<aqua>Mis contratos", Material.NAME_TAG, List.of(), v -> board(v, all, 0, true)));
                return out;
            }
        });
    }

    private void confirm(Player p, ContractStore.Contract k) {
        plugin.menus().open(p, new Menu() {
            @Override
            String title() {
                return "<gold>Contrato #" + k.id();
            }

            @Override
            List<String> text(Player viewer) {
                return List.of("Entregas " + k.amount() + " × " + k.material().toLowerCase(Locale.ROOT) + " (normales, sin encantar).",
                        "Cobras " + money(k.reward() - k.fee()) + " al momento. Los objetos van al buzón de quien lo pidió.");
            }

            @Override
            List<Button> buttons(Player viewer) {
                return List.of(new Button("<green>Entregar y cobrar", Material.LIME_DYE, List.of(), v -> deliver(v, k)),
                        new Button("<gray>Volver", Material.ARROW, List.of(), Contracts.this::open));
            }
        });
    }

    // ------------------------------------------------------------------ comando

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            plugin.send(sender, "only-players");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "crear", "publicar" -> {
                if (args.length < 4) {
                    plugin.send(p, "contract-usage");
                } else {
                    create(p, args[1], args[2], args[3]);
                }
            }
            case "cancelar" -> {
                try {
                    cancel(p, Long.parseLong(args.length > 1 ? args[1].replace("#", "") : ""));
                } catch (NumberFormatException e) {
                    plugin.send(p, "contract-usage");
                }
            }
            default -> open(p);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return List.of("crear", "cancelar");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("crear")) {
            String pre = args[1].toUpperCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Material m : Material.values()) {
                if (out.size() < 40 && m.isItem() && m.name().startsWith(pre)) {
                    out.add(m.name().toLowerCase(Locale.ROOT));
                }
            }
            return out;
        }
        return List.of();
    }
}

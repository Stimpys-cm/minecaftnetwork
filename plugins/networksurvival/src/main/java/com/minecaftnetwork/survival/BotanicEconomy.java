package com.minecaftnetwork.survival;

import java.util.List;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

/**
 * Proveedor de Vault de Botanic Economy. Otros plugins (QuickShop, GriefPrevention…) cobran y pagan por aquí;
 * sus movimientos quedan en el ledger con motivo VAULT. Sin bancos (el banco del Survival es /banco).
 */
final class BotanicEconomy implements Economy {

    private static final String REASON = "VAULT";
    private final EconomyService service;

    BotanicEconomy(EconomyService service) {
        this.service = service;
    }

    @Override public boolean isEnabled() { return service.active(); }
    @Override public String getName() { return "Botanic Economy"; }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return 2; }
    @Override public String format(double amount) { return service.format(EconomyService.cents(amount)); }
    @Override public String currencyNamePlural() { return "dólares"; }
    @Override public String currencyNameSingular() { return "dólar"; }

    @Override public boolean hasAccount(OfflinePlayer p) { return p != null && service.accounts().has(p.getUniqueId()); }
    @Override public boolean hasAccount(OfflinePlayer p, String world) { return hasAccount(p); }
    @Override public boolean hasAccount(String name) { return hasAccount(byName(name)); }
    @Override public boolean hasAccount(String name, String world) { return hasAccount(byName(name)); }

    @Override public double getBalance(OfflinePlayer p) { return p == null ? 0 : EconomyService.dollars(service.balance(p.getUniqueId())); }
    @Override public double getBalance(OfflinePlayer p, String world) { return getBalance(p); }
    @Override public double getBalance(String name) { return getBalance(byName(name)); }
    @Override public double getBalance(String name, String world) { return getBalance(byName(name)); }

    @Override public boolean has(OfflinePlayer p, double amount) {
        long cents = EconomyService.cents(amount);
        return p != null && cents >= 0 && service.balance(p.getUniqueId()) >= cents;
    }
    @Override public boolean has(OfflinePlayer p, String world, double amount) { return has(p, amount); }
    @Override public boolean has(String name, double amount) { return has(byName(name), amount); }
    @Override public boolean has(String name, String world, double amount) { return has(byName(name), amount); }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer p, double amount) {
        if (p == null) {
            return fail(amount, 0, "Jugador desconocido");
        }
        long cents = EconomyService.cents(amount);
        if (cents == 0) {
            return new EconomyResponse(0, getBalance(p), EconomyResponse.ResponseType.SUCCESS, null);
        }
        Accounts.Result r = cents < 0 ? Accounts.Result.INVALID : service.withdraw(p.getUniqueId(), cents, REASON, null);
        return response(r, amount, p);
    }
    @Override public EconomyResponse withdrawPlayer(OfflinePlayer p, String world, double amount) { return withdrawPlayer(p, amount); }
    @Override public EconomyResponse withdrawPlayer(String name, double amount) { return withdrawPlayer(byName(name), amount); }
    @Override public EconomyResponse withdrawPlayer(String name, String world, double amount) { return withdrawPlayer(byName(name), amount); }

    @Override public EconomyResponse depositPlayer(OfflinePlayer p, double amount) {
        if (p == null) {
            return fail(amount, 0, "Jugador desconocido");
        }
        long cents = EconomyService.cents(amount);
        if (cents == 0) {
            return new EconomyResponse(0, getBalance(p), EconomyResponse.ResponseType.SUCCESS, null);
        }
        service.ensureAccount(p.getUniqueId(), EconomyService.isPlayer(p));
        Accounts.Result r = cents < 0 ? Accounts.Result.INVALID : service.deposit(p.getUniqueId(), cents, REASON, null);
        return response(r, amount, p);
    }
    @Override public EconomyResponse depositPlayer(OfflinePlayer p, String world, double amount) { return depositPlayer(p, amount); }
    @Override public EconomyResponse depositPlayer(String name, double amount) { return depositPlayer(byName(name), amount); }
    @Override public EconomyResponse depositPlayer(String name, String world, double amount) { return depositPlayer(byName(name), amount); }

    @Override public boolean createPlayerAccount(OfflinePlayer p) { return p != null && service.ensureAccount(p.getUniqueId(), EconomyService.isPlayer(p)); }
    @Override public boolean createPlayerAccount(OfflinePlayer p, String world) { return createPlayerAccount(p); }
    @Override public boolean createPlayerAccount(String name) { return createPlayerAccount(byName(name)); }
    @Override public boolean createPlayerAccount(String name, String world) { return createPlayerAccount(byName(name)); }

    // Sin bancos de Vault.
    @Override public EconomyResponse createBank(String name, String player) { return noBanks(); }
    @Override public EconomyResponse createBank(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse deleteBank(String name) { return noBanks(); }
    @Override public EconomyResponse bankBalance(String name) { return noBanks(); }
    @Override public EconomyResponse bankHas(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, String playerName) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, String playerName) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer player) { return noBanks(); }
    @Override public List<String> getBanks() { return List.of(); }

    private EconomyResponse response(Accounts.Result r, double amount, OfflinePlayer p) {
        double balance = getBalance(p);
        return switch (r) {
            case OK -> new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null);
            case INSUFFICIENT -> fail(amount, balance, "Fondos insuficientes");
            case NO_ACCOUNT -> fail(amount, balance, "Sin cuenta");
            case INVALID -> fail(amount, balance, "Cantidad inválida");
        };
    }

    private static EconomyResponse fail(double amount, double balance, String why) {
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.FAILURE, why);
    }

    private static EconomyResponse noBanks() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Botanic Economy no usa bancos de Vault");
    }

    private static OfflinePlayer byName(String name) {
        return name == null ? null : Bukkit.getOfflinePlayerIfCached(name);
    }
}

package com.minecaftnetwork.survival;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Survival de Botanic Network: pueblo inicial (spawn construido y protegido, ver Village y VillageGuard),
 * /spawn y /setspawn, bienvenida y kit de inicio para jugadores nuevos, reaparición en el spawn y borde del mundo.
 * Lo demás (casas, /tpa, dinero, kits, protecciones) lo hacen EssentialsX y GriefPrevention.
 */
public final class NetworkSurvival extends JavaPlugin implements Listener {

    private static final MiniMessage MM = Botanic.MM;

    /** Viajes a /spawn esperando el retraso: jugador → tarea. */
    private final Map<UUID, BukkitTask> pending = new HashMap<>();
    private Village village;
    private Village.Placed placed;
    private Mine mine;
    private Shop shop;
    private Fun fun;
    private Events events;
    private Auctions auctions;
    private Crates crates;
    private final BotanicDb db = new BotanicDb(this);
    private Ledger ledger;
    private Resources resources;
    private Bank bank;
    private Cash cash;
    private GpBridge gp;
    private Cities cities;
    private Clans clans;
    private Progress progress;
    private Monitor monitor;
    private Npcs npcs;
    private SpawnRules spawnRules;
    private NpcMenu npcMenu;
    private Bosses bosses;
    private Dungeons dungeons;
    private Nightmare nightmare;
    private Koth koth;
    private VillageProjects villageProjects;
    private Guilds guilds;
    private WeeklyCalendar calendar;
    private Nations nations;
    private Sieges sieges;
    private BattlePass pass;
    private Gazette gazette;
    private BlueMapBridge blueMap;
    private RemixBosses remix;
    private Raid raid;
    private Relics relics;
    private WelcomeBack welcomeBack;
    private Hosts hosts;
    private StaffMode staffMode;
    private JoinDigest joinDigest;
    private DynamicLights dynamicLights;
    private Boosters boosters;
    private Cosmetics cosmetics;
    private Store store;
    private Tools tools;
    private MainMenu menu;
    private Items items;
    private ModuleRegistry modules;
    private DataLayer dataLayer;
    private EconomyService economy;
    private Market market;
    private AntiAlt antiAlt;
    private MobRewards mobRewards;
    private Lottery lottery;
    private Inflation inflation;
    private CombatTag combat;
    private Graves graves;
    private PlacedBlocks placedBlocks;
    private Talents talents;
    private EssenceWallet essences;
    private ToolForge forge;
    private TalentEffects talentEffects;
    private AccessorySlots accessorySlots;
    private Titles titles;
    private Bestiary bestiary;
    private Journal journal;
    private Tutorial tutorial;
    private CityLands cityLands;
    private CityFoundation cityFoundation;
    private CityGov cityGov;
    private CityPlots cityPlots;
    private CityUpkeep cityUpkeep;
    private CityPrestige cityPrestige;
    private Contracts contracts;
    private Social social;
    private Models models;
    private Rifts rifts;
    private MarchitezPack pack;
    private Mailbox mailbox;
    private Duels duels;
    private Votes votes;
    private MenuRouter<Player, Menu> menus;

    @Override
    public void onLoad() {
        // Antes de que Paper cargue los mundos: anti-xray del Nether y del End (Botanic Protection).
        AntiXray.writeWorldOverrides(this);
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateEconomy();
        addMissingDefaults();
        db.start();
        // T0.4: pool + migraciones; arranca en otro hilo y no frena el encendido
        dataLayer = new DataLayer(this);
        dataLayer.start();
        // T1.1: Botanic Economy (centavos + ledger) como único proveedor de Vault; espera a la capa de datos
        economy = new EconomyService(this);
        economy.start();
        getServer().getPluginManager().registerEvents(economy, this);
        bind(economy, "dinero", "pagar", "topdinero");
        getServer().getPluginManager().registerEvents(new CommandCosts(this), this);
        antiAlt = new AntiAlt(this);   // T1.3: hash de IP, tiempo activo y AFK
        antiAlt.load();
        antiAlt.start();
        getServer().getPluginManager().registerEvents(antiAlt, this);
        inflation = new Inflation(this);   // T1.7: factor de los grifos e Índice Botánico
        inflation.start();
        bind(inflation, "indice");
        mobRewards = new MobRewards(this);   // T1.4: daño mínimo, anti-granja y topes
        mobRewards.load();
        mobRewards.start();
        getServer().getPluginManager().registerEvents(mobRewards, this);
        ledger = new Ledger(this);
        ledger.start();
        monitor = new Monitor(this);
        monitor.start();
        getServer().getPluginManager().registerEvents(this, this);
        VillageGuard guard = new VillageGuard(this);
        getServer().getPluginManager().registerEvents(guard, this);
        // GriefPrevention puede cargar después: se engancha en el primer tick.
        Bukkit.getScheduler().runTask(this, guard::hookGriefPrevention);
        bind(guard, "buildaldea");
        guard.startPatrol();
        village = new Village(this);
        mine = new Mine(this);
        shop = new Shop(this);
        shop.load();
        market = new Market(this);   // T1.2: tramos, tope diario y precios dinámicos del Comerciante
        market.load();
        market.start();
        events = new Events(this);
        events.start();
        getServer().getPluginManager().registerEvents(events, this);
        crates = new Crates(this);
        crates.load();
        getServer().getPluginManager().registerEvents(crates, this);
        mailbox = new Mailbox(this);   // T1.6: buzón en MariaDB; las subastas lo usan
        getServer().getPluginManager().registerEvents(mailbox, this);
        bind(mailbox, "buzon");
        auctions = new Auctions(this);
        auctions.start();
        mailbox.start();
        duels = new Duels(this);   // T1.6: duelos con apuesta retenida
        duels.start();
        getServer().getPluginManager().registerEvents(duels, this);
        bind(duels, "duelo");
        placedBlocks = new PlacedBlocks(this);   // T2.1: bloques puestos por jugadores, en el PDC del chunk
        placedBlocks.start();
        getServer().getPluginManager().registerEvents(placedBlocks, this);
        combat = new CombatTag(this);   // T1.8: combat tag, comandos de escape y salir en combate
        combat.load();
        combat.start();
        getServer().getPluginManager().registerEvents(combat, this);
        graves = new Graves(this);   // tumbas al morir
        graves.enable();
        getServer().getPluginManager().registerEvents(graves, this);
        getServer().getPluginManager().registerEvents(auctions, this);
        progress = new Progress(this);
        joinDigest = new JoinDigest(this);   // avisos al entrar, juntos en un bloque
        fun = new Fun(this);
        fun.start();
        getServer().getPluginManager().registerEvents(fun, this);
        getServer().getPluginManager().registerEvents(shop, this);
        resources = new Resources(this);
        resources.start();
        bank = new Bank(this);
        lottery = new Lottery(this);   // T1.5: lotería del domingo y votos
        lottery.start();
        bind(lottery, "loteria");
        votes = new Votes(this);
        bank.start();
        getServer().getPluginManager().registerEvents(bank, this);
        cash = new Cash(this);   // efectivo: monedas, billetes y cajeros
        cash.start();
        getServer().getPluginManager().registerEvents(cash, this);
        bind(cash, "efectivo", "cajero");
        Commands commands = new Commands(this);
        for (String name : new String[]{"spawn", "setspawn", "tienda", "vender", "mina", "survival", "networksurvival",
                "diario", "misiones", "top", "evento", "subasta", "cajas", "recursos", "banco"}) {
            org.bukkit.command.PluginCommand pc = getCommand(name);
            if (pc != null) {
                pc.setExecutor(commands);
                pc.setTabCompleter(commands);
            }
        }
        gp = new GpBridge(this);
        Bukkit.getScheduler().runTask(this, gp::hook);
        cities = new Cities(this, gp);
        cities.start();
        clans = new Clans(this);
        clans.start();
        getServer().getPluginManager().registerEvents(clans, this);
        bind(cities, "ciudad", "nacion");
        bind(clans, "clan", "cc");
        progress.start();
        essences = new EssenceWallet(this);   // T2.4: esencias virtuales con tope semanal de estrellas
        essences.start();
        getServer().getPluginManager().registerEvents(essences, this);
        forge = new ToolForge(this);   // T2.5: registro de herramientas, sin Mending y /reparar
        getServer().getPluginManager().registerEvents(forge, this);
        bind(forge, "reparar");
        talents = new Talents(this);   // T2.3: árbol de talentos
        talents.start();
        getServer().getPluginManager().registerEvents(talents, this);
        bind(talents, "talentos");
        talentEffects = new TalentEffects(this);
        talentEffects.start();
        getServer().getPluginManager().registerEvents(talentEffects, this);
        getServer().getPluginManager().registerEvents(progress, this);
        bind(progress, "habilidades", "profesion", "logros", "temporada");
        npcMenu = new NpcMenu(this);
        getServer().getPluginManager().registerEvents(npcMenu, this);
        npcs = new Npcs(this);
        getServer().getPluginManager().registerEvents(npcs, this);
        npcs.start();
        bosses = new Bosses(this);
        getServer().getPluginManager().registerEvents(bosses, this);
        bosses.start();
        nightmare = new Nightmare(this);   // T4.4: Pesadilla I–V
        getServer().getPluginManager().registerEvents(nightmare, this);
        nightmare.start();
        dungeons = new Dungeons(this);
        getServer().getPluginManager().registerEvents(dungeons, this);
        getServer().getPluginManager().registerEvents(new DungeonGuard(dungeons), this);   // protección completa del mundo de mazmorras
        dungeons.start();
        bind(dungeons, "mazmorra");
        items = new Items(this);
        getServer().getPluginManager().registerEvents(items, this);
        items.start();
        bind(items, "mejorar", "accesorios", "esencias");
        accessorySlots = new AccessorySlots(this);   // T2.6: 3 ranuras de accesorios en MariaDB
        accessorySlots.start();
        getServer().getPluginManager().registerEvents(accessorySlots, this);
        getServer().getPluginManager().registerEvents(new VocationEffects(this), this);   // T2.6: explorador
        titles = new Titles(this);   // T2.7: títulos, bestiario y bitácora
        titles.start();
        getServer().getPluginManager().registerEvents(titles, this);
        bind(titles, "titulo");   // elegir el título que sale en el chat
        bestiary = new Bestiary(this);
        bestiary.start();
        getServer().getPluginManager().registerEvents(bestiary, this);
        bind(bestiary, "bestiario");
        journal = new Journal(this);
        journal.start();
        getServer().getPluginManager().registerEvents(journal, this);
        bind(journal, "bitacora");
        tutorial = new Tutorial(this);   // T2.8: tutorial Brote con el Guía de viajes
        tutorial.start();
        getServer().getPluginManager().registerEvents(tutorial, this);
        bind(tutorial, "brote");
        cityLands = new CityLands(this);   // T3.1: índice espacial y protección de las ciudades nuevas
        getServer().getPluginManager().registerEvents(cityLands, this);
        if (dataLayer != null) {
            dataLayer.ready().thenRun(() -> {
                if (isEnabled()) {
                    Bukkit.getScheduler().runTask(this, () -> {
                        cityLands.reload();
                        cityFoundation.start();
                        cityGov.start();
                        cityPlots.start();
                        cityUpkeep.start();
                        cityPrestige.start();
                        villageProjects.start();
                        guilds.start();
                        nations.start();
                        sieges.start();
                        pass.start();
                        gazette.start();
                        boosters.start();
                        cosmetics.start();
                        bosses.loadRotation();   // T7.1
                        store.start();
                    });
                }
            });
        }
        Bukkit.getScheduler().runTask(this, cityLands::hookGriefPrevention);
        cityFoundation = new CityFoundation(this);   // T3.2: Piedra de Fundación (única forma de fundar)
        getServer().getPluginManager().registerEvents(cityFoundation, this);
        cityGov = new CityGov(this);   // T3.3: roles, permisos y registro de las ciudades nuevas
        cityPlots = new CityPlots(this);   // T3.4: parcelas, impuestos y morosidad
        cityUpkeep = new CityUpkeep(this);   // T3.5: niveles, mantenimiento, edificios y beneficios
        getServer().getPluginManager().registerEvents(cityUpkeep, this);
        cityPrestige = new CityPrestige(this);   // T3.6: prestigio semanal y /ciudades
        contracts = new Contracts(this);   // T3.7: tablón de contratos, reputación y mentoría
        contracts.start();
        bind(contracts, "contrato");
        social = new Social(this);
        social.start();
        getServer().getPluginManager().registerEvents(social, this);
        bind(social, "gracias", "mentor");
        models = new Models(this);   // T4.1: modelos con BetterModel o mob vanilla
        Bukkit.getScheduler().runTask(this, models::load);   // BetterModel puede cargar después
        models.start();
        getServer().getPluginManager().registerEvents(models, this);
        rifts = new Rifts(this);   // T4.2: Grietas de la Marchitez
        Bukkit.getScheduler().runTask(this, rifts::start);   // con los mundos ya cargados
        getServer().getPluginManager().registerEvents(rifts, this);
        bind(rifts, "grietas");
        koth = new Koth(this);   // T4.6: KOTH en el mundo de recursos
        getServer().getPluginManager().registerEvents(koth, this);
        koth.start();
        bind(koth, "koth");
        villageProjects = new VillageProjects(this);   // T5.1: Proyectos de la Aldea (arranca con la base de datos)
        bind(villageProjects, "proyectos");
        guilds = new Guilds(this);   // T5.2: gremios de oficio y Encargos (arranca con la base de datos)
        getServer().getPluginManager().registerEvents(guilds, this);
        bind(guilds, "gremio");
        calendar = new WeeklyCalendar(this);   // T5.3: calendario semanal fijo
        calendar.start();
        bind(calendar, "calendario");
        nations = new Nations(this);   // T5.4: naciones de las ciudades nuevas (/nacion las enruta Cities)
        sieges = new Sieges(this);   // T5.5: Guerras de Asedio en arena aparte
        getServer().getPluginManager().registerEvents(sieges, this);
        pass = new BattlePass(this);   // T5.6: Pase de temporada (arranca con la base de datos)
        bind(pass, "pase");
        gazette = new Gazette(this);   // T5.7: Gaceta Botánica (arranca con la base de datos)
        bind(gazette, "gaceta");
        blueMap = new BlueMapBridge(this);   // T5.7: marcadores en BlueMap, solo si está instalado
        Bukkit.getScheduler().runTask(this, blueMap::start);
        remix = new RemixBosses(this);   // T5.8: Wither de Raíces y Guardián Profundo (solo en eventos)
        getServer().getPluginManager().registerEvents(remix, this);
        bind(remix, "desafio");
        remix.start();
        raid = new Raid(this);   // raid de temporada: Corazón de la Marchitez
        getServer().getPluginManager().registerEvents(raid, this);
        bind(raid, "raid");
        raid.start();
        relics = new Relics(this);   // Reliquias y Runas
        getServer().getPluginManager().registerEvents(relics, this);
        bind(relics, "reliquias");
        welcomeBack = new WelcomeBack(this);   // bienvenida de regreso tras días sin jugar
        getServer().getPluginManager().registerEvents(welcomeBack, this);
        bind(welcomeBack, "regreso");
        hosts = new Hosts(this);   // Kit de Anfitrión: eventos de jugadores con premio en garantía
        getServer().getPluginManager().registerEvents(hosts, this);
        bind(hosts, "anfitrion");
        staffMode = new StaffMode(this);   // modo staff: vanish, inspeccionar, congelar, registro
        getServer().getPluginManager().registerEvents(staffMode, this);
        bind(staffMode, "staff");
        boosters = new Boosters(this);   // T6.2: boosters globales en cola (arranca con la base de datos)
        bind(boosters, "booster");
        cosmetics = new Cosmetics(this);   // T6.2: sombreros, estelas y aspectos (arranca con la base de datos)
        getServer().getPluginManager().registerEvents(cosmetics, this);
        bind(cosmetics, "cosmeticos");
        store = new Store(this);   // T6.1: tienda propia con Stripe y Clip (apagada hasta poner las claves)
        bind(store, "apoyar");
        pack = new MarchitezPack(this);   // T4.7: Pack Marchitez (Java) y copia del pack Bedrock a Geyser
        getServer().getPluginManager().registerEvents(pack, this);
        bind(pack, "pack");
        pack.load();
        tools = new Tools(this);
        getServer().getPluginManager().registerEvents(tools, this);
        bind(tools, "herramientas");
        spawnRules = new SpawnRules(this);
        getServer().getPluginManager().registerEvents(spawnRules, this);
        Plaza plaza = new Plaza(this);
        getServer().getPluginManager().registerEvents(plaza, this);
        bind(plaza, "taberna", "pueblo");
        // T0.5: menús dobles (cofre en Java, formulario en Bedrock)
        ChestMenu chestMenu = new ChestMenu(this);
        getServer().getPluginManager().registerEvents(chestMenu, this);
        menus = new MenuRouter<>(this::isBedrock, chestMenu::show, (pl, m) -> FloodgateForm.show(this, pl, m), getLogger());
        menu = new MainMenu(this);
        getServer().getPluginManager().registerEvents(menu, this);
        bind(menu, "menu");
        forgetOldVillageIfReset();
        loadPlaced();
        if (placed != null) {
            mine.start();
        }
        applyWorldBorder();
        registerModules();
        // Construcción a medias (el servidor se apagó mientras se construía): continuar donde quedó.
        if (village.hasPendingBuild()) {
            Bukkit.getScheduler().runTaskLater(this, () -> village.resume(Bukkit.getConsoleSender()), 40L);
        } else if (placed == null && getConfig().getBoolean("village.auto-build", true)) {
            // Primera vez: construir el pueblo inicial en cuanto el servidor termine de arrancar.
            Bukkit.getScheduler().runTaskLater(this, () -> village.build(Bukkit.getWorlds().getFirst(),
                    Bukkit.getConsoleSender(), () -> { }), 40L);
        }
    }

    // ------------------------------------------------------------------ Pueblo inicial

    /**
     * scripts\reset-survival deja el archivo "reiniciar-pueblo" al cambiar el mundo: se olvida el pueblo, el spawn
     * y el sitio elegido del mundo viejo, y se vuelve a construir solo en el mundo nuevo.
     */
    private void forgetOldVillageIfReset() {
        java.io.File flag = new java.io.File(getDataFolder(), "reiniciar-pueblo");
        if (!flag.exists()) {
            return;
        }
        FileConfiguration c = getConfig();
        for (String k : new String[]{"built", "center-chosen", "ground", "radius", "blend", "farm", "mine-shaft", "biome",
                "world", "progress"}) {
            c.set("village." + k, null);
        }
        c.set("village.built", false);
        c.set("village.center-chosen", false);
        c.set("village.center-x", 0);
        c.set("village.center-z", 0);
        c.set("village.auto-build", true);
        c.set("spawn.world", "");
        saveConfig();
        if (!flag.delete()) {
            getLogger().warning("No se pudo borrar " + flag + ": bórralo a mano para no reiniciar el pueblo otra vez.");
        }
        getLogger().info("Mundo nuevo: se olvidó el pueblo viejo y se construirá uno nuevo.");
    }

    Village.Placed placedVillage() {
        return placed;
    }

    Mine mine() {
        return mine;
    }

    Crates crates() {
        return crates;
    }

    Auctions auctions() {
        return auctions;
    }

    Events events() {
        return events;
    }

    Fun fun() {
        return fun;
    }

    Shop shop() {
        return shop;
    }

    boolean isBedrock(Player p) {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            return false;
        }
        try {
            return ShopForms.isBedrock(p.getUniqueId());
        } catch (NoClassDefFoundError e) {
            return false;
        }
    }

    boolean villageBuilding() {
        return village != null && village.isBuilding();
    }

    private void loadPlaced() {
        FileConfiguration c = getConfig();
        if (!c.getBoolean("village.built", false)) {
            placed = null;
            return;
        }
        int[] farm = Village.parseInts(c.getIntegerList("village.farm"), 4);
        if (farm == null && village != null) {
            // un pueblo guardado sin la granja: se toma del mapa (si no, la granja quedaría protegida como el resto)
            farm = village.mapFarm();
            if (farm != null) {
                c.set("village.farm", java.util.Arrays.stream(farm).boxed().toList());
                saveConfig();
                getLogger().info("Granja comunal recuperada del mapa: " + java.util.Arrays.toString(farm) + ".");
            }
        }
        placed = new Village.Placed(c.getString("village.world", "world"), c.getInt("village.center-x"),
                c.getInt("village.center-z"), c.getInt("village.ground"), c.getInt("village.radius", 50),
                c.getInt("village.blend", 70), farm,
                Village.parseInts(c.getIntegerList("village.mine-shaft"), 2));
    }

    /** Lo llama Village al terminar: guarda la zona protegida y mueve el spawn a la plaza. */
    void villageBuilt(Village.Placed p, Location spawn, org.bukkit.block.Biome biome) {
        FileConfiguration c = getConfig();
        c.set("village.built", true);
        c.set("village.blend", p.blend());
        c.set("village.mine-shaft", p.shaft() == null ? null : java.util.Arrays.stream(p.shaft()).boxed().toList());
        if (biome != null) {
            c.set("village.biome", biome.getKey().getKey());
        }
        c.set("village.world", p.world());
        c.set("village.ground", p.ground());
        c.set("village.radius", p.radius());
        c.set("village.farm", p.farm() == null ? null : java.util.Arrays.stream(p.farm()).boxed().toList());
        placed = p;
        setSpawn(spawn);   // también guarda el config
        mine.start();
        // quien estaba dentro del pueblo mientras se construía va a la plaza (así nadie queda atrapado)
        for (Player pl : Bukkit.getOnlinePlayers()) {
            Location l = pl.getLocation();
            if (l.getWorld().getName().equals(p.world())
                    && Math.hypot(l.getX() - p.cx(), l.getZ() - p.cz()) <= p.blend()) {
                pl.teleportAsync(spawn);
            }
        }
    }

    /** Lo llama Village al deshacer el pueblo: ya no hay zona protegida y el spawn vuelve al terreno original. */
    void villageRemoved(Location safe) {
        FileConfiguration c = getConfig();
        c.set("village.built", false);
        // que no se vuelva a construir solo al arrancar: se construye con /networksurvival pueblo confirmar
        c.set("village.auto-build", false);
        placed = null;
        mine.stop();
        setSpawn(safe);   // también guarda el config
        for (Player pl : Bukkit.getOnlinePlayers()) {
            Location l = pl.getLocation();
            if (l.getWorld().equals(safe.getWorld()) && Math.hypot(l.getX() - safe.getX(), l.getZ() - safe.getZ()) <= 80) {
                pl.teleportAsync(safe);
            }
        }
    }

    @Override
    public void onDisable() {
        if (dynamicLights != null) {
            dynamicLights.disable();
        }
        if (village != null) {
            village.shutdown();
        }
        if (fun != null) {
            fun.shutdown();
        }
        if (events != null) {
            events.stop();
        }
        if (auctions != null) {
            auctions.shutdown();
        }
        if (duels != null) {
            duels.stop();   // devuelve las apuestas antes de que se guarde la economía
        }
        if (mine != null) {
            mine.stop();
        }
        pending.values().forEach(BukkitTask::cancel);
        pending.clear();
        if (monitor != null) {
            monitor.stop();
        }
        if (dungeons != null) {
            dungeons.stop();
        }
        if (nightmare != null) {
            nightmare.stop();
        }
        if (koth != null) {
            koth.stop();
        }
        if (villageProjects != null) {
            villageProjects.stop();
        }
        if (guilds != null) {
            guilds.stop();
        }
        if (calendar != null) {
            calendar.stop();
        }
        if (nations != null) {
            nations.stop();
        }
        if (sieges != null) {
            sieges.stop();
        }
        if (pass != null) {
            pass.stop();
        }
        if (gazette != null) {
            gazette.stop();
        }
        if (blueMap != null) {
            blueMap.stop();
        }
        if (raid != null) {
            raid.stop();
        }
        if (staffMode != null) {
            staffMode.stop();   // devuelve el inventario a quien siga en el modo antes de guardar
        }
        if (hosts != null) {
            hosts.stop();
        }
        if (remix != null) {
            remix.stop();
        }
        if (boosters != null) {
            boosters.stop();
        }
        if (cosmetics != null) {
            cosmetics.stop();
        }
        if (store != null) {
            store.stop();
        }
        if (items != null) {
            items.stop();
        }
        if (bosses != null) {
            bosses.stop();
        }
        if (npcs != null) {
            npcs.stop();
        }
        if (resources != null) {
            resources.stop();
        }
        if (progress != null) {
            progress.stop();
        }
        if (ledger != null) {
            ledger.shutdown();
        }
        if (mobRewards != null) {
            mobRewards.stop();
        }
        if (lottery != null) {
            lottery.stop();
        }
        if (inflation != null) {
            inflation.stop();
        }
        if (graves != null) {
            graves.disable();
        }
        if (combat != null) {
            combat.stop();
        }
        if (placedBlocks != null) {
            placedBlocks.stop();
        }
        if (bestiary != null) {
            bestiary.stop();
        }
        if (contracts != null) {
            contracts.stop();
        }
        if (pack != null) {
            pack.stop();
        }
        if (cityFoundation != null) {
            cityFoundation.stop();
        }
        if (cityGov != null) {
            cityGov.stop();
        }
        if (cityPlots != null) {
            cityPlots.stop();
        }
        if (cityUpkeep != null) {
            cityUpkeep.stop();
        }
        if (cityPrestige != null) {
            cityPrestige.stop();
        }
        if (rifts != null) {
            rifts.stop();
        }
        if (social != null) {
            social.stop();
        }
        if (talentEffects != null) {
            talentEffects.stop();
        }
        if (essences != null) {
            essences.stop();
        }
        if (antiAlt != null) {
            antiAlt.stop();
        }
        if (market != null) {
            market.stop();
        }
        if (cash != null) {
            cash.stop();
        }
        if (economy != null) {
            economy.stop();   // antes que la capa de datos: escribe lo pendiente
        }
        if (dataLayer != null) {
            dataLayer.stop();
        }
        db.shutdown();   // al final: espera a que terminen las escrituras de arriba
    }

    /** El jar del plugin (DataLayer lee de aquí las migraciones). */
    java.io.File pluginJar() {
        return getFile();
    }

    /** Abre un {@link Menu} en la versión que toca a cada jugador. */
    MenuRouter<Player, Menu> menus() {
        return menus;
    }

    AntiAlt antiAlt() {
        return antiAlt;
    }

    Market market() {
        return market;
    }

    EconomyService economy() {
        return economy;
    }

    DataLayer dataLayer() {
        return dataLayer;
    }

    private <T extends org.bukkit.command.CommandExecutor & org.bukkit.command.TabCompleter> void bind(T handler, String... names) {
        for (String name : names) {
            org.bukkit.command.PluginCommand pc = getCommand(name);
            if (pc != null) {
                pc.setExecutor(handler);
                pc.setTabCompleter(handler);
            }
        }
    }

    /** Ciudades y naciones (null hasta que arranca). */
    Cities cities() {
        return cities;
    }

    /** Botanic Skills: habilidades, profesiones, logros y temporadas. */
    Progress progress() {
        return progress;
    }

    /** Menús de los aldeanos. */
    NpcMenu npcMenu() {
        return npcMenu;
    }

    /** Botanic Spawn: servicios que solo se usan en el pueblo. */
    SpawnRules spawnRules() {
        return spawnRules;
    }

    /** Botanic NPCs: aldeanos que abren menús. */
    Npcs npcs() {
        return npcs;
    }

    /** Botanic Events: jefes. */
    Bosses bosses() {
        return bosses;
    }

    /** Botanic Items: esencias, mejoras y accesorios. */
    Items items() {
        return items;
    }

    /** Botanic Economy: herramientas especiales. */
    Tools tools() {
        return tools;
    }

    /** Botanic Events: mazmorras. */
    Dungeons dungeons() {
        return dungeons;
    }

    Nightmare nightmare() {
        return nightmare;
    }

    Koth koth() {
        return koth;
    }

    VillageProjects villageProjects() {
        return villageProjects;
    }

    Guilds guilds() {
        return guilds;
    }

    Nations nations() {
        return nations;
    }

    Sieges sieges() {
        return sieges;
    }

    BattlePass pass() {
        return pass;
    }

    Gazette gazette() {
        return gazette;
    }

    RemixBosses remix() {
        return remix;
    }

    Raid raid() {
        return raid;
    }

    Relics relics() {
        return relics;
    }

    WelcomeBack welcomeBack() {
        return welcomeBack;
    }

    JoinDigest joinDigest() {
        return joinDigest;
    }

    StaffMode staffMode() {
        return staffMode;
    }

    Hosts hosts() {
        return hosts;
    }

    Boosters boosters() {
        return boosters;
    }

    Cosmetics cosmetics() {
        return cosmetics;
    }

    /** Clanes. */
    Clans clans() {
        return clans;
    }

    /** Botanic Economy: banco. */
    Bank bank() {
        return bank;
    }

    /** Efectivo (null hasta que arranca). */
    Cash cash() {
        return cash;
    }

    /** Botanic Worlds: mundo de recursos. */
    Resources resources() {
        return resources;
    }

    /** Botanic Economy: registro de movimientos de dinero. */
    Ledger ledger() {
        return ledger;
    }

    /** Botanic Analytics: muestras de rendimiento. */
    Monitor monitor() {
        return monitor;
    }

    /** Botanic Core: base de datos compartida por los módulos. */
    BotanicDb db() {
        return db;
    }

    // ------------------------------------------------------------------ Spawn

    /** Spawn configurado, o el spawn del mundo principal si no hay uno guardado o su mundo no existe. */
    Location spawn() {
        FileConfiguration c = getConfig();
        String worldName = c.getString("spawn.world", "");
        World world = worldName.isEmpty() ? null : Bukkit.getWorld(worldName);
        if (world == null) {
            return Bukkit.getWorlds().getFirst().getSpawnLocation();
        }
        return new Location(world, c.getDouble("spawn.x"), c.getDouble("spawn.y"), c.getDouble("spawn.z"),
                (float) c.getDouble("spawn.yaw"), (float) c.getDouble("spawn.pitch"));
    }

    void setSpawn(Location l) {
        FileConfiguration c = getConfig();
        c.set("spawn.world", l.getWorld().getName());
        c.set("spawn.x", round(l.getX()));
        c.set("spawn.y", round(l.getY()));
        c.set("spawn.z", round(l.getZ()));
        c.set("spawn.yaw", round(l.getYaw()));
        c.set("spawn.pitch", round(l.getPitch()));
        saveConfig();
        l.getWorld().setSpawnLocation(l);
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    /** /spawn: viaje con espera (moverse lo cancela). El staff va al instante. */
    void startSpawnTrip(Player p) {
        startTrip(p, spawn(), "spawn-done", "spawn");
    }

    /** Viaje a un lugar después de unos segundos quieto (spawn.delay-seconds), sin costo. */
    void startTrip(Player p, Location target, String doneKey) {
        startTrip(p, target, doneKey, null);
    }

    /**
     * Viaje a un lugar después de unos segundos quieto. Si costos-viaje.&lt;costKey&gt; es mayor que 0 se revisa el
     * dinero al pedirlo y se cobra justo al viajar (si se cancela por moverse, no se cobra). El staff viaja gratis.
     */
    void startTrip(Player p, Location target, String doneKey, String costKey) {
        cancelTrip(p.getUniqueId());
        boolean staff = p.hasPermission("networksurvival.admin");
        double cost = staff || costKey == null || shop == null || !shop.hasEconomy()
                ? 0 : Math.max(0, getConfig().getDouble("costos-viaje." + costKey, 0));
        if (cost > 0 && shop.balance(p) < cost) {
            send(p, "trip-no-money", "cost", shop.money(cost), "balance", shop.money(shop.balance(p)));
            return;
        }
        int seconds = Math.max(0, getConfig().getInt("spawn.delay-seconds", 3));
        if (seconds == 0 || staff) {
            paidTeleport(p, target, doneKey, cost);
            return;
        }
        send(p, "spawn-done".equals(doneKey) ? "spawn-wait" : "trip-wait", "seconds", String.valueOf(seconds));
        if (cost > 0) {
            send(p, "trip-cost", "cost", shop.money(cost));
        }
        BukkitTask task = Bukkit.getScheduler().runTaskLater(this, () -> {
            pending.remove(p.getUniqueId());
            if (p.isOnline()) {
                paidTeleport(p, target, doneKey, cost);
            }
        }, seconds * 20L);
        pending.put(p.getUniqueId(), task);
    }

    private void paidTeleport(Player p, Location target, String doneKey, double cost) {
        if (cost > 0 && !shop.withdraw(p, cost, "viaje", doneKey)) {
            send(p, "trip-no-money", "cost", shop.money(cost), "balance", shop.money(shop.balance(p)));
            return;
        }
        teleport(p, target, doneKey);
    }

    void teleport(Player p, Location target, String doneKey) {
        p.teleportAsync(target).thenAccept(ok -> {
            if (ok) {
                send(p, doneKey);
            }
        });
    }

    boolean cancelTrip(UUID id) {
        BukkitTask t = pending.remove(id);
        if (t != null) {
            t.cancel();
            return true;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onMove(PlayerMoveEvent e) {
        if (pending.isEmpty() || !e.hasChangedBlock()) {
            return;
        }
        if (cancelTrip(e.getPlayer().getUniqueId())) {
            send(e.getPlayer(), "spawn-cancelled");
        }
    }

    /**
     * Botanic Network: los letreros flotantes del pueblo construido antes del cambio de nombre decían "Botánica".
     * Al cargar sus entidades se cambia el texto (solo los TextDisplay que aún tienen el nombre viejo).
     */
    @EventHandler
    public void onEntitiesLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        for (org.bukkit.entity.Entity en : e.getEntities()) {
            if (en instanceof org.bukkit.entity.TextDisplay d) {
                String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(d.text());
                if (plain.contains("Botánica")) {
                    d.text(d.text()
                            .replaceText(b -> b.matchLiteral("Pueblo Botánica").replacement("Botanic Village"))
                            .replaceText(b -> b.matchLiteral("Survival de Botánica Network").replacement("Botanic Survival · Botanic Network"))
                            .replaceText(b -> b.matchLiteral("Botánica").replacement("Botanic")));
                }
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cancelTrip(e.getPlayer().getUniqueId());
        joinDigest.forget(e.getPlayer().getUniqueId());
        shop.forget(e.getPlayer().getUniqueId());
        ledger.forget(e.getPlayer().getUniqueId());
        resources.forget(e.getPlayer().getUniqueId());
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        if (getConfig().getBoolean("spawn.respawn-at-spawn", true) && !e.isBedSpawn() && !e.isAnchorSpawn()) {
            e.setRespawnLocation(spawn());
        }
    }

    // ------------------------------------------------------------------ Jugadores nuevos

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (village.isBuilding()) {
            send(p, "village-building-join");
        }
        if (p.hasPlayedBefore()) {
            send(p, "welcome-back", "player", p.getName());
            return;
        }
        // Un tick después: el jugador ya está en el mundo y Essentials ya creó sus datos.
        Bukkit.getScheduler().runTask(this, () -> {
            if (!p.isOnline()) {
                return;
            }
            p.teleportAsync(spawn());
            String kit = getConfig().getString("first-join.kit", "");
            if (!kit.isBlank() && Bukkit.getPluginManager().isPluginEnabled("Essentials")) {
                // Solo letras, números, - y _: el nombre del kit sale del config, pero igual no se arma un comando con otra cosa.
                if (kit.matches("[A-Za-z0-9_-]+")) {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "essentials:kit " + kit + " " + p.getName());
                } else {
                    getLogger().warning("first-join.kit tiene caracteres no válidos: " + kit);
                }
            }
            send(p, "welcome-first", "player", p.getName());
            if (getConfig().getBoolean("first-join.announce", true)) {
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (!other.equals(p)) {
                        send(other, "announce-first", "player", p.getName());
                    }
                }
            }
        });
    }

    // ------------------------------------------------------------------ Borde del mundo

    private void applyWorldBorder() {
        int radius = getConfig().getInt("world-border.radius", 0);
        if (radius <= 0) {
            return;
        }
        double cx = getConfig().getDouble("world-border.center-x");
        double cz = getConfig().getDouble("world-border.center-z");
        for (World w : Bukkit.getWorlds()) {
            // el mundo de recursos y el de mazmorras tienen su propio borde
            if ((resources != null && resources.isResourceWorld(w)) || (dungeons != null && dungeons.isDungeonWorld(w))) {
                continue;
            }
            switch (w.getEnvironment()) {
                case NORMAL -> {
                    w.getWorldBorder().setCenter(cx, cz);
                    w.getWorldBorder().setSize(radius * 2.0);
                }
                case NETHER -> {
                    w.getWorldBorder().setCenter(cx / 8.0, cz / 8.0);
                    w.getWorldBorder().setSize(Math.max(64, radius / 4.0));
                }
                default -> { }
            }
        }
        getLogger().info("Borde del mundo: radio " + radius + " bloques.");
    }

    /** /networksurvival pueblo cancelar */
    boolean cancelVillage() {
        return village.requestCancel();
    }

    /** /networksurvival pueblo restaurar confirmar */
    void restoreVillage(CommandSender sender) {
        village.restore(sender);
    }

    /** Reconstruye el pueblo (lo llama /networksurvival pueblo confirmar). */
    void rebuildVillage(CommandSender sender) {
        if (placed != null) {
            World w = Bukkit.getWorld(placed.world());
            if (w != null) {
                village.removeMarkers(w, placed);
            }
        }
        mine.stop();
        World target = placed != null && Bukkit.getWorld(placed.world()) != null
                ? Bukkit.getWorld(placed.world()) : Bukkit.getWorlds().getFirst();
        village.build(target, sender, () -> { });
    }

    /**
     * Un config.yml de una versión anterior no tiene las secciones nuevas (logros, mazmorras, jefes…): Bukkit las lee
     * como vacías. Aquí se agregan las secciones de primer nivel y los mensajes que falten, sin tocar lo que ya existe.
     */
    private void addMissingDefaults() {
        FileConfiguration c = getConfig();
        org.bukkit.configuration.Configuration d = c.getDefaults();
        if (d == null) {
            return;
        }
        java.util.List<String> added = new java.util.ArrayList<>();
        for (String key : d.getKeys(false)) {
            if (!c.isSet(key)) {
                c.set(key, plain(d.get(key)));
                added.add(key);
            }
        }
        int messages = 0;
        org.bukkit.configuration.ConfigurationSection dm = d.getConfigurationSection("messages");
        if (dm != null && !added.contains("messages")) {
            for (String k : dm.getKeys(false)) {
                if (!c.isSet("messages." + k)) {
                    c.set("messages." + k, plain(dm.get(k)));
                    messages++;
                }
            }
        }
        if (!added.isEmpty() || messages > 0) {
            saveConfig();
            reloadConfig();   // vuelve a leer el archivo: así las secciones nuevas se leen como secciones, no como mapas
            getLogger().info("config.yml completado: secciones nuevas " + added + ", mensajes nuevos " + messages + ".");
        }
    }

    /** Cambia un texto del config por el nuevo solo si sigue siendo (o contiene) el de fábrica anterior. */
    private static void replaceString(FileConfiguration c, String path, String from, String to, java.util.List<String> paths) {
        String now = c.getString(path);
        if (now != null && now.contains(from)) {
            c.set(path, now.replace(from, to));
            paths.add(path);
        }
    }

    /** Cambia un pedazo de texto en una lista de textos del config, solo donde sigue el texto viejo. */
    private static void replaceText(FileConfiguration c, String path, String from, String to, java.util.List<String> paths) {
        if (!c.isList(path)) {
            return;
        }
        List<String> list = new java.util.ArrayList<>(c.getStringList(path));
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).contains(from)) {
                list.set(i, list.get(i).replace(from, to));
                changed = true;
            }
        }
        if (changed) {
            c.set(path, list);
            paths.add(path);
        }
    }

    /**
     * Economía v2 (mina sin diamantes, precios ordenados). Un config.yml anterior conserva la mina y los precios
     * viejos, así que una sola vez se cambian esas secciones por las de fábrica, con copia config.yml.bak-economia-v2.
     */
    /**
     * Economía v40 (Moises, 2026-12-12): el dinero cuesta trabajo. Menos dinero regalado (diario, misiones, logros,
     * tutorial, votos, fuente, cajas, interés) y precios más altos (Mercado a 5 veces lo que paga, viajes, herramientas,
     * mejoras, accesorios, reparación, taberna, mazmorras, lotería, fundar clan o ciudad). Se copian los valores de
     * fábrica de estas claves (antes se guarda config.yml.bak-economia-v40). Esquema en docs/survival/economia.md.
     */
    private static final java.util.List<String> ECONOMIA_V40 = java.util.List.of(
            "banco.interes-maximo-dia", "ciudades.coste-fundar", "clanes.coste-fundar", "talentos.costo-reinicio",
            "profesiones.explorador.pago-cofre-estructura", "logros.primer-mineral.dinero",
            "logros.minero-experto.dinero", "logros.cazador.dinero", "logros.cazador-experto.dinero",
            "logros.misionero.dinero", "logros.constante.dinero", "logros.aprendiz.dinero", "logros.maestro.dinero",
            "logros.granjero.dinero", "logros.vecino.dinero", "logros.hermandad.dinero", "logros.suerte.dinero",
            "logros.rastreador.dinero", "logros.cazador-de-leyendas.dinero", "logros.primera-pagina.dinero",
            "logros.cronista.dinero", "logros.con-titulo.dinero", "contratos.comision", "mentoria.pago-por-hito",
            "tutorial.pasos", "tutorial.premio-final.dinero", "aldeanos-plaza.lista.capitan.opciones",
            "aldeanos-plaza.lista.tabernero.opciones", "aldeanos-plaza.lista.guia.opciones", "menu-comerciante.texto",
            "taberna.bebidas.cafe.precio", "taberna.bebidas.jugo.precio", "taberna.bebidas.te.precio",
            "taberna.bebidas.sidra.precio", "taberna.bebidas.hidromiel.precio", "taberna.bebidas.licor.precio",
            "fuente.premios", "mercado.tramos", "mercado.tope-diario", "costos-viaje.spawn", "costos-viaje.mina",
            "costos-viaje.recursos", "costos-viaje.ciudad", "costos-viaje.home", "costos-viaje.tpa",
            "costos-viaje.warp", "mazmorras.lista.raices.coste", "mazmorras.lista.pantano.coste",
            "mazmorras.lista.fortaleza.coste", "mazmorras.lista.ciudad-antigua.coste", "economia.saldo-inicial",
            "diario.recompensas.1.dinero", "diario.recompensas.2.dinero", "diario.recompensas.3.dinero",
            "diario.recompensas.4.dinero", "diario.recompensas.5.dinero", "diario.recompensas.6.dinero",
            "diario.recompensas.7.dinero", "misiones.bonus-todas", "misiones.semanal.recompensa",
            "misiones.lista.picar-carbon.recompensa", "misiones.lista.picar-hierro.recompensa",
            "misiones.lista.picar-oro.recompensa", "misiones.lista.picar-redstone.recompensa",
            "misiones.lista.picar-diamante.recompensa", "misiones.lista.picar-piedra.recompensa",
            "misiones.lista.talar.recompensa", "misiones.lista.cazar-zombis.recompensa",
            "misiones.lista.cazar-esqueletos.recompensa", "misiones.lista.cazar-creepers.recompensa",
            "misiones.lista.cazar-aranas.recompensa", "misiones.lista.cazar-monstruos.recompensa",
            "misiones.lista.cosechar-trigo.recompensa", "misiones.lista.cosechar-zanahorias.recompensa",
            "misiones.lista.cosechar-papas.recompensa", "misiones.lista.pescar.recompensa",
            "misiones.lista.vender.recompensa", "misiones.vocacion.minero.hierro.recompensa",
            "misiones.vocacion.minero.cobre.recompensa", "misiones.vocacion.minero.lapis.recompensa",
            "misiones.vocacion.lenador.roble.recompensa", "misiones.vocacion.lenador.oscuro.recompensa",
            "misiones.vocacion.lenador.cerezo.recompensa", "misiones.vocacion.granjero.trigo.recompensa",
            "misiones.vocacion.granjero.betabel.recompensa", "misiones.vocacion.granjero.verrugas.recompensa",
            "misiones.vocacion.pescador.pescar.recompensa", "misiones.vocacion.pescador.salmon.recompensa",
            "misiones.vocacion.pescador.bacalao.recompensa", "misiones.vocacion.cazador.monstruos.recompensa",
            "misiones.vocacion.cazador.enderman.recompensa", "misiones.vocacion.cazador.brujas.recompensa",
            "misiones.vocacion.explorador.grava.recompensa", "misiones.vocacion.explorador.arcilla.recompensa",
            "misiones.vocacion.explorador.lodo.recompensa", "misiones.vocacion.artesano.vender.recompensa",
            "misiones.vocacion.artesano.piedra.recompensa", "cajas.comun.premios", "cajas.rara.premios",
            "subastas.comision", "shop.items.coal.buy", "shop.items.raw_copper.buy", "shop.items.copper_ingot.buy",
            "shop.items.raw_iron.buy", "shop.items.iron_ingot.buy", "shop.items.raw_gold.buy",
            "shop.items.gold_ingot.buy", "shop.items.redstone.buy", "shop.items.lapis_lazuli.buy",
            "shop.items.quartz.buy", "shop.items.amethyst_shard.buy", "shop.items.diamond.buy",
            "shop.items.emerald.buy", "shop.items.netherite_scrap.buy", "shop.items.wheat.buy",
            "shop.items.carrot.buy", "shop.items.potato.buy", "shop.items.pumpkin.buy", "shop.items.melon_slice.buy",
            "shop.items.sugar_cane.buy", "shop.items.cod.buy", "shop.items.salmon.buy", "shop.items.bone.buy",
            "shop.items.string.buy", "shop.items.gunpowder.buy", "shop.items.ender_pearl.buy",
            "shop.items.obsidian.buy", "shop.items.torch.buy", "reparacion.costo-base.nivel-1",
            "reparacion.costo-base.nivel-2", "reparacion.costo-base.nivel-3", "reparacion.costo-por-1000-desgaste",
            "reparacion.costo-maximo", "mejoras.martillo.nivel-2.dinero", "mejoras.martillo.nivel-3.dinero",
            "mejoras.pala.nivel-2.dinero", "mejoras.pala.nivel-3.dinero", "mejoras.hacha.nivel-2.dinero",
            "mejoras.hacha.nivel-3.dinero", "mejoras.azada.nivel-2.dinero", "mejoras.azada.nivel-3.dinero",
            "mejoras.varita.dinero", "accesorios.lista.amuleto-minero.dinero", "accesorios.lista.pluma-viento.dinero",
            "accesorios.lista.ojo-noche.dinero", "accesorios.lista.concha-mar.dinero",
            "accesorios.lista.corazon-raiz.dinero", "accesorios.lista.trebol.dinero", "herramientas.martillo.precio",
            "herramientas.pala.precio", "herramientas.hacha.precio", "herramientas.azada.precio",
            "herramientas.varita.precio", "loteria.precio-boleto", "votos.dinero", "votos.racha.7", "votos.racha.30");

    private void migrateEconomy() {
        FileConfiguration c = getConfig();
        int target = 47;
        int current = c.isSet("version-economia") ? c.getInt("version-economia") : 1;
        if (current >= target) {
            return;
        }
        org.bukkit.configuration.Configuration d = c.getDefaults();
        if (d == null) {
            return;
        }
        java.io.File file = new java.io.File(getDataFolder(), "config.yml");
        try {
            java.nio.file.Files.copy(file.toPath(), new java.io.File(getDataFolder(), "config.yml.bak-economia-v" + target).toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            getLogger().warning("No se pudo copiar config.yml antes de ordenar la economía; no se cambia nada: " + e.getMessage());
            return;
        }
        java.util.List<String> paths = new java.util.ArrayList<>();
        if (current < 2) {
            paths.addAll(java.util.List.of("mine.reset-minutes", "mine.reset-when-mined", "mine.ores", "shop.items",
                    "diario.recompensas", "mob-rewards.max-per-hour"));
        }
        if (current < 3) {
            paths.addAll(java.util.List.of("menu.botones", "jefes", "mazmorras.lista"));   // premios con esencias y botones nuevos
        }
        if (current < 4) {
            // aldeanos repartidos por el pueblo con menú, descripciones nuevas y la taberna en solo-spawn
            paths.addAll(java.util.List.of("aldeanos-plaza", "menu.botones", "esencias.tipos", "solo-spawn.comandos"));
            for (String t : java.util.List.of("martillo", "pala", "hacha", "azada", "varita")) {
                paths.add("herramientas." + t + ".descripcion");
            }
            for (String a : java.util.List.of("amuleto-minero", "pluma-viento", "ojo-noche", "concha-mar", "corazon-raiz", "trebol")) {
                paths.add("accesorios.lista." + a + ".descripcion");
            }
        }
        if (current < 5) {
            paths.addAll(java.util.List.of("aldeanos-plaza.lista.guia.opciones"));   // opción "Cómo empezar" (/pueblo)
        }
        if (current < 6) {
            // T1.1: Botanic Economy y cobro de /home, /tpa y /warp (antes los cobraba EssentialsX)
            paths.addAll(java.util.List.of("economia.saldo-inicial", "economia.pago-minimo", "economia.importar-essentials",
                    "economia.espera-arranque-segundos", "economia.guardar-cada-ticks", "rendimiento.lote_ledger_max",
                    "costos-viaje.home", "costos-viaje.tpa", "costos-viaje.warp"));
        }
        if (current < 7) {
            // T1.4: pago por monstruos con daño mínimo, anti-granja y topes por hora y por día
            paths.addAll(java.util.List.of("mob-rewards.tope-por-hora", "mob-rewards.tope-diario", "mob-rewards.dano-jugador-minimo",
                    "mob-rewards.excluir-generadores", "mob-rewards.excluir-mazmorras", "mob-rewards.anti-granja"));
        }
        if (current < 8) {
            // T1.5: interés del banco con condiciones, misión semanal y fuente con probabilidades y tiempo mínimo
            paths.addAll(java.util.List.of("banco.interes-diario", "banco.interes-maximo-dia", "banco.tiempo-activo-minimo-minutos",
                    "misiones.semanal", "fuente.premios", "fuente.tiempo-activo-total-minimo-horas"));
        }
        if (current < 9) {
            // T2.4: esencias virtuales, Polvo Estelar (vuelve a la fuente) y tope semanal de estrellas
            paths.addAll(java.util.List.of("esencias.tipos.polvo", "esencias.estrellas-por-semana", "esencias.polvo-por-estrella",
                    "esencias.multiplicador-maximo", "fuente.premios"));
        }
        if (current < 10) {
            // T2.5: sin Mending en el nivel III, lista negra del área, reparación pagada y /reparar solo en el pueblo
            paths.addAll(java.util.List.of("mejoras.martillo.nivel-3", "mejoras.pala.nivel-3", "mejoras.hacha.nivel-3",
                    "mejoras.azada.nivel-3", "herramientas.bloques-prohibidos-area", "reparacion", "solo-spawn.comandos"));
        }
        for (String path : paths) {
            if (d.get(path) != null) {
                c.set(path, plain(d.get(path)));
            }
        }
        if (current < 11) {
            accessorySlotsConfig(c);
            paths.add("solo-spawn.comandos (accesorios → accesorios fabricar)");
            paths.add("aldeanos-plaza.lista.joyero.opciones");
            paths.add("profesiones");
        }
        if (current < 12) {
            // T2.7: logros nuevos del bestiario, la bitácora y los títulos (solo los que falten)
            for (String k : java.util.List.of("rastreador", "cazador-de-leyendas", "primera-pagina", "cronista", "con-titulo")) {
                if (!c.isSet("logros." + k) && d.get("logros." + k) != null) {
                    c.set("logros." + k, plain(d.get("logros." + k)));
                    paths.add("logros." + k);
                }
            }
        }
        if (current < 13) {
            // T2.8: botón "Tutorial Brote" en el Guía de viajes (como en la v6, se copian sus opciones de fábrica)
            if (d.get("aldeanos-plaza.lista.guia.opciones") != null) {
                c.set("aldeanos-plaza.lista.guia.opciones", plain(d.get("aldeanos-plaza.lista.guia.opciones")));
                paths.add("aldeanos-plaza.lista.guia.opciones");
            }
        }
        if (current < 14) {
            // T3.1: claves nuevas dentro de "ciudades" (la sección ya existe, así que no se añaden solas)
            for (String k : java.util.List.of("ciudades.zona-reservada", "ciudades.niveles")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 15) {
            // T4.5: los cuatro Jefes del Mundo y las claves nuevas de jefe-mundo (la sección ya existe)
            for (String k : java.util.List.of("jefes.guardian-espinas", "jefes.reina-colmena", "jefes.titan-musgo", "jefes.ahogado-abisal",
                    "jefe-mundo.anuncio-previo-minutos", "jefe-mundo.vida-por-jugador", "jefe-mundo.contribucion-minima",
                    "jefe-mundo.recompensas", "jefe-mundo.nombres-escalon")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
            // la rotación nueva solo si el dueño no cambió la lista de antes
            if (c.getStringList("jefe-mundo.jefes").equals(java.util.List.of("devastador", "rey-esqueleto"))) {
                c.set("jefe-mundo.jefes", d.getStringList("jefe-mundo.jefes"));
                paths.add("jefe-mundo.jefes");
            }
        }
        if (current < 16) {
            // T3.2: Piedra de Fundación (sección nueva dentro de "ciudades")
            for (String k : java.util.List.of("ciudades.fundacion")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 17) {
            // T3.3: zona central y alcalde inactivo
            for (String k : java.util.List.of("ciudades.radio-zona-central", "ciudades.alcalde-inactivo-dias")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 18) {
            // T3.4: parcelas (precios mínimos, quema, impuesto, morosidad) y máximo de parcelas por nivel
            for (String k : java.util.List.of("ciudades.parcelas", "ciudades.niveles.1.max-parcelas", "ciudades.niveles.2.max-parcelas",
                    "ciudades.niveles.3.max-parcelas", "ciudades.niveles.4.max-parcelas")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 19) {
            // T3.5: niveles (costo, estrellas, ciudadanos, mantenimiento, beneficios), mantenimiento y edificios
            java.util.List<String> keys = new java.util.ArrayList<>(java.util.List.of("ciudades.mantenimiento", "ciudades.edificios"));
            for (int n = 1; n <= 4; n++) {
                for (String sub : java.util.List.of("costo", "estrellas", "ciudadanos-minimos", "mantenimiento", "beneficios")) {
                    keys.add("ciudades.niveles." + n + "." + sub);
                }
            }
            for (String k : keys) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 20) {
            // T3.6: prestigio semanal
            for (String k : java.util.List.of("ciudades.prestigio")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 21) {
            // T4.3: instancias, puzle y espera entre partidas de las mazmorras
            java.util.List<String> keys = new java.util.ArrayList<>(java.util.List.of("mazmorras.instancias", "mazmorras.puzle"));
            for (String id : java.util.List.of("raices", "pantano", "fortaleza")) {
                keys.add("mazmorras.lista." + id + ".espera-minutos");
            }
            for (String k : keys) {
                if (!c.isSet(k) && d.get(k) != null && (!k.startsWith("mazmorras.lista.") || c.isSet(k.substring(0, k.lastIndexOf('.'))))) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 22) {
            // T4.4: Pesadilla I–V (la sección entera es nueva) y el registro de cada mazmorra de fábrica
            java.util.List<String> keys = new java.util.ArrayList<>(java.util.List.of("mazmorras.pesadilla"));
            for (String id : java.util.List.of("raices", "pantano", "fortaleza")) {
                keys.add("mazmorras.lista." + id + ".registro");
            }
            for (String k : keys) {
                if (!c.isSet(k) && d.get(k) != null && (!k.startsWith("mazmorras.lista.") || c.isSet(k.substring(0, k.lastIndexOf('.'))))) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 23) {
            // T5.3: eventos nuevos (invasión, tesoro, Grietas, pesca, mercado) y sus ajustes; no toca los que ya había
            for (String k : java.util.List.of("eventos.lista.mercado-nocturno", "eventos.lista.invasion-pantano", "eventos.lista.carrera-del-tesoro",
                    "eventos.lista.noche-de-grietas", "eventos.lista.torneo-de-pesca", "eventos.torneo-pesca", "eventos.tesoro", "eventos.invasion")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 24 && !c.isSet("naciones.nuevas") && d.get("naciones.nuevas") != null) {
            c.set("naciones.nuevas", plain(d.get("naciones.nuevas")));   // T5.4: naciones de las ciudades nuevas
            paths.add("naciones.nuevas");
        }
        if (current < 25 && c.isSet("naciones.nuevas") && !c.isSet("naciones.nuevas.asedio") && d.get("naciones.nuevas.asedio") != null) {
            c.set("naciones.nuevas.asedio", plain(d.get("naciones.nuevas.asedio")));   // T5.5
            paths.add("naciones.nuevas.asedio");
        }
        if (current < 26 && !c.isSet("temporada.pase") && d.get("temporada.pase") != null) {
            c.set("temporada.pase", plain(d.get("temporada.pase")));   // T5.6: Pase de temporada
            paths.add("temporada.pase");
        }
        if (current < 27) {   // T5.8: jefes remezclados y la Ciudad Antigua
            for (String k : List.of("jefes.wither-raices", "jefes.guardian-profundo", "mazmorras.lista.ciudad-antigua")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 28) {   // T7.1: fases de los Jefes del Mundo
            for (String id : List.of("guardian-espinas", "reina-colmena", "titan-musgo", "ahogado-abisal")) {
                String k = "jefes." + id + ".fases";
                if (c.isConfigurationSection("jefes." + id) && !c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 29) {   // T7.2: lluvia de estrellas del Observatorio (los viernes, si el día no tenía evento)
            for (String k : List.of("eventos.lista.lluvia-de-estrellas", "eventos.lluvia-estrellas")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
            if (c.getString("calendario.dias.viernes.evento", "").isEmpty() && c.isConfigurationSection("calendario.dias.viernes")) {
                c.set("calendario.dias.viernes.evento", "lluvia-de-estrellas");
                c.set("calendario.dias.viernes.aviso", d.getString("calendario.dias.viernes.aviso"));
                paths.add("calendario.dias.viernes");
            }
        }
        if (current < 30) {   // T7.3: duelos clasificatorios del Coliseo (y el uso de /duelo que los menciona)
            if (!c.isSet("duelos.clasificatorio") && d.get("duelos.clasificatorio") != null) {
                c.set("duelos.clasificatorio", plain(d.get("duelos.clasificatorio")));
                paths.add("duelos.clasificatorio");
            }
            String oldUsage = "<gray>Uso: <yellow>/duelo <jugador> <apuesta></yellow> (de <min> a <max>) · <yellow>/duelo aceptar</yellow> · <yellow>/duelo rechazar</yellow>";
            if (oldUsage.equals(c.getString("messages.duel-usage"))) {
                c.set("messages.duel-usage", d.getString("messages.duel-usage"));
                paths.add("messages.duel-usage");
            }
        }
        if (current < 31) {   // títulos en el chat (/titulo); el aviso de título nuevo ahora apunta a /titulo
            if (!c.isSet("titulos-chat") && d.get("titulos-chat") != null) {
                c.set("titulos-chat", plain(d.get("titulos-chat")));
                paths.add("titulos-chat");
            }
            if ("<gold>★ Nuevo título:</gold> <white><title></white> <gray>(míralo en /logros)".equals(c.getString("messages.title-earned"))) {
                c.set("messages.title-earned", d.getString("messages.title-earned"));
                paths.add("messages.title-earned");
            }
        }
        if (current < 32) {   // raid de temporada (Corazón de la Marchitez): sus jefes, la corona cosmética y la XP del Pase
            for (String k : List.of("raid-temporada", "jefes.raid-raiz-este", "jefes.raid-raiz-oeste", "jefes.raid-corona",
                    "jefes.raid-corazon", "cosmeticos.lista.corona-marchita", "temporada.pase.fuentes-xp.raid")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 33) {   // martillo de 3 de ancho y 2 de alto, Fortuna solo en el bloque picado; textos que decían 3x3
            for (String k : List.of("herramientas.martillo.ancho", "herramientas.martillo.alto", "herramientas.martillo.fortuna-en-area")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, d.get(k));
                    paths.add(k);
                }
            }
            replaceText(c, "herramientas.martillo.descripcion", "<white>3x3</white>", "<white>3 de ancho y 2 de alto</white>", paths);
            replaceText(c, "aldeanos-plaza.lista.herrero.texto", "Martillo: pica 3x3", "Martillo: pica 3 de ancho y 2 de alto", paths);
            replaceText(c, "guia-libro.paginas", "martillo 3x3", "martillo de 3x2", paths);
            List<Map<?, ?>> buttons = c.getMapList("menu.botones");
            boolean changed = false;
            List<Map<String, Object>> out = new java.util.ArrayList<>();
            for (Map<?, ?> m : buttons) {
                Map<String, Object> copy = new java.util.LinkedHashMap<>();
                m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                if (copy.get("descripcion") instanceof String t && t.contains("Martillo 3x3")) {
                    copy.put("descripcion", t.replace("Martillo 3x3", "Martillo 3x2"));
                    changed = true;
                }
                out.add(copy);
            }
            if (changed) {
                c.set("menu.botones", out);
                paths.add("menu.botones");
            }
        }
        if (current < 34) {   // Reliquias y Runas
            if (!c.isSet("reliquias") && d.get("reliquias") != null) {
                c.set("reliquias", plain(d.get("reliquias")));
                paths.add("reliquias");
            }
        }
        if (current < 35) {   // bienvenida de regreso y XP del Pase multiplicada al final de la temporada
            for (String k : List.of("regreso", "temporada.pase.xp-final-ultimos-dias", "temporada.pase.xp-final-multiplicador")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 36) {   // misiones de vocación
            for (String k : List.of("misiones.vocacion-activado", "misiones.vocacion-polvo", "misiones.vocacion",
                    "temporada.pase.fuentes-xp.mision-vocacion")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
        }
        if (current < 37) {   // Kit de Anfitrión
            if (!c.isSet("anfitrion") && d.get("anfitrion") != null) {
                c.set("anfitrion", plain(d.get("anfitrion")));
                paths.add("anfitrion");
            }
        }
        if (current < 38) {   // modo staff
            if (!c.isSet("modo-staff") && d.get("modo-staff") != null) {
                c.set("modo-staff", plain(d.get("modo-staff")));
                paths.add("modo-staff");
            }
        }
        if (current < 39) {   // misma estética que el resto de la network: prefijo [❀ Botanic] y bienvenida corta
            replaceString(c, "messages.prefix", "<dark_gray>[<color:#4A8B5C>❀</color> <color:#7EB8D4>Survival</color>]</dark_gray> ",
                    "<dark_gray>[<color:#4A8B5C>❀</color> <color:#7EB8D4>Botanic</color>]</dark_gray> ", paths);
            replaceString(c, "messages.welcome-back", "<gray>¡Hola de nuevo, <green><player></green>!",
                    "<gray>¡Hola de nuevo, <green><player></green>! <dark_gray>·</dark_gray> <click:run_command:/menu><yellow><u>/menu</u></yellow></click> <gray>abre todo.", paths);
            replaceString(c, "messages.welcome-first", "Usa <yellow>/sethome</yellow> para guardar tu casa, una <gold>pala de oro</gold> para proteger tu terreno y <yellow>/survival</yellow> para ver todos los comandos.",
                    "Usa <yellow>/sethome</yellow> para guardar tu casa, una <gold>pala de oro</gold> para proteger tu terreno y <yellow>/menu</yellow> para ver todo.", paths);
            if (!c.isSet("entrada") && d.get("entrada") != null) {
                c.set("entrada", plain(d.get("entrada")));
                paths.add("entrada");
            }
        }
        if (current < 40) {   // economía v40: el dinero cuesta trabajo
            int n = 0;
            for (String k : ECONOMIA_V40) {
                if (d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    n++;
                }
            }
            paths.add("economía v40 (" + n + " valores: precios más altos y menos dinero regalado)");
        }
        if (current < 41) {   // herramientas más caras (Moises: "las herramientas son muy baratas")
            int n = 0;
            for (String t : List.of("martillo", "pala", "hacha", "azada", "varita")) {
                for (String k : List.of("herramientas." + t + ".precio", "mejoras." + t + ".nivel-2.dinero",
                        "mejoras." + t + ".nivel-3.dinero", "mejoras." + t + ".dinero")) {
                    if (c.isSet(k) && d.get(k) != null) {
                        c.set(k, plain(d.get(k)));
                        n++;
                    }
                }
            }
            paths.add("economía v41 (" + n + " precios de herramientas y mejoras)");
        }
        if (current < 42) {   // luz dinámica (antorchas en la mano)
            if (!c.isSet("luz-dinamica") && d.get("luz-dinamica") != null) {
                c.set("luz-dinamica", plain(d.get("luz-dinamica")));
                paths.add("luz-dinamica");
            }
        }
        if (current < 43 && "martillo".equals(c.getString("tutorial.premio-final.herramienta"))) {   // el tutorial ya no regala el martillo
            c.set("tutorial.premio-final.herramienta", "azada");
            paths.add("tutorial.premio-final.herramienta (martillo -> azada)");
        }
        if (current < 44 && !c.isSet("anti-xray.alertas") && d.get("anti-xray.alertas") != null) {   // aviso de xray al staff
            c.set("anti-xray.alertas", plain(d.get("anti-xray.alertas")));
            paths.add("anti-xray.alertas");
        }
        if (current < 44) {   // mazmorras más difíciles, nota final y botín (T8.8); no pisa lo que ya se cambió a mano
            for (String k : List.of("mazmorras.dificultad", "mazmorras.notas", "messages.dungeon-grade")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
            for (String id : List.of("raices", "pantano", "fortaleza")) {
                String base = "mazmorras.lista." + id;
                if (c.isConfigurationSection(base) && !c.isSet(base + ".botin") && d.get(base + ".botin") != null) {
                    for (String k : List.of("monstruos", "dificultad", "botin")) {
                        if (d.get(base + "." + k) != null) {
                            c.set(base + "." + k, plain(d.get(base + "." + k)));
                        }
                    }
                    paths.add(base + " (monstruos, dificultad y botín)");
                }
            }
        }
        if (current < 44 && c.isConfigurationSection("aldeanos-plaza.lista")) {   // modelos 3D de los vendedores (BetterModel)
            int n = 0;
            for (String id : c.getConfigurationSection("aldeanos-plaza.lista").getKeys(false)) {
                String base = "aldeanos-plaza.lista." + id;
                if (c.isSet(base + ".profesion") && !c.isSet(base + ".modelo")) {
                    c.set(base + ".modelo", "vendedor-" + id);
                    n++;
                }
            }
            paths.add("aldeanos-plaza (" + n + " modelos de vendedor)");
        }
        if (current < 45 && !c.isSet("menu-comerciante.modelo")) {   // modelo 3D del Comerciante del Mercado
            c.set("menu-comerciante.modelo", "vendedor-comerciante");
            paths.add("menu-comerciante.modelo");
        }
        if (current < 46) {   // carteles de la Taberna y del Guía más arriba: el vendedor ya lleva su nombre encima
            for (String id : java.util.List.of("taberna", "guia")) {
                java.util.List<Double> pos = c.getDoubleList("carteles-pueblo." + id + ".pos");
                if (pos.size() == 3 && Math.abs(pos.get(1) - 4.4) < 0.01) {
                    c.set("carteles-pueblo." + id + ".pos", java.util.List.of(pos.get(0), 5.6, pos.get(2)));
                    paths.add("carteles-pueblo." + id + ".pos");
                }
            }
        }
        if (current < 47) {   // sonidos propios de los NPC, guardias con modelo que patrullan, tumbas
            for (String k : java.util.List.of("aldeanos-plaza.sonidos", "menu-comerciante.sonido", "tumbas")) {
                if (!c.isSet(k) && d.get(k) != null) {
                    c.set(k, plain(d.get(k)));
                    paths.add(k);
                }
            }
            if (c.isConfigurationSection("aldeanos-plaza.lista") && d.isConfigurationSection("aldeanos-plaza.lista")) {
                int n = 0;
                for (String id : c.getConfigurationSection("aldeanos-plaza.lista").getKeys(false)) {
                    for (String k : java.util.List.of("sonido", "modelo", "patrulla")) {
                        String path = "aldeanos-plaza.lista." + id + "." + k;
                        if (!c.isSet(path) && d.isSet(path)) {
                            c.set(path, d.get(path));
                            n++;
                        }
                    }
                }
                paths.add("aldeanos-plaza.lista (" + n + " sonidos, modelos y patrullas)");
            }
        }
        c.set("version-economia", target);
        saveConfig();
        reloadConfig();
        getLogger().info("Economía v" + target + " aplicada: " + paths + " (copia en config.yml.bak-economia-v" + target + ").");
    }

    /**
     * T2.6: /accesorios abre las ranuras en cualquier sitio; solo fabricar sigue en el spawn. Se cambia solo esa entrada
     * y el botón del Joyero, sin tocar el resto de lo que el dueño haya editado. Añade las claves nuevas de profesiones.
     */
    private void accessorySlotsConfig(FileConfiguration c) {
        java.util.List<String> spawnOnly = new java.util.ArrayList<>(c.getStringList("solo-spawn.comandos"));
        int i = spawnOnly.indexOf("accesorios");
        if (i >= 0) {
            spawnOnly.set(i, "accesorios fabricar");
            c.set("solo-spawn.comandos", spawnOnly);
        }
        if (c.isList("aldeanos-plaza.lista.joyero.opciones")) {
            java.util.List<Map<String, Object>> opts = new java.util.ArrayList<>();
            boolean hasSlots = false;
            for (Map<?, ?> m : c.getMapList("aldeanos-plaza.lista.joyero.opciones")) {
                Map<String, Object> copy = new java.util.LinkedHashMap<>();
                m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                if ("accesorios".equals(copy.get("comando")) && String.valueOf(copy.get("nombre")).contains("Fabricar")) {
                    copy.put("comando", "accesorios fabricar");
                } else if ("accesorios".equals(copy.get("comando"))) {
                    hasSlots = true;
                }
                opts.add(copy);
            }
            org.bukkit.configuration.Configuration d = c.getDefaults();
            if (!hasSlots && d != null) {
                for (Map<?, ?> m : d.getMapList("aldeanos-plaza.lista.joyero.opciones")) {
                    if ("accesorios".equals(m.get("comando"))) {
                        Map<String, Object> copy = new java.util.LinkedHashMap<>();
                        m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                        opts.add(copy);
                    }
                }
            }
            c.set("aldeanos-plaza.lista.joyero.opciones", opts);
            java.util.List<String> text = new java.util.ArrayList<>(c.getStringList("aldeanos-plaza.lista.joyero.texto"));
            int t = text.indexOf("Funcionan desde tu inventario (hasta 3 a la vez).");
            if (t >= 0) {
                text.set(t, "Se ponen en tus 3 ranuras con /accesorios.");
                c.set("aldeanos-plaza.lista.joyero.texto", text);
            }
        }
        for (String k : java.util.List.of("descuento-artesano", "explorador.pago-cofre-estructura", "explorador.bonus-dano-jefes")) {
            if (!c.isSet("profesiones." + k) && c.getDefaults() != null && c.getDefaults().get("profesiones." + k) != null) {
                c.set("profesiones." + k, plain(c.getDefaults().get("profesiones." + k)));
            }
        }
    }

    /** Copia una sección como mapas normales (para no enlazar la config del jugador con la de fábrica). */
    private static Object plain(Object v) {
        if (v instanceof org.bukkit.configuration.ConfigurationSection s) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            for (String k : s.getKeys(false)) {
                m.put(k, plain(s.get(k)));
            }
            return m;
        }
        return v;
    }

    /** Partes que /ns reload <modulo> recarga por separado (T0.3). */
    private void registerModules() {
        modules = new ModuleRegistry(getLogger());
        modules.register(Module.of("economia", () -> {
            shop.load();
            market.load();
        }));
        dynamicLights = new DynamicLights(this);   // antorchas y linternas en la mano iluminan
        getServer().getPluginManager().registerEvents(dynamicLights, this);
        dynamicLights.enable();
        modules.register(dynamicLights);
        XrayWatch xray = new XrayWatch(this);   // aviso al staff de minado tipo xray
        getServer().getPluginManager().registerEvents(xray, this);
        xray.enable();
        modules.register(xray);
        modules.register(Module.of("diversion", fun::load));
        modules.register(Module.of("eventos", events::load));
        modules.register(Module.of("cajas", crates::load));
        modules.register(Module.of("pueblo", () -> {
            loadPlaced();
            if (placed != null) {
                mine.start();
                village.refreshBoard(placed);
            }
        }));
        modules.register(Module.of("borde", this::applyWorldBorder));
        modules.register(Module.of("antialt", antiAlt::load));
        modules.register(Module.of("monstruos", mobRewards::load));
        modules.register(Module.of("combate", combat::load));
        modules.register(Module.of("habilidades", progress::loadCurve));
        modules.register(Module.of("modelos", models::load));   // T4.1
        modules.register(Module.of("ciudades", () -> {
            cityLands.reload();
            cityFoundation.reloadCores();
        }));
        modules.register(Module.of("pack", pack::load));   // T4.7: ns reload pack
        modules.register(Module.of("koth", () -> { }));   // T4.6: lee koth.* en cada paso; ns reload koth solo relee el config
        modules.register(Module.of("proyectos", villageProjects::start));   // T5.1
        modules.register(Module.of("gremios", guilds::start));   // T5.2
        modules.register(Module.of("calendario", calendar::start));   // T5.3
        modules.register(Module.of("naciones", nations::start));   // T5.4
        modules.register(Module.of("asedio", sieges::start));   // T5.5
        modules.register(Module.of("pase", pass::start));   // T5.6
        modules.register(Module.of("gaceta", () -> {   // T5.7
            gazette.start();
            blueMap.start();
        }));
        modules.register(Module.of("desafio", remix::start));   // T5.8
        modules.register(Module.of("raid", raid::start));
        modules.register(Module.of("anfitrion", hosts::start));
        modules.register(Module.of("staff", staffMode::start));
        modules.register(Module.of("boosters", boosters::start));   // T6.2
        modules.register(Module.of("cosmeticos", cosmetics::start));   // T6.2
        modules.register(Module.of("tienda", store::start));   // T6.1
        modules.register(Module.of("esquemas", dungeons::reloadSchematics));   // T4.3: esquemas de mazmorras   // T3.1: relee el índice
    }

    ToolForge forge() {
        return forge;
    }

    EssenceWallet essences() {
        return essences;
    }

    GpBridge gp() {
        return gp;
    }

    Rifts rifts() {
        return rifts;
    }

    Models models() {
        return models;
    }

    Contracts contracts() {
        return contracts;
    }

    Social social() {
        return social;
    }

    CityPrestige cityPrestige() {
        return cityPrestige;
    }

    CityUpkeep cityUpkeep() {
        return cityUpkeep;
    }

    CityPlots cityPlots() {
        return cityPlots;
    }

    CityGov cityGov() {
        return cityGov;
    }

    CityFoundation cityFoundation() {
        return cityFoundation;
    }

    CityLands cityLands() {
        return cityLands;
    }

    Tutorial tutorial() {
        return tutorial;
    }

    Titles titles() {
        return titles;
    }

    Bestiary bestiary() {
        return bestiary;
    }

    Journal journal() {
        return journal;
    }

    AccessorySlots accessorySlots() {
        return accessorySlots;
    }

    Talents talents() {
        return talents;
    }

    PlacedBlocks placedBlocks() {
        return placedBlocks;
    }

    Duels duels() {
        return duels;
    }

    CombatTag combat() {
        return combat;
    }

    Inflation inflation() {
        return inflation;
    }

    Mailbox mailbox() {
        return mailbox;
    }

    Votes votes() {
        return votes;
    }

    ModuleRegistry modules() {
        return modules;
    }

    private void reloadConfigFile() {
        reloadConfig();
        addMissingDefaults();
    }

    /** /networksurvival reload: config y todos los módulos. @return los módulos que fallaron */
    List<String> reloadAll() {
        reloadConfigFile();
        return modules.reloadAll();
    }

    /** /networksurvival reload <modulo>: config y solo ese módulo. */
    ModuleRegistry.Result reloadModule(String name) {
        if (!modules.has(name)) {
            return ModuleRegistry.Result.UNKNOWN;
        }
        reloadConfigFile();
        return modules.reload(name);
    }

    // ------------------------------------------------------------------ Mensajes

    /** Mensaje sin prefijo (barra de acción). */
    Component text(String key) {
        String text = getConfig().getString("messages." + key);
        return MM.deserialize(text == null ? "" : text);
    }

    /** Mensaje sin prefijo con valores (&lt;nombre&gt; → valor, como texto). */
    Component text(String key, String... pairs) {
        String text = getConfig().getString("messages." + key);
        TagResolver.Builder b = TagResolver.builder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.resolver(Placeholder.unparsed(pairs[i], pairs[i + 1]));
        }
        return MM.deserialize(text == null ? "" : text, b.build());
    }

    Graves graves() {
        return graves;
    }

    void send(CommandSender to, String key, String... pairs) {
        // sin valor por defecto: así un config.yml antiguo usa los mensajes nuevos que trae el plugin
        String text = getConfig().getString("messages." + key);
        if (text == null || text.isEmpty()) {
            return;
        }
        TagResolver.Builder b = TagResolver.builder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.resolver(Placeholder.unparsed(pairs[i], pairs[i + 1]));
        }
        to.sendMessage(MM.deserialize(getConfig().getString("messages.prefix", "") + text, b.build()));
    }
}

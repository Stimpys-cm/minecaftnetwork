-- V1__base.sql: tablas base de Botanic Survival, copiadas de docs/schema.sql (T0.4).
-- Migración inmutable: un cambio = un archivo nuevo V<n>__descripcion.sql.
-- Se aplica en la base de datos que ya usa el Survival (database.json), junto a las tablas botanic_* y mcn_*,
-- por eso aquí no hay CREATE DATABASE ni USE.

-- =====================================================================
--  BOTANIC SURVIVAL :: NetworkSurvival :: Esquema MariaDB (10.11 LTS+)
--  Motor: InnoDB  |  Charset: utf8mb4  |  Zona horaria del servidor: UTC
--
--  Convenciones:
--   * UUID en BINARY(16) (UUID_TO_BIN / UNHEX(REPLACE(uuid,'-',''))).
--     MariaDB 10.7+ tiene el tipo nativo UUID; BINARY(16) se usa por
--     portabilidad. Si usas 10.7+, puedes cambiar a tipo UUID.
--   * Dinero SIEMPRE en BIGINT (centavos). Nunca DOUBLE/FLOAT.
--     $1,500.25 => 150025
--   * Tiempos en DATETIME(3) UTC o BIGINT epoch-ms en tablas calientes.
--   * Toda mutación de dinero/ítems escribe en un LEDGER append-only.
--   * Escrituras: siempre asíncronas (HikariCP + executor dedicado).
-- =====================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';


-- ---------------------------------------------------------------------
-- 1. JUGADORES Y ANTI-ALT
-- ---------------------------------------------------------------------
CREATE TABLE players (
  uuid              BINARY(16)   NOT NULL,
  name              VARCHAR(32)  NOT NULL,
  platform          ENUM('JAVA','BEDROCK') NOT NULL DEFAULT 'JAVA',
  linked_uuid       BINARY(16)   NULL,               -- Floodgate global linking
  first_join        DATETIME(3)  NOT NULL,
  last_seen         DATETIME(3)  NOT NULL,
  playtime_active_s BIGINT UNSIGNED NOT NULL DEFAULT 0, -- excluye AFK
  profession        ENUM('NINGUNA','MINERO','LENADOR','GRANJERO','PESCADOR','CAZADOR','EXPLORADOR')
                    NOT NULL DEFAULT 'NINGUNA',
  profession_changed_at DATETIME(3) NULL,
  trust_score       SMALLINT     NOT NULL DEFAULT 0,  -- sube con tiempo activo, baja con flags alt
  flags             INT UNSIGNED NOT NULL DEFAULT 0,  -- bitmask: 1=alt_sospechoso, 2=rmt, 4=bloqueo_grifos
  PRIMARY KEY (uuid),
  KEY idx_players_name (name),
  KEY idx_players_last_seen (last_seen)
) ENGINE=InnoDB;

-- Hash de IP (nunca IP en claro): SHA-256(ip + pepper del config)
CREATE TABLE player_ip_hashes (
  uuid        BINARY(16) NOT NULL,
  ip_hash     BINARY(32) NOT NULL,
  first_seen  DATETIME(3) NOT NULL,
  last_seen   DATETIME(3) NOT NULL,
  PRIMARY KEY (uuid, ip_hash),
  KEY idx_iphash (ip_hash)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 2. ECONOMÍA
-- ---------------------------------------------------------------------
-- Balance separado de players => bloqueos de fila mínimos.
CREATE TABLE balances (
  uuid       BINARY(16) NOT NULL,
  wallet     BIGINT     NOT NULL DEFAULT 0,   -- "dinero en mano" (se pierde en Pesadilla)
  bank       BIGINT     NOT NULL DEFAULT 0,
  version    INT UNSIGNED NOT NULL DEFAULT 0, -- bloqueo optimista
  PRIMARY KEY (uuid),
  CONSTRAINT chk_wallet_nonneg CHECK (wallet >= 0),
  CONSTRAINT chk_bank_nonneg   CHECK (bank >= 0)
) ENGINE=InnoDB;

-- Ledger append-only. Cada fila es un movimiento; amount con signo.
-- source = GRIFO (creación), SUMIDERO (destrucción), TRANSFER (P2P / ciudad).
CREATE TABLE economy_ledger (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  ts          DATETIME(3) NOT NULL,
  uuid        BINARY(16)  NULL,                -- NULL si la contraparte es una entidad (ciudad/nación)
  entity_type ENUM('PLAYER','CITY','NATION','SERVER') NOT NULL DEFAULT 'PLAYER',
  entity_id   INT UNSIGNED NULL,
  account     ENUM('WALLET','BANK','TREASURY') NOT NULL,
  amount      BIGINT NOT NULL,
  balance_after BIGINT NOT NULL,
  flow        ENUM('GRIFO','SUMIDERO','TRANSFER') NOT NULL,
  reason      VARCHAR(48) NOT NULL,            -- 'MARKET_SELL','MISSION','CITY_UPKEEP','PLOT_TAX_BURN',...
  ref_id      VARCHAR(64) NULL,                -- id de subasta, parcela, compra Tebex...
  tx_group    BINARY(16)  NULL,                -- agrupa ambas patas de una transferencia
  PRIMARY KEY (id, ts),
  KEY idx_ledger_uuid_ts (uuid, ts),
  KEY idx_ledger_reason_ts (reason, ts),
  KEY idx_ledger_flow_ts (flow, ts)
) ENGINE=InnoDB
PARTITION BY RANGE COLUMNS(ts) (
  PARTITION p2026_12 VALUES LESS THAN ('2027-01-01'),
  PARTITION p2027_01 VALUES LESS THAN ('2027-02-01'),
  PARTITION p2027_02 VALUES LESS THAN ('2027-03-01'),
  PARTITION p2027_03 VALUES LESS THAN ('2027-04-01'),
  PARTITION pmax     VALUES LESS THAN (MAXVALUE)
);
-- Nota: crear la partición del mes siguiente con un job mensual
-- (ALTER TABLE ... REORGANIZE PARTITION pmax INTO (...)).

-- Contadores diarios por jugador (soft-cap, misiones, mobs, granja, fuente...)
-- Una fila por jugador y día UTC. Se resetea sola al cambiar `day`.
CREATE TABLE daily_counters (
  uuid              BINARY(16) NOT NULL,
  day               DATE       NOT NULL,
  market_earned     BIGINT     NOT NULL DEFAULT 0,
  mob_earned        BIGINT     NOT NULL DEFAULT 0,
  mission_earned    BIGINT     NOT NULL DEFAULT 0,
  farm_harvests     SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  well_used         TINYINT(1) NOT NULL DEFAULT 0,
  missions_done     TINYINT UNSIGNED NOT NULL DEFAULT 0,
  active_seconds    INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid, day)
) ENGINE=InnoDB;

-- Precios dinámicos del Comerciante: estado agregado por ítem.
CREATE TABLE market_items (
  item_key          VARCHAR(48) NOT NULL,      -- 'WHEAT', 'IRON_INGOT'...
  base_sell         BIGINT NOT NULL,           -- lo que paga el NPC (centavos)
  base_buy          BIGINT NOT NULL,           -- lo que cobra el NPC
  daily_quota       INT UNSIGNED NOT NULL,     -- unidades/día antes de saturar
  sold_rolling      DOUBLE NOT NULL DEFAULT 0, -- volumen con decaimiento exponencial
  current_mult      DECIMAL(5,4) NOT NULL DEFAULT 1.0000,
  updated_at        DATETIME(3) NOT NULL,
  PRIMARY KEY (item_key)
) ENGINE=InnoDB;

-- Snapshots para el regulador de inflación (job cada hora).
CREATE TABLE economy_snapshots (
  ts              DATETIME NOT NULL,
  money_supply    BIGINT NOT NULL,   -- wallets + banks + tesorerías
  faucet_24h      BIGINT NOT NULL,
  sink_24h        BIGINT NOT NULL,
  active_players_24h INT UNSIGNED NOT NULL,
  faucet_factor   DECIMAL(5,4) NOT NULL,     -- multiplicador aplicado a grifos
  PRIMARY KEY (ts)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 3. BUZÓN (entrega segura de ítems/dinero: subastas, alquileres, eventos)
-- Los ítems NUNCA se entregan antes de que la transacción haga COMMIT.
-- ---------------------------------------------------------------------
CREATE TABLE mailbox (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  uuid        BINARY(16) NOT NULL,
  created_at  DATETIME(3) NOT NULL,
  kind        ENUM('ITEM','MONEY','KEY','ESSENCE','COSMETIC') NOT NULL,
  payload     MEDIUMBLOB NULL,       -- ItemStack#serializeAsBytes()
  amount      BIGINT NULL,
  source      VARCHAR(48) NOT NULL,
  claimed_at  DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_mail_unclaimed (uuid, claimed_at)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 4. SUBASTAS (máquina de estados atómica)
-- ---------------------------------------------------------------------
CREATE TABLE auctions (
  id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  seller       BINARY(16) NOT NULL,
  item         MEDIUMBLOB NOT NULL,
  item_hash    BINARY(32) NOT NULL,          -- para detectar ítems idénticos duplicados
  price        BIGINT NOT NULL,
  listed_at    DATETIME(3) NOT NULL,
  expires_at   DATETIME(3) NOT NULL,
  status       ENUM('ACTIVE','SOLD','EXPIRED','CANCELLED') NOT NULL DEFAULT 'ACTIVE',
  buyer        BINARY(16) NULL,
  closed_at    DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_auction_active (status, expires_at),
  KEY idx_auction_seller (seller, status)
) ENGINE=InnoDB;
-- Compra: UPDATE auctions SET status='SOLD', buyer=?, closed_at=NOW(3)
--         WHERE id=? AND status='ACTIVE';   -> si affectedRows != 1 => abortar.

-- ---------------------------------------------------------------------
-- 5. HABILIDADES, ESENCIAS, HERRAMIENTAS, ACCESORIOS
-- ---------------------------------------------------------------------
CREATE TABLE skills (
  uuid      BINARY(16) NOT NULL,
  skill     ENUM('MINERIA','EXCAVACION','TALA','AGRICULTURA','PESCA','COMBATE') NOT NULL,
  xp        BIGINT UNSIGNED NOT NULL DEFAULT 0,
  level     SMALLINT UNSIGNED NOT NULL DEFAULT 1,
  PRIMARY KEY (uuid, skill),
  KEY idx_skill_rank (skill, xp)
) ENGINE=InnoDB;

-- Esencias son virtuales (no ítems) => imposible duplicarlas con bugs de inventario.
CREATE TABLE essences (
  uuid      BINARY(16) NOT NULL,
  mar       INT UNSIGNED NOT NULL DEFAULT 0,
  sombra    INT UNSIGNED NOT NULL DEFAULT 0,
  piedra    INT UNSIGNED NOT NULL DEFAULT 0,
  bosque    INT UNSIGNED NOT NULL DEFAULT 0,
  cosecha   INT UNSIGNED NOT NULL DEFAULT 0,
  polvo_estelar   INT UNSIGNED NOT NULL DEFAULT 0,
  estrellas       INT UNSIGNED NOT NULL DEFAULT 0,
  version   INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid)
) ENGINE=InnoDB;

CREATE TABLE essence_ledger (
  id        BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  ts        DATETIME(3) NOT NULL,
  uuid      BINARY(16) NOT NULL,
  essence   ENUM('MAR','SOMBRA','PIEDRA','BOSQUE','COSECHA','POLVO','ESTRELLA') NOT NULL,
  delta     INT NOT NULL,
  reason    VARCHAR(48) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_ess_uuid_ts (uuid, ts),
  KEY idx_ess_reason_ts (essence, reason, ts)
) ENGINE=InnoDB;

-- Límite semanal de estrellas por jugador
CREATE TABLE weekly_counters (
  uuid          BINARY(16) NOT NULL,
  iso_week      CHAR(8)    NOT NULL,          -- '2026-W50'
  stars_earned  SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  dust_earned   SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  nightmare_runs SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid, iso_week)
) ENGINE=InnoDB;

-- Registro de herramientas custom: cada una tiene un UUID en su PDC.
-- Si aparecen dos ítems con el mismo tool_id => duplicación detectada.
CREATE TABLE tool_registry (
  tool_id     BINARY(16) NOT NULL,
  owner       BINARY(16) NOT NULL,
  tool_type   ENUM('MARTILLO','PALA','HACHA','AZADA','VARITA') NOT NULL,
  tier        TINYINT UNSIGNED NOT NULL,
  wear        INT UNSIGNED NOT NULL DEFAULT 0,  -- desgaste acumulado (reparación de pago)
  uses_left   INT UNSIGNED NULL,                -- varita de venta
  cosmetic_skin VARCHAR(48) NULL,
  created_at  DATETIME(3) NOT NULL,
  last_seen_holder BINARY(16) NULL,
  PRIMARY KEY (tool_id),
  KEY idx_tool_owner (owner)
) ENGINE=InnoDB;

CREATE TABLE accessories (
  uuid      BINARY(16) NOT NULL,
  slot      TINYINT UNSIGNED NOT NULL,       -- 0..2 (menú dedicado, no inventario)
  accessory ENUM('OJO_NOCHE','AMULETO_MINERO','PLUMA_VIENTO','CONCHA_MAR','CORAZON_RAIZ','TREBOL_SUERTE') NOT NULL,
  PRIMARY KEY (uuid, slot),
  UNIQUE KEY uq_acc_once (uuid, accessory)
) ENGINE=InnoDB;

CREATE TABLE accessories_owned (
  uuid      BINARY(16) NOT NULL,
  accessory VARCHAR(32) NOT NULL,
  obtained_at DATETIME(3) NOT NULL,
  PRIMARY KEY (uuid, accessory)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 6. MISIONES
-- ---------------------------------------------------------------------
CREATE TABLE missions_active (
  uuid        BINARY(16) NOT NULL,
  slot        TINYINT UNSIGNED NOT NULL,     -- 0..2 diarias, 10 = semanal, 20+ = cadena tutorial
  mission_key VARCHAR(48) NOT NULL,
  progress    INT UNSIGNED NOT NULL DEFAULT 0,
  target      INT UNSIGNED NOT NULL,
  reward      BIGINT NOT NULL,
  assigned_at DATETIME(3) NOT NULL,
  completed_at DATETIME(3) NULL,
  PRIMARY KEY (uuid, slot)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 7. CLANES, CIUDADES, PARCELAS, NACIONES
-- ---------------------------------------------------------------------
CREATE TABLE clans (
  id         INT UNSIGNED NOT NULL AUTO_INCREMENT,
  name       VARCHAR(24) NOT NULL,
  tag        VARCHAR(6)  NOT NULL,
  leader     BINARY(16)  NOT NULL,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_clan_name (name),
  UNIQUE KEY uq_clan_tag (tag)
) ENGINE=InnoDB;

CREATE TABLE clan_members (
  clan_id   INT UNSIGNED NOT NULL,
  uuid      BINARY(16)   NOT NULL,
  joined_at DATETIME(3)  NOT NULL,
  PRIMARY KEY (uuid),                         -- un jugador = un clan
  KEY idx_clan_members (clan_id)
) ENGINE=InnoDB;

-- Token único de la Piedra de Fundación (anti-falsificación por anvil)
CREATE TABLE foundation_tokens (
  token       BINARY(16) NOT NULL,
  buyer       BINARY(16) NOT NULL,
  clan_id     INT UNSIGNED NOT NULL,
  bought_at   DATETIME(3) NOT NULL,
  status      ENUM('ISSUED','PLACED','REFUNDED','VOID') NOT NULL DEFAULT 'ISSUED',
  city_id     INT UNSIGNED NULL,
  PRIMARY KEY (token)
) ENGINE=InnoDB;

-- Contrato de Fundación (escrow colectivo previo a la compra)
CREATE TABLE foundation_escrow (
  clan_id     INT UNSIGNED NOT NULL,
  uuid        BINARY(16)   NOT NULL,
  money       BIGINT       NOT NULL DEFAULT 0,
  stars       SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  piedra      SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  bosque      SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  opened_at   DATETIME(3)  NOT NULL,
  PRIMARY KEY (clan_id, uuid)
) ENGINE=InnoDB;

CREATE TABLE nations (
  id          INT UNSIGNED NOT NULL AUTO_INCREMENT,
  name        VARCHAR(24) NOT NULL,
  capital_city INT UNSIGNED NOT NULL,
  treasury    BIGINT NOT NULL DEFAULT 0,
  tribute_rate DECIMAL(4,3) NOT NULL DEFAULT 0.100,
  prestige    INT NOT NULL DEFAULT 0,
  created_at  DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_nation_name (name)
) ENGINE=InnoDB;

CREATE TABLE cities (
  id            INT UNSIGNED NOT NULL AUTO_INCREMENT,
  name          VARCHAR(24) NOT NULL,
  clan_id       INT UNSIGNED NOT NULL,
  mayor         BINARY(16)   NOT NULL,
  world         VARCHAR(32)  NOT NULL,
  core_x        INT NOT NULL,
  core_y        SMALLINT NOT NULL,
  core_z        INT NOT NULL,
  level         TINYINT UNSIGNED NOT NULL DEFAULT 1,
  treasury      BIGINT NOT NULL DEFAULT 0,
  debt_weeks    TINYINT UNSIGNED NOT NULL DEFAULT 0,   -- semanas consecutivas sin pagar
  state         ENUM('ACTIVA','DEUDA','SUSPENDIDA','EMBARGADA','DISUELTA') NOT NULL DEFAULT 'ACTIVA',
  nation_id     INT UNSIGNED NULL,
  prestige_week INT NOT NULL DEFAULT 0,
  prestige_season INT NOT NULL DEFAULT 0,
  founded_at    DATETIME(3) NOT NULL,
  version       INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uq_city_name (name),
  UNIQUE KEY uq_city_clan (clan_id),
  KEY idx_city_nation (nation_id),
  KEY idx_city_prestige (prestige_week)
) ENGINE=InnoDB;

-- Rol con bitmask de permisos (ver config: ciudades.roles)
CREATE TABLE city_members (
  city_id    INT UNSIGNED NOT NULL,
  uuid       BINARY(16)   NOT NULL,
  role       ENUM('CIUDADANO','CONSTRUCTOR','ASISTENTE','ALCALDE') NOT NULL DEFAULT 'CIUDADANO',
  perms      INT UNSIGNED NOT NULL DEFAULT 0,       -- permisos extra individuales
  joined_at  DATETIME(3)  NOT NULL,
  PRIMARY KEY (uuid),                               -- un jugador = una ciudad
  KEY idx_city_members (city_id, role)
) ENGINE=InnoDB;

CREATE TABLE city_buildings (
  city_id    INT UNSIGNED NOT NULL,
  building   ENUM('GRANERO','TABLON','FARO','MERCADO_MUNICIPAL','BANCO','TALLER','EMBAJADA','MONUMENTO') NOT NULL,
  level      TINYINT UNSIGNED NOT NULL DEFAULT 1,
  built_at   DATETIME(3) NOT NULL,
  PRIMARY KEY (city_id, building)
) ENGINE=InnoDB;

-- Parcelas como AABB propias (no subdivisiones de GriefPrevention).
CREATE TABLE plots (
  id           INT UNSIGNED NOT NULL AUTO_INCREMENT,
  city_id      INT UNSIGNED NOT NULL,
  min_x INT NOT NULL, min_y SMALLINT NOT NULL, min_z INT NOT NULL,
  max_x INT NOT NULL, max_y SMALLINT NOT NULL, max_z INT NOT NULL,
  kind         ENUM('RESIDENCIAL','COMERCIAL','AGRICOLA','EMBAJADA') NOT NULL DEFAULT 'RESIDENCIAL',
  mode         ENUM('VENTA','ALQUILER') NOT NULL,
  price        BIGINT NOT NULL,                 -- venta o renta semanal
  owner        BINARY(16) NULL,
  rent_paid_until DATETIME(3) NULL,
  grace_until  DATETIME(3) NULL,
  daily_tax    BIGINT NOT NULL DEFAULT 0,
  tax_debt     BIGINT NOT NULL DEFAULT 0,
  state        ENUM('LIBRE','OCUPADA','MOROSA','CONGELADA') NOT NULL DEFAULT 'LIBRE',
  created_at   DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  KEY idx_plot_city (city_id, state),
  KEY idx_plot_owner (owner),
  KEY idx_plot_rent (mode, rent_paid_until)
) ENGINE=InnoDB;

CREATE TABLE plot_trust (
  plot_id    INT UNSIGNED NOT NULL,
  uuid       BINARY(16)   NOT NULL,
  level      ENUM('ACCESO','CONTENEDORES','CONSTRUIR') NOT NULL,
  PRIMARY KEY (plot_id, uuid)
) ENGINE=InnoDB;

-- Auditoría de gobierno: transparente para ciudadanos (/ciudad registro)
CREATE TABLE city_audit (
  id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  city_id    INT UNSIGNED NOT NULL,
  ts         DATETIME(3)  NOT NULL,
  actor      BINARY(16)   NOT NULL,
  action     VARCHAR(32)  NOT NULL,          -- 'PERM_GRANT','PLOT_CREATE','UPGRADE','TAX_SET'...
  target     BINARY(16)   NULL,
  detail     VARCHAR(255) NULL,
  PRIMARY KEY (id),
  KEY idx_audit_city_ts (city_id, ts)
) ENGINE=InnoDB;

-- Maravillas de Nación (megaproyectos de donación)
CREATE TABLE nation_wonders (
  nation_id  INT UNSIGNED NOT NULL,
  wonder_key VARCHAR(32)  NOT NULL,
  requirement_key VARCHAR(32) NOT NULL,       -- 'STONE','OAK_LOG','ESENCIA_PIEDRA','ESTRELLAS','DINERO'
  required   BIGINT NOT NULL,
  donated    BIGINT NOT NULL DEFAULT 0,
  completed_at DATETIME(3) NULL,
  PRIMARY KEY (nation_id, wonder_key, requirement_key)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 8. CONTENIDO PvE / PvP
-- ---------------------------------------------------------------------
CREATE TABLE dungeon_runs (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  dungeon     ENUM('CUEVA_RAICES','PANTANO_SOMBRIO','FORTALEZA_HUESO') NOT NULL,
  difficulty  TINYINT UNSIGNED NOT NULL,      -- 0 = Normal, 1..5 = Pesadilla I..V
  affix_week  CHAR(8) NOT NULL,
  started_at  DATETIME(3) NOT NULL,
  ended_at    DATETIME(3) NULL,
  result      ENUM('EN_CURSO','VICTORIA','DERROTA','ABANDONO') NOT NULL DEFAULT 'EN_CURSO',
  clear_ms    INT UNSIGNED NULL,
  PRIMARY KEY (id),
  KEY idx_run_leader (dungeon, difficulty, affix_week, result, clear_ms)
) ENGINE=InnoDB;

CREATE TABLE dungeon_run_players (
  run_id     BIGINT UNSIGNED NOT NULL,
  uuid       BINARY(16) NOT NULL,
  deaths     TINYINT UNSIGNED NOT NULL DEFAULT 0,
  wallet_lost BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (run_id, uuid),
  KEY idx_drp_uuid (uuid)
) ENGINE=InnoDB;

CREATE TABLE boss_events (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  boss_key    VARCHAR(32) NOT NULL,
  spawned_at  DATETIME(3) NOT NULL,
  killed_at   DATETIME(3) NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE boss_contributions (
  event_id   BIGINT UNSIGNED NOT NULL,
  uuid       BINARY(16) NOT NULL,
  damage     DOUBLE NOT NULL,
  share      DECIMAL(6,5) NOT NULL,
  reward_tier TINYINT UNSIGNED NULL,
  PRIMARY KEY (event_id, uuid)
) ENGINE=InnoDB;

CREATE TABLE koth_events (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  started_at  DATETIME(3) NOT NULL,
  ended_at    DATETIME(3) NULL,
  winner_clan INT UNSIGNED NULL,
  winner_uuid BINARY(16)  NULL,
  PRIMARY KEY (id),
  KEY idx_koth_clan (winner_clan)
) ENGINE=InnoDB;

-- Duelos con escrow (ambas apuestas se retienen ANTES de iniciar)
CREATE TABLE duels (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  challenger  BINARY(16) NOT NULL,
  opponent    BINARY(16) NOT NULL,
  stake       BIGINT NOT NULL,
  status      ENUM('ESCROW','EN_CURSO','FINALIZADO','CANCELADO') NOT NULL,
  winner      BINARY(16) NULL,
  created_at  DATETIME(3) NOT NULL,
  ended_at    DATETIME(3) NULL,
  PRIMARY KEY (id),
  KEY idx_duel_pair (challenger, opponent, created_at)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 9. TEMPORADAS Y PASE
-- ---------------------------------------------------------------------
CREATE TABLE seasons (
  id         SMALLINT UNSIGNED NOT NULL AUTO_INCREMENT,
  name       VARCHAR(32) NOT NULL,
  starts_at  DATETIME NOT NULL,
  ends_at    DATETIME NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB;

CREATE TABLE season_progress (
  season_id  SMALLINT UNSIGNED NOT NULL,
  uuid       BINARY(16) NOT NULL,
  pass_xp    INT UNSIGNED NOT NULL DEFAULT 0,
  pass_tier  SMALLINT UNSIGNED NOT NULL DEFAULT 0,
  premium    TINYINT(1) NOT NULL DEFAULT 0,
  claimed_free    VARBINARY(32) NOT NULL DEFAULT '',  -- bitset de niveles reclamados
  claimed_premium VARBINARY(32) NOT NULL DEFAULT '',
  season_score    INT UNSIGNED NOT NULL DEFAULT 0,      -- podio Top 3
  PRIMARY KEY (season_id, uuid),
  KEY idx_season_score (season_id, season_score)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 10. MONETIZACIÓN Y COSMÉTICOS
-- ---------------------------------------------------------------------
-- Idempotencia: Tebex puede reenviar webhooks; transaction_id es UNIQUE.
CREATE TABLE store_purchases (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  transaction_id  VARCHAR(64) NOT NULL,
  uuid            BINARY(16)  NOT NULL,
  package_key     VARCHAR(48) NOT NULL,
  amount_cents    INT UNSIGNED NOT NULL,
  currency        CHAR(3)     NOT NULL,
  status          ENUM('PENDIENTE','ENTREGADO','REEMBOLSADO','CONTRACARGO') NOT NULL,
  received_at     DATETIME(3) NOT NULL,
  delivered_at    DATETIME(3) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_tx (transaction_id),
  KEY idx_purchase_uuid (uuid)
) ENGINE=InnoDB;

CREATE TABLE subscriptions (
  uuid        BINARY(16) NOT NULL,
  rank_key    ENUM('BROTE','FLOR','ROBLE') NOT NULL,
  permanent   TINYINT(1) NOT NULL DEFAULT 0,
  expires_at  DATETIME(3) NULL,
  PRIMARY KEY (uuid)
) ENGINE=InnoDB;

CREATE TABLE cosmetics_owned (
  uuid        BINARY(16) NOT NULL,
  cosmetic    VARCHAR(48) NOT NULL,      -- 'skin.martillo.cristal', 'hat.girasol', 'pet.abejita'
  source      ENUM('TIENDA','PASE','LOGRO','EVENTO','JUEGO') NOT NULL,
  obtained_at DATETIME(3) NOT NULL,
  equipped    TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid, cosmetic)
) ENGINE=InnoDB;

CREATE TABLE boosters_queue (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  booster     ENUM('XP_HABILIDADES','ESENCIA','LLUVIA_COSMETICA') NOT NULL,
  buyer       BINARY(16) NOT NULL,
  minutes     SMALLINT UNSIGNED NOT NULL,
  queued_at   DATETIME(3) NOT NULL,
  started_at  DATETIME(3) NULL,
  ends_at     DATETIME(3) NULL,
  thanks      INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_booster_pending (booster, started_at)
) ENGINE=InnoDB;

CREATE TABLE booster_thanks (
  booster_id  BIGINT UNSIGNED NOT NULL,
  uuid        BINARY(16) NOT NULL,
  ts          DATETIME(3) NOT NULL,
  PRIMARY KEY (booster_id, uuid)               -- 1 gracias por jugador por booster
) ENGINE=InnoDB;

CREATE TABLE virtual_keys (
  uuid      BINARY(16) NOT NULL,
  key_type  ENUM('COMUN','RARA','VOTO','EVENTO') NOT NULL,
  amount    INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (uuid, key_type)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 11. EVENTOS COMUNITARIOS
-- ---------------------------------------------------------------------
CREATE TABLE community_goals (
  id          INT UNSIGNED NOT NULL AUTO_INCREMENT,
  goal_key    VARCHAR(32) NOT NULL,           -- 'FESTIVAL_COSECHA'
  scope       ENUM('SERVER','CITY','NATION') NOT NULL,
  scope_id    INT UNSIGNED NULL,
  target      BIGINT NOT NULL,
  progress    BIGINT NOT NULL DEFAULT 0,
  starts_at   DATETIME NOT NULL,
  ends_at     DATETIME NOT NULL,
  completed_at DATETIME NULL,
  PRIMARY KEY (id),
  KEY idx_goal_active (scope, ends_at)
) ENGINE=InnoDB;

CREATE TABLE community_goal_contrib (
  goal_id   INT UNSIGNED NOT NULL,
  uuid      BINARY(16) NOT NULL,
  amount    BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (goal_id, uuid)
) ENGINE=InnoDB;

-- ---------------------------------------------------------------------
-- 12. VISTAS ÚTILES PARA EL REGULADOR / PANEL
-- ---------------------------------------------------------------------
CREATE OR REPLACE VIEW v_money_supply AS
SELECT
  (SELECT COALESCE(SUM(wallet + bank),0) FROM balances)  AS players,
  (SELECT COALESCE(SUM(treasury),0)      FROM cities)    AS cities,
  (SELECT COALESCE(SUM(treasury),0)      FROM nations)   AS nations;

-- Grifos vs sumideros últimas 24 h (usa partición actual + índice flow/ts)
-- SELECT flow, reason, SUM(amount) FROM economy_ledger
--  WHERE ts >= NOW() - INTERVAL 1 DAY AND flow IN ('GRIFO','SUMIDERO')
--  GROUP BY flow, reason ORDER BY ABS(SUM(amount)) DESC;

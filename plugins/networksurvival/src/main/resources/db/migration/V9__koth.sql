-- T4.6: KOTH. La ciudad del capturador (cities.id) y la semana de prestigio en la que cuenta.
ALTER TABLE koth_events
  ADD COLUMN winner_city INT UNSIGNED NULL,
  ADD COLUMN prestige_week BIGINT NULL,
  ADD KEY idx_koth_city_week (winner_city, prestige_week);

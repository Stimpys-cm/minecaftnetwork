-- T2.6: las ranuras de accesorios guardan el id del config (amuleto-minero, trebol…), no un ENUM fijo.
ALTER TABLE accessories MODIFY accessory VARCHAR(32) NOT NULL;

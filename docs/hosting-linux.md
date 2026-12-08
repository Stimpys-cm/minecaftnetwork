# Guía para hosting Linux (VPS)

Esta guía se usa cuando la network pase de tu PC a un servidor. Hasta entonces es referencia.

## Puertos

| Puerto | Protocolo | Público | Uso |
|---|---|---|---|
| 25565 | TCP | Sí | Java (Velocity) |
| 19132 | UDP | Sí | Bedrock (Geyser) |
| 25566-25568 | TCP | **No** | Servidores Paper (solo `127.0.0.1` o red privada) |
| 3306 | TCP | **No** | MariaDB (solo `127.0.0.1`) |
| 22 | TCP | Solo tu IP | SSH |

## Firewall con ufw

```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw allow from TU_IP to any port 22 proto tcp
sudo ufw allow 25565/tcp
sudo ufw allow 19132/udp
sudo ufw enable
sudo ufw status verbose
```

No abras 25566-25568 ni 3306. Si los backends están en otra máquina, únelos por red privada y permite
esos puertos **solo** desde la IP privada del proxy.

## Reglas de seguridad

- Los Paper deben seguir con `online-mode=false`, `server-ip=127.0.0.1` (o IP privada) y el reenvío *modern*
  de Velocity con el mismo secreto. Así nadie puede entrar saltándose el proxy.
- Genera secretos nuevos en el hosting (no reutilices los de tu PC): `forwarding.secret`, contraseñas de MariaDB
  y la `key.pem` de Floodgate (copiándola a todos los backends).
- Ejecuta cada servidor con un usuario sin privilegios (no `root`).
- Copias de seguridad diarias con `mariadb-dump` + mundos, guardadas también fuera del VPS.

## Servicios (systemd)

Un servicio por proceso (`mcn-mariadb`, `mcn-lobby`, `mcn-survival`, `mcn-skywars`, `mcn-proxy`), con
`Restart=on-failure`. El proxy arranca después de MariaDB y de los backends.

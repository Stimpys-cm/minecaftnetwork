# Economía de Botanic Survival (v40)

Pedido de Moises (2026-12-12): un esquema de economía más ordenado, precios más altos y que el dinero cueste trabajo.

## La idea en una frase

El dinero sale de **trabajar** (minar, talar, cosechar, pescar, cazar, vender a otros jugadores). Lo que el servidor
regala sin trabajar (premio diario, fuente, votos, cajas, interés) baja a la mitad. Casi todo lo que se compra al
servidor cuesta entre 2 y 3 veces más.

## 1. Entradas de dinero (grifos)

| Fuente | Tipo | Antes | Ahora (v40) |
|---|---|---|---|
| Vender al Comerciante | trabajo | tope $12,000/día | tope **$6,000/día**: 100 % hasta $2,000, 50 % hasta $4,000, 20 % hasta $6,000 |
| Monstruos | trabajo | $2–10 c/u, tope $200/h y $1,500/día | igual (es trabajo) |
| Misiones del día | trabajo | $120–500 c/u, extra $300 | **×0.6**: $70–300 c/u, extra **$150** |
| Misión de vocación | trabajo | $200–350 | **$120–210** |
| Misión semanal | trabajo | $2,500 | **$1,500** |
| Logros | una vez | $100–10,000 | **la mitad** |
| Saldo inicial | regalo | $500 | **$250** |
| Premio diario (/diario) | regalo | $100–750 | **$50–375** (los objetos no cambian) |
| Tutorial Brote | regalo | $1,450 en total + $500 | **$725 + $250 + azada** (antes martillo) |
| Votos | regalo | $250, rachas $1,000 y $3,000 | **$150**, rachas **$500** y **$1,500** |
| Fuente de los deseos | regalo | $135 de media | **$67.50** de media |
| Cajas (dinero) | regalo | $200 / $500 / $2,000 | **$100 / $250 / $1,000** |
| Interés del banco | regalo | 0.1 %/día, tope $100 | 0.1 %/día, tope **$50** |
| Mentoría | regalo | $500 por hito | **$300** |
| Cofres de estructura (Explorador) | trabajo | $50–150 | **$25–75** |
| Jefes, Jefe del Mundo, temporada | eventos | sin cambio | sin cambio (son retos de grupo) |

**Cuánto se gana más o menos:** una hora de minería en el mundo de recursos deja $600–1,000 al vender. Las misiones,
el diario y la fuente suman unos $700–800 al día si se hacen todas. Antes lo regalado pesaba casi tanto como el trabajo;
ahora es menos de la mitad.

## 2. Salidas de dinero (sumideros y precios)

| Qué | Antes | Ahora (v40) |
|---|---|---|
| Mercado (comprar al servidor) | 3 × lo que paga | **5 ×** lo que paga (p. ej. diamante $300 → **$500**, hierro $15 → **$25**) |
| Viajes: /spawn, /mina, /warp, /home, /ciudad | $50 | **$100** |
| Viajes: /tpa, /recursos | $100 | **$200** |
| Herramientas (martillo, pala, hacha, azada, varita) | $1,000–2,500 | **$12,000–25,000** (v41) |
| Mejoras de herramientas | $1,500–8,000 | **$7,500–50,000** (v41) |
| Accesorios | $3,000–15,000 | **×2.5**: $7,500–37,500 |
| Reparación | $200–3,000 | **×2**: $400–6,000 |
| Taberna | $250–900 | **×2**: $500–1,800 |
| Mazmorras (entrada) | $500–3,000 | **×2**: $1,000–6,000 (el premio no cambia) |
| Lotería | $250 el boleto | **$500** |
| Fundar clan / ciudad | $1,000 / $5,000 | **$3,000 / $15,000** |
| Reiniciar talentos | $5,000 | **$10,000** |
| Comisión de subastas | 5 % | **8 %** (se destruye) |
| Comisión de contratos | 2 % | **3 %** (se destruye) |

## 3. Cuánto trabajo cuesta cada cosa (aprox.)

| Compra | Precio | Horas de minería (a ~$800/h) |
|---|---|---|
| Martillo de minero | $25,000 | ~30 h |
| Mejora del martillo a nivel III | $50,000 + esencias | ~60 h |
| Corazón de raíz (+2 corazones) | $25,000 + esencias | ~30 h |
| Un diamante al Mercado | $500 | ~40 min |
| Ir a casa con /home | $100 | ~8 min |

## 4. Reglas que siguen igual

- El dinero vive en MariaDB en centavos; cada movimiento queda en el registro (`economy_ledger`).
- El regulador de inflación (`inflacion:`) baja los pagos del servidor si el dinero total crece más de 3 % a la semana.
- Los precios del Mercado bajan solos si todos venden lo mismo (`mercado.precios-dinamicos`).
- Vender a otros jugadores (subastas, contratos, QuickShop) siempre sale mejor que vender al servidor: esa es la idea.

## 5. Arreglo de cuentas

Depositar o retirar del banco ya no cuenta como dinero creado o destruido (antes salía como grifo y sumidero en
`/ns economia`); ahora se anota como movimiento (`TRANSFER`).

## 6. Cómo se aplica

- `version-economia` pasa a **40** (y a **41**: herramientas y mejoras más caras). Al encender, el Survival copia `config.yml` a `config.yml.bak-economia-v40` y pone
  los valores de fábrica de las claves de la economía (lista `ECONOMIA_V40` en `NetworkSurvival.java`). El resto de la
  config no se toca.
- Para cambiar un precio después: edítalo en `plugins/NetworkSurvival/config.yml` y `/ns reload`.
- Los saldos de los jugadores no se tocan.

## Sin probar todavía

Nada de esto se probó con jugadores reales. Los números de "horas de trabajo" son estimaciones, no medidas.

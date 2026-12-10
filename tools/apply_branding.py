"""Aplica la marca Botanic a las configuraciones ya instaladas en runtime/ (setup no las sobrescribe)."""
import json
import os
import re
import shutil
import sys

root = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "..")
rt = os.path.join(root, "runtime", "proxy")

# 1) config.json de NetworkCore
p = os.path.join(rt, "plugins", "networkcore", "config.json")
if os.path.exists(p):
    c = json.load(open(p, encoding="utf-8"))
    n = c.setdefault("network", {})
    n.update({"name": "BOTANIC NETWORK", "ip": "play.botanicanetwork.online",
              "discord": "discord.gg/botanica", "website": "botanicanetwork.online"})
    dom = c.get("antiSpam", {}).get("allowedDomains", [])
    c["antiSpam"]["allowedDomains"] = ["botanicanetwork.online" if d == "minecaftnetwork.com" else d for d in dom]
    jq = c.setdefault("joinQuit", {})
    jq["join"] = "<dark_gray>[<color:#4A8B5C>❀</color>]</dark_gray> <prefix><name> <gray>llegó al jardín"
    jq["quit"] = "<dark_gray>[<color:#7B5EA7>❀</color>]</dark_gray> <prefix><name> <gray>se fue de vez en cuando"
    jq["welcome"] = ["", "<bold><color:#7EB8D4>  BOTANIC</color></bold> <color:#F5F0E6>NETWORK</color>",
                     "<color:#F5F0E6>  Bienvenido al jardín, <color:#F4C430><name></color>.",
                     "<gray><italic>  Botanic Network — donde la infancia nunca se fue del todo.</italic>",
                     "<gray>  Discord: <color:#7B5EA7><discord></color>  <dark_gray>|</dark_gray>  Web: <color:#7EB8D4><website></color>", ""]
    an = c.setdefault("announcements", {})
    an["prefix"] = "<dark_gray>[<color:#F4C430>☀</color>]</dark_gray> "
    an["messages"] = ["<color:#F5F0E6><italic>Crece, cae, vuelve a subir.</italic> <gray>Prueba el parkour del lobby.",
                      "<gray>De vez en cuando aparece alguien que se queda. Únete al Discord: <color:#7B5EA7><discord></color>",
                      "<gray>Visita nuestra web: <color:#7EB8D4><website></color>",
                      "<gray>Usa <yellow>/local</yellow> para hablar solo en tu servidor y <yellow>/global</yellow> para toda la network.",
                      "<gray>¿Problemas con un jugador? Avisa al staff en el chat o en Discord."]
    c.setdefault("messages", {})["prefix"] = "<dark_gray>[<color:#4A8B5C>❀</color> <color:#7EB8D4>Botanic</color>]</dark_gray> "
    with open(p, "w", encoding="utf-8") as f:
        json.dump(c, f, ensure_ascii=False, indent=2)
    print("config.json actualizado")

# 2) MOTD de velocity.toml
p = os.path.join(rt, "velocity.toml")
tpl = open(os.path.join(root, "templates", "proxy", "velocity.toml"), encoding="utf-8").read()
motd = re.search(r'^motd = .*$', tpl, re.M).group(0)
if os.path.exists(p):
    s = open(p, encoding="utf-8").read()
    s = re.sub(r'^motd = .*$', lambda m: motd, s, count=1, flags=re.M)
    open(p, "w", encoding="utf-8").write(s)
    print("MOTD actualizado")

# 3) TAB (lo gestiona la plantilla) e icono
shutil.copyfile(os.path.join(root, "templates", "proxy", "tab", "config.yml"), os.path.join(rt, "plugins", "tab", "config.yml"))
shutil.copyfile(os.path.join(root, "branding", "server-icon.png"), os.path.join(rt, "server-icon.png"))
print("TAB e icono actualizados")

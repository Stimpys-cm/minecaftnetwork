"""Revisa que los YAML de los plugins se lean bien y no tengan claves repetidas.

Paper usa SnakeYAML: un ':' sin comillas en una descripción o una clave repetida rompe plugin.yml o config.yml al
arrancar, y la compilación no lo ve. Uso: python3 tools/ci/check_yaml.py <archivos...>
"""
import sys

import yaml


class StrictLoader(yaml.SafeLoader):
    pass


def no_duplicates(loader, node, deep=False):
    seen = set()
    for key_node, _ in node.value:
        key = loader.construct_object(key_node, deep=deep)
        if key in seen:
            raise yaml.constructor.ConstructorError(None, None, f"clave repetida: {key!r}", key_node.start_mark)
        seen.add(key)
    return loader.construct_mapping(node, deep)


StrictLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, no_duplicates)

failed = False
for path in sys.argv[1:]:
    try:
        with open(path, encoding="utf-8") as f:
            data = yaml.load(f, Loader=StrictLoader)
        if path.endswith("plugin.yml"):
            for name in ("name", "version", "main"):
                if not isinstance(data, dict) or not data.get(name):
                    raise ValueError(f"falta '{name}'")
            for cmd, spec in (data.get("commands") or {}).items():
                if spec is not None and not isinstance(spec, dict):
                    raise ValueError(f"el comando {cmd} no es una sección")
        print(f"OK {path}")
    except Exception as e:  # noqa: BLE001 - se informa cualquier error de lectura
        failed = True
        print(f"ERROR {path}: {e}")
sys.exit(1 if failed else 0)

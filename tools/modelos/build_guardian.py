#!/usr/bin/env python3
"""
Modelo 3D del guardián del pueblo (BetterModel): un caballero grande con armadura de hierro y musgo, escudo con la
hoja de Botanic y alabarda. Va encima de los gólems de hierro que vigilan las salidas del pueblo y patrullan.

Animaciones: "idle" (respira y mira alrededor) y "walk" (piernas y brazos al andar; BetterModel la pone sola cuando
el mob se mueve).

Uso: python3 tools/modelos/build_guardian.py  ->  tools/modelos/vendedores/guardian.bbmodel
(sin guiones en el nombre: BetterModel guarda el "-" como "2d")
"""
import json
import os

from build_vendedores import Atlas, Model, OUT, TEX, uid

IRON = (176, 180, 186)
IRON_D = (120, 124, 132)
MOSS = (74, 139, 92)
MOSS_D = (46, 94, 58)
GOLD = (244, 196, 48)
WOOD = (110, 78, 50)
VISOR = (24, 30, 28)
EYES = (126, 220, 150)


def build():
    a = Atlas('guardian')
    iron = a.color(IRON, 10)
    iron_d = a.color(IRON_D, 8)
    moss = a.color(MOSS, 10)
    moss_d = a.color(MOSS_D, 8)
    gold = a.color(GOLD, 6)
    wood = a.color(WOOD, 8)
    visor = a.color(VISOR, 3)
    eyes = a.color(EYES, 4)
    m = Model('guardian')

    # Piernas (cada una en su hueso para la animación de andar). Escala: 16 = 1 bloque; mide unos 3 bloques.
    ll = m.bone('left_leg', [-3.5, 18, 0])
    m.cube(ll, 'pierna_i', [-6.5, 0, -3], [-0.5, 18, 3], iron_d)
    m.cube(ll, 'bota_i', [-7, 0, -4], [0, 4, 3.5], moss_d)
    m.cube(ll, 'rodilla_i', [-6.75, 9, -3.4], [-0.25, 12, -2.9], gold)
    rl = m.bone('right_leg', [3.5, 18, 0])
    m.cube(rl, 'pierna_d', [0.5, 0, -3], [6.5, 18, 3], iron_d)
    m.cube(rl, 'bota_d', [0, 0, -4], [7, 4, 3.5], moss_d)
    m.cube(rl, 'rodilla_d', [0.25, 9, -3.4], [6.75, 12, -2.9], gold)

    # Torso: peto de hierro, faldón de musgo, cinturón dorado y la hoja de Botanic en el pecho.
    body = m.bone('body', [0, 18, 0])
    m.cube(body, 'faldon', [-7.5, 14, -4], [7.5, 21, 4], moss)
    m.cube(body, 'cinturon', [-7.75, 20, -4.25], [7.75, 22, 4.25], gold)
    m.cube(body, 'peto', [-8, 22, -4.5], [8, 38, 4.5], iron)
    m.cube(body, 'hoja', [-2, 28, -4.8], [2, 34, -4.5], moss, rotation=[0, 0, 45], origin=[0, 31, -4.6])
    m.cube(body, 'hombrera_i', [-12, 34, -5], [-7, 39, 5], moss_d)
    m.cube(body, 'hombrera_d', [7, 34, -5], [12, 39, 5], moss_d)
    m.cube(body, 'capa', [-7, 16, 4.5], [7, 37, 5.5], moss_d)

    # Cabeza: yelmo cerrado con visera y ojos que brillan en verde, y una cresta de hojas.
    head = m.bone('head', [0, 38, 0])
    m.cube(head, 'yelmo', [-4.5, 38, -4.5], [4.5, 48, 4.5], iron)
    m.cube(head, 'visera', [-4.6, 41, -4.8], [4.6, 44, -4.5], visor)
    m.cube(head, 'ojo_i', [-3, 42, -4.9], [-1, 43, -4.8], eyes)
    m.cube(head, 'ojo_d', [1, 42, -4.9], [3, 43, -4.8], eyes)
    m.cube(head, 'cresta', [-0.75, 47, -4], [0.75, 52, 4.5], moss)

    # Brazo izquierdo con escudo; brazo derecho con alabarda.
    la = m.bone('left_arm', [-10, 36, 0])
    m.cube(la, 'brazo_i', [-13, 20, -2.5], [-8, 36, 2.5], iron_d)
    m.cube(la, 'escudo', [-15, 16, -7], [-14, 32, 6], wood)
    m.cube(la, 'escudo_borde', [-15.3, 15.5, -7.5], [-14.6, 32.5, 6.5], iron)
    m.cube(la, 'escudo_hoja', [-15.5, 21, -2.5], [-15.2, 27, 2.5], moss)
    ra = m.bone('right_arm', [10, 36, 0])
    m.cube(ra, 'brazo_d', [8, 20, -2.5], [13, 36, 2.5], iron_d)
    m.cube(ra, 'asta', [10, 4, -7], [11.5, 50, -5.5], wood)
    m.cube(ra, 'hacha', [11.5, 40, -7.5], [16, 47, -5], iron)
    m.cube(ra, 'punta', [10, 50, -7], [11.5, 54, -5.5], iron)
    m.cube(ra, 'mano', [9, 20, -7.5], [12.5, 23, -5], iron_d)

    def kf(channel, t, x, y, z):
        return {'channel': channel, 'data_points': [{'x': str(x), 'y': str(y), 'z': str(z)}], 'uuid': uid(),
                'time': t, 'color': -1, 'interpolation': 'linear'}

    outliner, ids = [], {}
    for b in m.bones:
        bu = uid()
        ids[b['name']] = bu
        outliner.append({'name': b['name'], 'origin': b['origin'], 'color': 0, 'uuid': bu, 'export': True,
                         'mirror_uv': False, 'isOpen': True, 'locked': False, 'visibility': True, 'autouv': 0,
                         'children': b['children']})

    def anim(name, length, animators):
        return {'uuid': uid(), 'name': name, 'loop': 'loop', 'override': False, 'length': length, 'snapping': 20,
                'selected': False, 'anim_time_update': '', 'blend_weight': '', 'start_delay': '', 'loop_delay': '',
                'animators': {ids[k]: {'name': k, 'type': 'bone', 'keyframes': v} for k, v in animators.items()}}

    idle = anim('idle', 4, {
        'head': [kf('rotation', 0, 0, 0, 0), kf('rotation', 1, 0, 20, 0), kf('rotation', 2, 0, 0, 0),
                 kf('rotation', 3, 0, -20, 0), kf('rotation', 4, 0, 0, 0)],
        'body': [kf('scale', 0, 1, 1, 1), kf('scale', 2, 1.01, 1.01, 1.01), kf('scale', 4, 1, 1, 1)],
    })
    swing = 25
    walk = anim('walk', 1, {
        'left_leg': [kf('rotation', 0, swing, 0, 0), kf('rotation', 0.5, -swing, 0, 0), kf('rotation', 1, swing, 0, 0)],
        'right_leg': [kf('rotation', 0, -swing, 0, 0), kf('rotation', 0.5, swing, 0, 0), kf('rotation', 1, -swing, 0, 0)],
        'left_arm': [kf('rotation', 0, -15, 0, 0), kf('rotation', 0.5, 15, 0, 0), kf('rotation', 1, -15, 0, 0)],
        'right_arm': [kf('rotation', 0, 10, 0, 0), kf('rotation', 0.5, -10, 0, 0), kf('rotation', 1, 10, 0, 0)],
        'body': [kf('position', 0, 0, 0, 0), kf('position', 0.25, 0, 0.6, 0), kf('position', 0.5, 0, 0, 0),
                 kf('position', 0.75, 0, 0.6, 0), kf('position', 1, 0, 0, 0)],
    })

    return {
        'meta': {'format_version': '4.10', 'model_format': 'free', 'box_uv': False},
        'name': m.name,
        'model_identifier': m.name,
        'visible_box': [2, 3.5, 0],
        'variable_placeholders': '',
        'variable_placeholder_buttons': [],
        'timeline_setups': [],
        'unhandled_root_fields': {},
        'resolution': {'width': TEX, 'height': TEX},
        'elements': m.elements,
        'outliner': outliner,
        'textures': [{
            'path': '', 'name': m.name + '.png', 'folder': '', 'namespace': '', 'id': '0', 'width': TEX, 'height': TEX,
            'uv_width': TEX, 'uv_height': TEX, 'particle': False, 'use_as_default': False, 'layers_enabled': False,
            'sync_to_project': '', 'render_mode': 'default', 'render_sides': 'auto', 'frame_time': 1,
            'frame_order_type': 'loop', 'frame_order': '', 'frame_interpolate': False, 'visible': True,
            'internal': True, 'saved': True, 'uuid': uid(), 'source': a.data_url()
        }],
        'animations': [idle, walk],
    }, a.img


def main():
    os.makedirs(OUT, exist_ok=True)
    model, img = build()
    with open(os.path.join(OUT, 'guardian.bbmodel'), 'w', encoding='utf-8') as f:
        json.dump(model, f, ensure_ascii=False, indent=1)
    img.save(os.path.join(OUT, 'guardian.png'))
    print('guardian.bbmodel en', OUT)


if __name__ == '__main__':
    main()

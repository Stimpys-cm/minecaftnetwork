#!/usr/bin/env python3
"""
Modelos 3D de los vendedores del pueblo (BetterModel, formato .bbmodel de Blockbench).

Genera tools/modelos/vendedores/vendedor-<id>.bbmodel: un aldeano botánico (cabeza con nariz, túnica, brazos
cruzados) con la ropa y el objeto de cada oficio, y una textura de 64x64 pintada aquí mismo. Se pueden abrir y
retocar en Blockbench; BetterModel los carga desde plugins/BetterModel/models/.

Uso: python3 tools/modelos/build_vendedores.py
"""
import base64
import io
import json
import os
import random
import uuid

from PIL import Image, ImageDraw

OUT = os.path.join(os.path.dirname(__file__), 'vendedores')
TEX = 64
TILE = 8
# Hacia dónde mira la cara. BetterModel usa el frente de Blockbench (norte).
FRONT = 'north'

SKIN = (198, 148, 112)
SKIN_D = (170, 120, 90)

# id: colores (túnica, detalle, sombrero o pelo, objeto), sombrero, objeto
VENDORS = {
    'herrero':        dict(robe=(92, 64, 44), trim=(60, 40, 28), hat=(70, 52, 38), prop='martillo', hat_kind='pelo', apron=(110, 78, 50)),
    'maestro':        dict(robe=(58, 58, 66), trim=(232, 163, 61), hat=(40, 40, 46), prop='espada', hat_kind='pelo', apron=(45, 45, 52)),
    'joyero':         dict(robe=(122, 82, 168), trim=(214, 186, 240), hat=(96, 60, 140), prop='gema', hat_kind='gorro'),
    'banquero':       dict(robe=(60, 58, 52), trim=(244, 196, 48), hat=(30, 30, 30), prop='bolsa', hat_kind='copa'),
    'subastador':     dict(robe=(52, 120, 150), trim=(170, 220, 236), hat=(40, 90, 112), prop='mazo', hat_kind='pelo'),
    'guardian-cajas': dict(robe=(110, 60, 130), trim=(240, 200, 255), hat=(80, 40, 100), prop='cofre', hat_kind='capucha'),
    'recompensas':    dict(robe=(74, 139, 92), trim=(245, 240, 230), hat=(56, 110, 70), prop='regalo', hat_kind='gorro'),
    'capitan':        dict(robe=(150, 40, 40), trim=(220, 200, 120), hat=(130, 130, 140), prop='espada', hat_kind='casco'),
    'tabernero':      dict(robe=(150, 100, 60), trim=(240, 230, 210), hat=(90, 60, 40), prop='jarra', hat_kind='pelo', apron=(240, 232, 214)),
    'comerciante':    dict(robe=(46, 94, 58), trim=(244, 196, 48), hat=(156, 184, 154), prop='bolsa', hat_kind='ala', apron=(120, 92, 60)),
    'guia':           dict(robe=(126, 184, 212), trim=(245, 240, 230), hat=(80, 120, 150), prop='baston', hat_kind='ala'),
}


def uid():
    return str(uuid.uuid4())


class Atlas:
    """Textura 64x64 en casillas de 8x8; cada color es una casilla con un poco de ruido."""

    def __init__(self, seed):
        self.img = Image.new('RGBA', (TEX, TEX), (0, 0, 0, 0))
        self.d = ImageDraw.Draw(self.img)
        self.next = 0
        self.rnd = random.Random(seed)
        self.cache = {}

    def _slot(self):
        i = self.next
        self.next += 1
        return (i % (TEX // TILE)) * TILE, (i // (TEX // TILE)) * TILE

    def color(self, rgb, noise=10):
        key = (rgb, noise)
        if key in self.cache:
            return self.cache[key]
        x, y = self._slot()
        for px in range(TILE):
            for py in range(TILE):
                n = self.rnd.randint(-noise, noise)
                self.img.putpixel((x + px, y + py), tuple(max(0, min(255, c + n)) for c in rgb) + (255,))
        self.cache[key] = [x, y, x + TILE, y + TILE]
        return self.cache[key]

    def face(self, skin, hair):
        """Cara: ojos verdes, cejas y boca, con el pelo arriba."""
        x, y = self._slot()
        d = self.d
        for px in range(TILE):
            for py in range(TILE):
                n = self.rnd.randint(-6, 6)
                d.point((x + px, y + py), tuple(max(0, min(255, c + n)) for c in skin) + (255,))
        d.rectangle([x, y, x + 7, y + 1], fill=hair + (255,))
        d.point([(x + 2, y + 3), (x + 5, y + 3)], fill=(255, 255, 255, 255))
        d.point([(x + 2, y + 4), (x + 5, y + 4)], fill=(46, 120, 70, 255))
        d.line([(x + 1, y + 2), (x + 3, y + 2)], fill=tuple(int(c * 0.6) for c in hair) + (255,))
        d.line([(x + 4, y + 2), (x + 6, y + 2)], fill=tuple(int(c * 0.6) for c in hair) + (255,))
        d.line([(x + 3, y + 7), (x + 4, y + 7)], fill=(120, 70, 60, 255))
        return [x, y, x + TILE, y + TILE]

    def data_url(self):
        buf = io.BytesIO()
        self.img.save(buf, 'PNG')
        return 'data:image/png;base64,' + base64.b64encode(buf.getvalue()).decode()


class Model:
    def __init__(self, name):
        self.name = name
        self.elements = []
        self.bones = []   # (nombre, origen, [uuids])

    def bone(self, name, origin):
        b = {'name': name, 'origin': origin, 'children': []}
        self.bones.append(b)
        return b

    def cube(self, bone, name, frm, to, uv, front_uv=None, rotation=None, origin=None):
        faces = {}
        for f in ('north', 'east', 'south', 'west', 'up', 'down'):
            faces[f] = {'uv': list(front_uv if (front_uv and f == FRONT) else uv), 'texture': 0}
        e = {
            'name': name, 'box_uv': False, 'rescale': False, 'locked': False, 'render_order': 'default',
            'allow_mirror_modeling': True, 'from': frm, 'to': to, 'autouv': 0, 'color': 0,
            'origin': origin or bone['origin'], 'faces': faces, 'type': 'cube', 'uuid': uid()
        }
        if rotation:
            e['rotation'] = rotation
        self.elements.append(e)
        bone['children'].append(e['uuid'])
        return e


def build(vid, v):
    a = Atlas(vid)
    skin = a.color(SKIN, 6)
    skin_d = a.color(SKIN_D, 4)
    robe = a.color(v['robe'], 10)
    trim = a.color(v['trim'], 6)
    hat = a.color(v['hat'], 8)
    face = a.face(SKIN, v['hat'])
    m = Model('vendedor-' + vid)

    # Cuerpo: túnica larga (sin piernas a la vista, como los aldeanos) y un cinturón.
    body = m.bone('body', [0, 0, 0])
    m.cube(body, 'tunica', [-4, 0, -3], [4, 20, 3], robe)
    m.cube(body, 'cinturon', [-4.25, 11, -3.25], [4.25, 12.5, 3.25], trim)
    m.cube(body, 'cuello', [-4.25, 19, -3.25], [4.25, 20, 3.25], trim)
    if 'apron' in v:
        ap = a.color(v['apron'], 6)
        m.cube(body, 'delantal', [-3.5, 2, -3.6], [3.5, 18, -3], ap)

    # Cabeza con nariz de aldeano, mirando al frente.
    head = m.bone('head', [0, 20, 0])
    m.cube(head, 'cabeza', [-4, 20, -4], [4, 30, 4], skin, front_uv=face)
    m.cube(head, 'nariz', [-1, 22, -6], [1, 26, -4], skin_d)
    hk = v['hat_kind']
    if hk == 'pelo':
        m.cube(head, 'pelo', [-4.25, 28, -4.25], [4.25, 30.5, 4.25], hat)
        m.cube(head, 'pelo_atras', [-4.25, 23, 3], [4.25, 30.5, 4.25], hat)
    elif hk == 'copa':
        m.cube(head, 'ala', [-5.5, 30, -5.5], [5.5, 30.75, 5.5], hat)
        m.cube(head, 'copa', [-3.5, 30.75, -3.5], [3.5, 36, 3.5], hat)
        m.cube(head, 'cinta', [-3.6, 31, -3.6], [3.6, 32, 3.6], trim)
    elif hk == 'gorro':
        m.cube(head, 'gorro', [-4.5, 29, -4.5], [4.5, 32, 4.5], hat)
        m.cube(head, 'pompon', [-1, 32, -1], [1, 34, 1], trim)
    elif hk == 'capucha':
        m.cube(head, 'capucha', [-4.75, 21, -4.75], [4.75, 31, 4.75], hat)
        m.cube(head, 'cara_hueco', [-4, 22, -5], [4, 29, -4.76], skin, front_uv=face)
    elif hk == 'casco':
        m.cube(head, 'casco', [-4.5, 27, -4.5], [4.5, 31, 4.5], hat)
        m.cube(head, 'cresta', [-0.5, 31, -4], [0.5, 34, 4], trim)
    elif hk == 'ala':
        m.cube(head, 'ala', [-7, 29, -7], [7, 29.75, 7], hat)
        m.cube(head, 'copa', [-4, 29.75, -4], [4, 33, 4], hat)

    # Brazos cruzados delante (como los aldeanos), con las manos a la vista.
    arms = m.bone('arms', [0, 17, -2])
    m.cube(arms, 'brazos', [-6, 13, -5], [6, 17, -2], robe, rotation=[-30, 0, 0], origin=[0, 17, -2])
    m.cube(arms, 'manos', [-2, 13, -5.5], [2, 17, -3.5], skin, rotation=[-30, 0, 0], origin=[0, 17, -2])

    # Objeto del oficio en un hueso propio (se mueve en la animación).
    prop = m.bone('prop', [6, 14, -4])
    p = v['prop']
    wood = a.color((120, 84, 52), 8)
    iron = a.color((190, 190, 196), 8)
    gold = a.color((244, 196, 48), 8)
    if p == 'martillo':
        m.cube(prop, 'mango', [6, 8, -4.5], [7, 18, -3.5], wood)
        m.cube(prop, 'cabeza', [4.5, 17, -5], [8.5, 20, -3], iron)
    elif p == 'espada':
        m.cube(prop, 'hoja', [6, 12, -4.5], [7, 24, -3.5], iron)
        m.cube(prop, 'guarda', [4.5, 11.5, -5], [8.5, 12.5, -3], gold)
        m.cube(prop, 'empuñadura', [6, 9, -4.5], [7, 11.5, -3.5], wood)
    elif p == 'mazo':
        m.cube(prop, 'mango', [6, 9, -4.5], [7, 17, -3.5], wood)
        m.cube(prop, 'cabeza', [4.5, 16, -5], [8.5, 18.5, -3], a.color((96, 64, 40), 6))
    elif p == 'gema':
        m.cube(prop, 'gema', [5, 22, -6], [8, 25, -3], a.color(v['trim'], 4), rotation=[0, 45, 0], origin=[6.5, 23.5, -4.5])
    elif p == 'bolsa':
        m.cube(prop, 'bolsa', [5, 9, -5.5], [9, 13, -2.5], a.color((150, 110, 60), 8))
        m.cube(prop, 'nudo', [6.25, 13, -4.75], [7.75, 14, -3.25], gold)
    elif p == 'cofre':
        m.cube(body, 'cofre', [-3.5, 10, 3], [3.5, 16, 7], a.color((140, 96, 50), 8))
        m.cube(body, 'cierre', [-0.75, 12, 6.9], [0.75, 14, 7.2], gold)
    elif p == 'regalo':
        m.cube(prop, 'caja', [-2.5, 12, -9], [2.5, 16, -5], a.color(v['robe'], 6))
        m.cube(prop, 'lazo', [-0.5, 12, -9.1], [0.5, 16.5, -4.9], trim)
    elif p == 'jarra':
        m.cube(prop, 'jarra', [5, 12, -5.5], [8, 16, -2.5], wood)
        m.cube(prop, 'espuma', [5, 16, -5.5], [8, 17, -2.5], a.color((250, 246, 230), 4))
    elif p == 'baston':
        m.cube(prop, 'baston', [6, 0, -4.5], [7, 24, -3.5], wood)
        m.cube(prop, 'punta', [5.5, 24, -5], [7.5, 26, -3], a.color(v['trim'], 4))

    # Animación de espera: respira, mueve un poco la cabeza y el objeto.
    def kf(bone, channel, t, x, y, z):
        return {'channel': channel, 'data_points': [{'x': str(x), 'y': str(y), 'z': str(z)}], 'uuid': uid(),
                'time': t, 'color': -1, 'interpolation': 'linear'}
    animators = {}
    bone_uuid = {}
    outliner = []
    for b in m.bones:
        bu = uid()
        bone_uuid[b['name']] = bu
        outliner.append({'name': b['name'], 'origin': b['origin'], 'color': 0, 'uuid': bu, 'export': True,
                         'mirror_uv': False, 'isOpen': True, 'locked': False, 'visibility': True, 'autouv': 0,
                         'children': b['children']})
    animators[bone_uuid['head']] = {'name': 'head', 'type': 'bone', 'keyframes': [
        kf('head', 'rotation', 0, 0, 0, 0), kf('head', 'rotation', 1.5, 0, 12, 0), kf('head', 'rotation', 3, 0, 0, 0),
        kf('head', 'rotation', 4.5, 0, -12, 0), kf('head', 'rotation', 6, 0, 0, 0)]}
    animators[bone_uuid['body']] = {'name': 'body', 'type': 'bone', 'keyframes': [
        kf('body', 'scale', 0, 1, 1, 1), kf('body', 'scale', 1.5, 1.01, 1.015, 1.01), kf('body', 'scale', 3, 1, 1, 1),
        kf('body', 'scale', 4.5, 1.01, 1.015, 1.01), kf('body', 'scale', 6, 1, 1, 1)]}
    animators[bone_uuid['prop']] = {'name': 'prop', 'type': 'bone', 'keyframes': [
        kf('prop', 'position', 0, 0, 0, 0), kf('prop', 'position', 3, 0, 0.5, 0), kf('prop', 'position', 6, 0, 0, 0)]}

    return {
        'meta': {'format_version': '4.10', 'model_format': 'free', 'box_uv': False},
        'name': m.name,
        'model_identifier': m.name,
        'visible_box': [1, 2, 0],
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
        'animations': [{
            'uuid': uid(), 'name': 'idle', 'loop': 'loop', 'override': False, 'length': 6, 'snapping': 20,
            'selected': False, 'anim_time_update': '', 'blend_weight': '', 'start_delay': '', 'loop_delay': '',
            'animators': animators
        }]
    }, a.img


def main():
    os.makedirs(OUT, exist_ok=True)
    sheet = Image.new('RGBA', (TEX * len(VENDORS), TEX), (0, 0, 0, 0))
    for i, (vid, v) in enumerate(VENDORS.items()):
        model, img = build(vid, v)
        with open(os.path.join(OUT, f'vendedor-{vid}.bbmodel'), 'w', encoding='utf-8') as f:
            json.dump(model, f, ensure_ascii=False, indent=1)
        sheet.paste(img, (i * TEX, 0))
    sheet.save(os.path.join(OUT, 'texturas.png'))
    print(f'{len(VENDORS)} modelos en {OUT}')


if __name__ == '__main__':
    main()

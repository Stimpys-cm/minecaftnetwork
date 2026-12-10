# Genera templates/proxy/tab/animations.yml (brillo que recorre el logo).
def shimmer(text, base, mid, peak, bold=True, hold=12):
    b = '&l' if bold else ''
    frames = []
    chars = list(text)
    for pos in range(-2, len(chars) + 2):
        out = ''
        for i, ch in enumerate(chars):
            if ch == ' ':
                out += ' '
                continue
            d = abs(i - pos)
            col = peak if d == 0 else mid if d == 1 else base
            out += f'&#{col}{b}{ch}'
        frames.append(out)
    static = ''.join(' ' if ch == ' ' else f'&#{base}{b}{ch}' for ch in chars)
    frames += [static] * hold
    return frames

def block(name, interval, frames):
    lines = [f'{name}:', f'  change-interval: {interval}', '  texts:']
    lines += ["    - '" + f.replace("'", "''") + "'" for f in frames]
    return '\n'.join(lines)

out = ['# Animaciones de TAB para Botanic Network. Úsalas con %animation:<nombre>%.',
       '# change-interval en milisegundos. Generado por tools/lobbygen/tab_animations.py.', '']
out.append(block('logo', 100, shimmer('BOTANIC NETWORK', '7EB8D4', 'B9DDEE', 'FFFFFF')))
out.append('')
out.append(block('sb-title', 110, shimmer('BOTANIC', '7EB8D4', 'B9DDEE', 'FFFFFF', hold=18)))
out.append('')
out.append(block('sb-survival', 110, shimmer('SURVIVAL', '4A8B5C', '8FC79E', 'FFFFFF', hold=18)))
out.append('')
out.append(block('sb-skywars', 110, shimmer('SKYWARS', 'F4C430', 'F9DE86', 'FFFFFF', hold=18)))
out.append('')
out.append(block('links', 4000, [
    '&7Discord: &#7B5EA7discord.gg/botanica',
    '&7Web: &#7EB8D4botanicanetwork.online',
    '&7Tienda: &#F4C430botanicanetwork.online/tienda',
]))
out.append('')
out.append(block('tips', 7000, [
    '&#F4C430☀ &fBienvenido a &#7EB8D4&lBOTANIC NETWORK',
    '&fUsa la &#F4C430brújula &fpara elegir modalidad',
    '&fPrueba el &#7B5EA7tobogán &fy entra al top del parkour',
    '&fReclama tu &#F4C430/recompensa &fcada día y gana &#F4B6C8pétalos',
    '&fCompra &#F4B6C8mascotas&f, sombreros y gadgets con tus pétalos',
    '&fJuega con amigos: &#FF6B8B/amigos &fy &#FF6B8B/party',
    '&fMantén la &#FF6B8Bespada &f3 segundos para el PvP del lobby',
    '&fTu &#F4C430perfil &fy tus &#F4C430cosméticos &festán en la hotbar',
    '&fÚnete al Discord: &#7B5EA7discord.gg/botanica',
]))
out.append('')
print('\n'.join(out))

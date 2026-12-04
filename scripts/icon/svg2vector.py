#!/usr/bin/env python3
"""Converte o ícone do app (SVG) nos drawables do ícone adaptativo do Android.

Entrada: app/src/main/icon/app-icon.svg, com dois grupos: id="background" e id="foreground".
Saída:   app/src/main/res/drawable/ic_launcher_background.xml e ic_launcher_foreground.xml.

Cobre o subconjunto que o ícone usa:
  - <path> (comandos absolutos M L H V C S Q T A Z), <circle>, <rect> (com rx), <polygon>, <g> aninhado;
  - fill e stroke (cor #RGB/#RRGGBB, none ou url(#degradê)), stroke-width, stroke-linecap, stroke-linejoin,
    herdados dos grupos;
  - <linearGradient> e <radialGradient> em userSpaceOnUse ou em porcentagem da caixa da forma;
  - no grupo de topo, transform "translate(a,b) scale(s) translate(c,d)".
Qualquer outra coisa é erro, para nada sumir do ícone em silêncio.
Uso: python3 scripts/icon/svg2vector.py   (prévia: rsvg-convert -w 432 app-icon.svg -o x.png)
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "app/src/main/icon/app-icon.svg"
OUT = ROOT / "app/src/main/res/drawable"
SVG = "{http://www.w3.org/2000/svg}"
ANDROID = "http://schemas.android.com/apk/res/android"
INHERITED = ("fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin")


def tag(el):
    return el.tag.split("}")[-1]


def fmt(v):
    return f"{v:.3f}".rstrip("0").rstrip(".")


def color(c):
    c = c.strip()
    if re.fullmatch(r"#[0-9a-fA-F]{3}", c):
        c = "#" + "".join(ch * 2 for ch in c[1:])
    if not re.fullmatch(r"#[0-9a-fA-F]{6}", c):
        raise SystemExit(f"cor não suportada: {c}")
    return "#FF" + c[1:].upper()


# ---------------------------------------------------------------- formas → pathData + caixa

def nums(s):
    return [float(x) for x in re.findall(r"-?\d*\.?\d+(?:e-?\d+)?", s)]


def path_shape(el):
    d = " ".join(el.get("d").split())
    if re.search(r"[mlhvcsqtab]", d):
        raise SystemExit(f"path com comando relativo (use absolutos): {d[:40]}...")
    # Caixa aproximada pelos pontos (inclui os de controle das curvas: basta para os degradês).
    pts = nums(re.sub(r"[A-Za-z]", " ", d))
    xs, ys = pts[0::2], pts[1::2]
    return d, (min(xs), min(ys), max(xs), max(ys))


def circle_shape(el):
    cx, cy, r = (float(el.get(k)) for k in ("cx", "cy", "r"))
    d = f"M{fmt(cx - r)},{fmt(cy)} A{fmt(r)},{fmt(r)} 0 1,0 {fmt(cx + r)},{fmt(cy)} A{fmt(r)},{fmt(r)} 0 1,0 {fmt(cx - r)},{fmt(cy)} Z"
    return d, (cx - r, cy - r, cx + r, cy + r)


def rect_shape(el):
    x, y, w, h = (float(el.get(k, "0")) for k in ("x", "y", "width", "height"))
    rx = float(el.get("rx", el.get("ry", "0")))
    rx = min(rx, w / 2, h / 2)
    if rx <= 0:
        d = f"M{fmt(x)},{fmt(y)} H{fmt(x + w)} V{fmt(y + h)} H{fmt(x)} Z"
    else:
        r = fmt(rx)
        d = (f"M{fmt(x + rx)},{fmt(y)} H{fmt(x + w - rx)} A{r},{r} 0 0,1 {fmt(x + w)},{fmt(y + rx)} "
             f"V{fmt(y + h - rx)} A{r},{r} 0 0,1 {fmt(x + w - rx)},{fmt(y + h)} H{fmt(x + rx)} "
             f"A{r},{r} 0 0,1 {fmt(x)},{fmt(y + h - rx)} V{fmt(y + rx)} A{r},{r} 0 0,1 {fmt(x + rx)},{fmt(y)} Z")
    return d, (x, y, x + w, y + h)


def polygon_shape(el):
    p = nums(el.get("points"))
    xs, ys = p[0::2], p[1::2]
    d = "M" + " L".join(f"{fmt(a)},{fmt(b)}" for a, b in zip(xs, ys)) + " Z"
    return d, (min(xs), min(ys), max(xs), max(ys))


SHAPES = {"path": path_shape, "circle": circle_shape, "rect": rect_shape, "polygon": polygon_shape}


# ---------------------------------------------------------------- degradês

def gradients(root):
    out = {}
    for g in root.iter():
        t = tag(g)
        if t not in ("linearGradient", "radialGradient"):
            continue
        stops = []
        for s in g:
            if tag(s) != "stop":
                continue
            off = s.get("offset", "0")
            stops.append((float(off[:-1]) / 100 if off.endswith("%") else float(off), color(s.get("stop-color"))))
        out[g.get("id")] = (t, dict(g.attrib), stops)
    return out


def coord(v, lo, size, default):
    v = v if v is not None else default
    if v.endswith("%"):
        return lo + float(v[:-1]) / 100 * size
    return float(v) if v is not None else lo


def gradient_xml(grad, box, ind):
    kind, a, stops = grad
    x0, y0, x1, y1 = box
    w, h = x1 - x0, y1 - y0
    user = a.get("gradientUnits") == "userSpaceOnUse"
    if user:
        cx = lambda v, d: float(v if v is not None else d)
        cy = cx
    else:  # objectBoundingBox (padrão do SVG): frações ou porcentagens da caixa
        def cx(v, d):
            v = v if v is not None else d
            return x0 + (float(v[:-1]) / 100 if v.endswith("%") else float(v)) * w

        def cy(v, d):
            v = v if v is not None else d
            return y0 + (float(v[:-1]) / 100 if v.endswith("%") else float(v)) * h
    if kind == "linearGradient":
        geo = (f'android:type="linear" android:startX="{fmt(cx(a.get("x1"), "0%"))}" android:startY="{fmt(cy(a.get("y1"), "0%"))}" '
               f'android:endX="{fmt(cx(a.get("x2"), "100%"))}" android:endY="{fmt(cy(a.get("y2"), "0%"))}"')
    else:
        r = a.get("r", "50%")
        rad = float(r) if user else (float(r[:-1]) / 100 if r.endswith("%") else float(r)) * max(w, h)
        geo = (f'android:type="radial" android:centerX="{fmt(cx(a.get("cx"), "50%"))}" '
               f'android:centerY="{fmt(cy(a.get("cy"), "50%"))}" android:gradientRadius="{fmt(rad)}"')
    items = "\n".join(f'{ind}        <item android:offset="{fmt(o)}" android:color="{c}" />' for o, c in stops)
    return f"{ind}    <gradient {geo}>\n{items}\n{ind}    </gradient>"


def paint(value, box, grads):
    """(atributo inline, bloco aapt) para um fill/stroke."""
    m = re.fullmatch(r"url\(#(.+)\)", value)
    if m:
        if m.group(1) not in grads:
            raise SystemExit(f"degradê não encontrado: {m.group(1)}")
        return None, grads[m.group(1)]
    return color(value), None


# ---------------------------------------------------------------- conversão

def shape(el, style, grads, ind):
    d, box = SHAPES[tag(el)](el)
    attrs = [f'android:pathData="{d}"']
    blocks = []
    fill = style.get("fill", "#000000")
    if fill != "none":
        c, g = paint(fill, box, grads)
        if c:
            attrs.insert(0, f'android:fillColor="{c}"')
        else:
            blocks.append(f'{ind}    <aapt:attr name="android:fillColor">\n{gradient_xml(g, box, ind + "    ")}\n{ind}    </aapt:attr>')
    stroke = style.get("stroke", "none")
    if stroke != "none":
        c, g = paint(stroke, box, grads)
        if c:
            attrs.append(f'android:strokeColor="{c}"')
        else:
            blocks.append(f'{ind}    <aapt:attr name="android:strokeColor">\n{gradient_xml(g, box, ind + "    ")}\n{ind}    </aapt:attr>')
        attrs.append(f'android:strokeWidth="{style.get("stroke-width", "1")}"')
        if "stroke-linecap" in style:
            attrs.append(f'android:strokeLineCap="{style["stroke-linecap"]}"')
        if "stroke-linejoin" in style:
            attrs.append(f'android:strokeLineJoin="{style["stroke-linejoin"]}"')
    a = " ".join(attrs)
    if not blocks:
        return f"{ind}<path {a} />"
    return f"{ind}<path {a}>\n" + "\n".join(blocks) + f"\n{ind}</path>"


def walk(el, style, grads, ind):
    out = []
    for child in el:
        t = tag(child)
        st = dict(style)
        st.update({k: child.get(k) for k in INHERITED if child.get(k) is not None})
        if t == "g":
            if child.get("transform"):
                raise SystemExit("transform só no grupo de topo (background/foreground)")
            out.extend(walk(child, st, grads, ind))
        elif t in SHAPES:
            out.append(shape(child, st, grads, ind))
        elif t in ("defs", "linearGradient", "radialGradient"):
            continue
        else:
            raise SystemExit(f"elemento não suportado no ícone: <{t}>")
    return out


def group_attrs(g):
    tr = (g.get("transform") or "").strip()
    if not tr:
        return None
    m = re.fullmatch(
        r"translate\(([-\d.]+),\s*([-\d.]+)\)\s*scale\(([-\d.]+)\)\s*translate\(([-\d.]+),\s*([-\d.]+)\)", tr)
    if not m:
        raise SystemExit(f"transform não suportado: {tr}")
    a, b, s, c, d = (float(x) for x in m.groups())
    # translate(a,b) scale(s) translate(c,d) = grupo com pivô (-c,-d), escala s e translação (a+c, b+d).
    return (f'android:pivotX="{fmt(-c)}" android:pivotY="{fmt(-d)}" android:scaleX="{fmt(s)}" android:scaleY="{fmt(s)}" '
            f'android:translateX="{fmt(a + c)}" android:translateY="{fmt(b + d)}"')


def convert(root, gid, grads):
    g = next((e for e in root.iter() if tag(e) == "g" and e.get("id") == gid), None)
    if g is None:
        raise SystemExit(f'grupo id="{gid}" não encontrado')
    attrs = group_attrs(g)
    ind = "        " if attrs else "    "
    style = {k: g.get(k) for k in INHERITED if g.get(k) is not None}
    body = "\n".join(walk(g, style, grads, ind))
    if attrs:
        body = f"    <group {attrs}>\n{body}\n    </group>"
    vb = root.get("viewBox").split()
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Gerado por scripts/icon/svg2vector.py a partir de app/src/main/icon/app-icon.svg: edite o SVG. -->\n"
        f'<vector xmlns:android="{ANDROID}"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="108dp"\n    android:height="108dp"\n'
        f'    android:viewportWidth="{vb[2]}"\n    android:viewportHeight="{vb[3]}">\n'
        f"{body}\n</vector>\n"
    )


def main():
    root = ET.parse(SRC).getroot()
    grads = gradients(root)
    for gid in ("background", "foreground"):
        out = OUT / f"ic_launcher_{gid}.xml"
        out.write_text(convert(root, gid, grads), encoding="utf-8")
        print(f"gerado: {out.relative_to(ROOT)}")


if __name__ == "__main__":
    sys.exit(main())

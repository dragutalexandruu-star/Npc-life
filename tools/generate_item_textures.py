#!/usr/bin/env python3
"""Genera le texture item 16x16 (stile vanilla) della mod NPC Life.

Nessun asset esterno: ogni texture e' una mappa di pixel disegnata qui
sotto (16 righe x 16 caratteri, '.' = trasparente) con la sua palette.
Contorno scuro, luce in alto a sinistra, ombra in basso a destra,
come nelle texture item vanilla.

Uso:
    python3 tools/generate_item_textures.py
    python3 tools/generate_item_textures.py --contact-sheet /tmp/anteprima.png

Le PNG finiscono in:
    src/main/resources/assets/npclife/textures/item/<nome>.png
"""

from __future__ import annotations

import argparse
from pathlib import Path

from PIL import Image, ImageDraw

MOD_ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = (
    MOD_ROOT
    / "src" / "main" / "resources" / "assets" / "npclife"
    / "textures" / "item"
)

SIZE = 16


def rgba(hex_color: str) -> tuple[int, int, int, int]:
    h = hex_color.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), 255)


# ---------------------------------------------------------------------------
# Mappe pixel. Ogni riga deve essere lunga esattamente 16 caratteri.
# ---------------------------------------------------------------------------

TEXTURES: dict[str, tuple[dict[str, str], list[str]]] = {
    # Fiala/boccetta con erbe verdi e tappo di sughero.
    "herbal_remedy": (
        {
            "k": "#22331c",  # contorno
            "c": "#c8a165",  # sughero chiaro
            "C": "#8a6a3b",  # sughero in ombra
            "g": "#b9d9c4",  # vetro
            "w": "#eef7ee",  # riflesso sul vetro
            "H": "#4d9e3f",  # erbe, verde medio
            "h": "#2f6e28",  # erbe, verde scuro
            "l": "#8fd45e",  # foglioline chiare
        },
        [
            "................",
            "......kkkk......",
            ".....kcccck.....",
            ".....kcCCck.....",
            "......kkkk......",
            "......kggk......",
            ".....kgwwgk.....",
            "....kgwwwwgk....",
            "....kgHHHHgk....",
            "...kgHHlhHHgk...",
            "..kgHhhHHlhHgk..",
            "..kgHHlhHhhHgk..",
            "..kggHHHHHHggk..",
            "...kggggggggk...",
            "....kkkkkkkk....",
            "................",
        ],
    ),
    # Libro delle cronache: copertina rosso-marrone, emblema dorato,
    # pagine sul lato destro e segnalibro rosso.
    "chronicle_book": (
        {
            "k": "#33150f",  # contorno
            "B": "#7e2f20",  # copertina
            "b": "#a34a30",  # copertina, luce in alto
            "S": "#571f14",  # dorso
            "G": "#e3b83c",  # emblema dorato
            "g": "#b8891f",  # emblema, ombra
            "w": "#ffe9a3",  # emblema, riflesso
            "p": "#e6d7ae",  # pagine
            "r": "#c22e2e",  # segnalibro
        },
        [
            "................",
            "....kkkkkkkkk...",
            "...kbBBBBBBBkk..",
            "...kSBBBBBBBkpk.",
            "...kSBBBkBBBkpk.",
            "...kSBkGGGkBkpk.",
            "...kSBGgwgGBkpk.",
            "...kSBGgkgGBkpk.",
            "...kSBkGGGkBkpk.",
            "...kSBBBkBBBkpk.",
            "...kSBBBBBBBkpk.",
            "...kSBBBBBBBkpk.",
            "...kSBBBBrrrkpk.",
            "...kSBBBBrrrkpk.",
            "....kkkkkrrrkk..",
            ".........r.r....",
        ],
    ),
    # Trottola di legno colorata: strisce rosse, gialle e blu, punta metallica.
    "toy_top": (
        {
            "k": "#2e1c10",  # contorno
            "o": "#c98d4e",  # legno chiaro (bordi)
            "s": "#8a5a2b",  # legno scuro (perno)
            "R": "#c93b30",  # striscia rossa
            "r": "#8f261d",  # rossa in ombra
            "Y": "#eec33c",  # striscia gialla
            "B": "#3a6fc4",  # striscia blu
            "w": "#ffffff",  # riflesso
            "m": "#9aa3ab",  # punta metallica
        },
        [
            "................",
            ".......kk.......",
            "......kook......",
            "......kssk......",
            ".......kk.......",
            ".....kkkkkk.....",
            "....kRRYYBBk....",
            "...kRRRYYBBBk...",
            "..kwRRRYYBBBrk..",
            "..kRRRRYYBBBrk..",
            "...kRRRYYBBrk...",
            "....kRRYYBBk....",
            ".....kRYYBk.....",
            "......kYYk......",
            ".......mm.......",
            ".......kk.......",
        ],
    ),
    # Stendardo della cultura: asta con pomo dorato, drappo rosso con
    # emblema dorato, fascia blu e frange in basso.
    "culture_banner": (
        {
            "k": "#3a2413",  # contorno / asta
            "o": "#8a5a2b",  # traversa di legno
            "G": "#e3b83c",  # pomo ed emblema dorati
            "g": "#b8891f",  # dorato in ombra
            "R": "#b03030",  # drappo rosso
            "w": "#f2d38a",  # riflesso emblema
            "B": "#33549e",  # fascia blu
        },
        [
            "....kk..........",
            "...kGGk.........",
            "....kk..........",
            "..kooooooooook..",
            "....kRwwRRRRRk..",
            "....kRRRRRRRRk..",
            "....kRRkGGkRRk..",
            "....kRRGwwGRRk..",
            "....kRRkGGkRRk..",
            "....kRRRRRRRRk..",
            "....kBBBBBBBBk..",
            "....kB.B.B.B....",
            "....k...........",
            "....k...........",
            "....k...........",
            "...kkk..........",
        ],
    ),
    # Cassetta degli attrezzi del genio: maniglia metallica, coperchio
    # rosso, chiusura e borchie in ottone.
    "genius_toolkit": (
        {
            "k": "#2b140d",  # contorno
            "m": "#9aa3ab",  # maniglia metallica
            "T": "#b03a2e",  # coperchio
            "t": "#7e271e",  # coperchio in ombra
            "B": "#8c2b21",  # corpo
            "b": "#5f1c14",  # corpo, ombra in basso
            "d": "#6e2118",  # scanalature laterali
            "G": "#e3b83c",  # chiusura e borchie in ottone
            "w": "#f0a08e",  # riflesso
        },
        [
            "................",
            ".....kmmmmk.....",
            "....km....mk....",
            "....km....mk....",
            "...kkkkkkkkkk...",
            "..kGTTTTTTTTGk..",
            "..kwwTTTTTTttk..",
            "..kkkkkkkkkkkk..",
            "..kBdBBGGBBdBk..",
            "..kBdBBGGBBdBk..",
            "..kBdBBkkBBdBk..",
            "..kGdBBBBBBdGk..",
            "..kbbbbbbbbbbk..",
            "...kkkkkkkkkk...",
            "................",
            "................",
        ],
    ),
    # Contratto commerciale: pergamena arrotolata, righe di testo e
    # sigillo di ceralacca rossa con nastrini.
    "trade_contract": (
        {
            "k": "#4a3a22",  # contorno
            "P": "#e8d8a8",  # pergamena
            "p": "#c9b078",  # pergamena in ombra (rotoli)
            "t": "#8a7a52",  # testo
            "R": "#b03030",  # sigillo di ceralacca
            "r": "#8c2424",  # nastrini sotto il sigillo
            "w": "#e88a7a",  # riflesso sul sigillo
        },
        [
            "................",
            "...kkkkkkkkkk...",
            "..kpPPPPPPPPpk..",
            "...kkkkkkkkkk...",
            "...kPPPPPPPPk...",
            "...kPttttttPk...",
            "...kPPPPPPPPk...",
            "...kPttttPPPk...",
            "...kPPPPPPPPk...",
            "...kPttttttPk...",
            "...kPttPPPPPk...",
            "...kPPPPkRRRk...",
            "...kPPPPRwwRk...",
            "...kPPPPkRRRk...",
            "..kpPPPPPrrPpk..",
            "...kkkkkkkkkk...",
        ],
    ),
    # Zaino da viaggio: cuoio marrone, patta, cinghie e rotolo in cima.
    # Lo portano sulle spalle i gruppi che commerciano tra biomi.
    "backpack": (
        {
            "k": "#33200f",  # contorno
            "L": "#9a6a38",  # cuoio chiaro
            "l": "#7a5228",  # cuoio in ombra
            "F": "#6e4a22",  # patta
            "S": "#4a3018",  # cinghie
            "B": "#b8a888",  # fibbia/rotolo chiaro
            "R": "#a03a30",  # rotolo rosso in cima
            "r": "#7e2a22",  # rotolo in ombra
        },
        [
            "................",
            "....kkkkkkkk....",
            "...kRRRRRRrrk...",
            "...kRRRRRRrrk...",
            "....kkkkkkkk....",
            "...kkFFFFFFkk...",
            "..kFFLLLLLLFFk..",
            "..kFLLSSSSLLFk..",
            "..kFLLSBBSLLFk..",
            "..kFLLSSSSLLFk..",
            "..kLLLLLLLLlLk..",
            "..kLSLLLLLLSlk..",
            "..kLSLLLLLLSlk..",
            "..kLLLLLLLLllk..",
            "...kkkkkkkkkk...",
            "................",
        ],
    ),
}

# Monete "lume": stessa forma, tre metalli. Anello interno inciso,
# centro chiaro, riflesso in alto a sinistra, ombra in basso a destra.
COIN_MAP = [
    "................",
    "......kkkk......",
    "....kkCCCCkk....",
    "..kkCCwwCCCCkk..",
    ".kCCwwCCCCCCCck.",
    ".kCCCCddddCCCck.",
    ".kCCCdkCCkdCCck.",
    ".kCCdkCwwCkdCck.",
    ".kCCdkCwwCkdCck.",
    ".kCCCdkCCkdCCck.",
    ".kCCCCddddcccck.",
    "..kCCCCCCCCCck..",
    "...kkcccccckk...",
    ".....kkkkkk.....",
    "................",
    "................",
]

COIN_PALETTES = {
    "copper_lume": {
        "k": "#4a2a18",
        "C": "#c97b4a",
        "c": "#8f4f2a",
        "d": "#a55f35",
        "w": "#f2c49b",
    },
    "silver_lume": {
        "k": "#3d454d",
        "C": "#cfd6dd",
        "c": "#8d99a5",
        "d": "#a7b2bc",
        "w": "#ffffff",
    },
    "gold_lume": {
        "k": "#5c430c",
        "C": "#f2c53d",
        "c": "#c08f1a",
        "d": "#d9a92b",
        "w": "#fff0a8",
    },
}

for _name, _palette in COIN_PALETTES.items():
    TEXTURES[_name] = (_palette, COIN_MAP)


def build_image(palette: dict[str, str], rows: list[str]) -> Image.Image:
    if len(rows) != SIZE:
        raise ValueError(f"servono {SIZE} righe, trovate {len(rows)}")
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()
    for y, row in enumerate(rows):
        if len(row) != SIZE:
            raise ValueError(f"riga {y} lunga {len(row)} invece di {SIZE}: {row!r}")
        for x, ch in enumerate(row):
            if ch == ".":
                continue
            if ch not in palette:
                raise ValueError(f"carattere {ch!r} senza colore in palette (riga {y})")
            px[x, y] = rgba(palette[ch])
    return img


def contact_sheet(images: dict[str, Image.Image], path: Path, scale: int = 12) -> None:
    """Anteprima ingrandita su scacchiera (per vedere la trasparenza)."""
    names = list(images)
    cols = 3
    rows = (len(names) + cols - 1) // cols
    cell = SIZE * scale
    label_h = 22
    pad = 12
    width = cols * cell + (cols + 1) * pad
    height = rows * (cell + label_h) + (rows + 1) * pad
    sheet = Image.new("RGB", (width, height), (38, 38, 42))
    draw = ImageDraw.Draw(sheet)
    for i, name in enumerate(names):
        cx = pad + (i % cols) * (cell + pad)
        cy = pad + (i // cols) * (cell + label_h + pad)
        # scacchiera
        step = scale
        for yy in range(SIZE):
            for xx in range(SIZE):
                tone = (120, 120, 120) if (xx + yy) % 2 == 0 else (88, 88, 88)
                draw.rectangle(
                    [cx + xx * step, cy + yy * step,
                     cx + (xx + 1) * step - 1, cy + (yy + 1) * step - 1],
                    fill=tone,
                )
        big = images[name].resize((cell, cell), Image.NEAREST)
        sheet.paste(big, (cx, cy), big)
        draw.text((cx + 2, cy + cell + 5), name, fill=(235, 235, 235))
    sheet.save(path)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--contact-sheet",
        type=Path,
        default=None,
        help="se dato, salva anche un'anteprima ingrandita a questo percorso",
    )
    args = parser.parse_args()

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    images: dict[str, Image.Image] = {}
    for name, (palette, rows) in TEXTURES.items():
        img = build_image(palette, rows)
        out = OUT_DIR / f"{name}.png"
        img.save(out, optimize=True)
        images[name] = img
        print(f"{out.relative_to(MOD_ROOT)}  {img.size[0]}x{img.size[1]} {img.mode}")

    if args.contact_sheet is not None:
        contact_sheet(images, args.contact_sheet)
        print(f"anteprima: {args.contact_sheet}")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""
Generator teł pogodowych (zad. 3.5) — narzędzie deweloperskie, uruchamiane ręcznie, NIE część aplikacji.

Tworzy ilustracje przez API kie.ai (domyślnie model `z-image` — Tongyi-MAI Z-Image, Apache-2.0, 9:16), zapisuje
surowe obrazy do tools/backgrounds/raw/<model>/ (poza gitem) i — z --install — WebP do
app/src/main/res/drawable-nodpi/bg_<kategoria>_<day|night>.webp.
Wbudowane tła publicznej wersji pochodzą z `z-image` (jawna licencja otwarta, zob. ASSETS-LICENSE.md); dawny model
`nano-banana-2-lite` (raw/ bez podkatalogu modelu) został tylko do porównań — kie.ai nie określa licencji jego wyników.
Każde wywołanie dopisuje prompt, model, datę, taskId i koszt do tools/backgrounds/manifest.json (odtwarzalność).

Klucz: plik .kei_api_key w katalogu głównym repo (w .gitignore) albo zmienna KIE_API_KEY. Klucz nigdy nie jest
wypisywany ani zapisywany poza tymi miejscami.

Przykłady:
  python tools/backgrounds/generate.py --only overcast_night snow_day      # próbki do akceptacji stylu
  python tools/backgrounds/generate.py --all --install                     # pełny zestaw do aplikacji
  python tools/backgrounds/generate.py --install-only                      # tylko konwersja raw → WebP
  python tools/backgrounds/generate.py --all --style city --model z-image  # styl „city” modelem z-image
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import sys
import time
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
RAW = HERE / "raw"
PACKS = HERE / "packs"
MANIFEST = HERE / "manifest.json"
RES = ROOT / "app" / "src" / "main" / "res" / "drawable-nodpi"
API = "https://api.kie.ai/api/v1"
DEFAULT_MODEL = "z-image"
LEGACY_MODEL = "nano-banana-2-lite"
SUPPORTED_MODELS = (DEFAULT_MODEL, LEGACY_MODEL)

COMMON = (
    "Mobile weather app background, portrait 9:16. "
    "The upper two thirds is a clean, smooth, empty sky; the bottom is darker. "
)
# „(text will be overlaid)” dało w jednym obrazie narysowany zegar „9:16” — model traktował to jako polecenie.
# Wcześniejsza lista zakazów („no text, no logos, no watermark…”) dawała w części obrazów pikselową mozaikę
# na niebie (zamazany „znak wodny”) — opisy stylów są pozytywne.
STYLES: dict[str, str] = {
    # Styl 1 (domyślny, zestaw w aplikacji od 2026-11-25): malarski krajobraz.
    "painterly": COMMON + "Calm atmospheric landscape illustration, soft muted palette, smooth gradients, subtle film grain, "
                 "painterly digital art, low detail. Generic Central European lowland scenery: open fields, a line of trees, "
                 "gentle distant hills. Only nature: sky, fields and trees. ",
    "photo": COMMON + "Realistic landscape photograph, natural colours, shallow depth, wide angle, gentle haze. "
             "Generic Central European countryside: meadows, a tree line and soft hills. Only nature. ",
    "minimal": COMMON + "Minimalist flat vector landscape, a few layered hill silhouettes, smooth colour gradients, "
               "geometric simplicity, no fine detail. ",
    "city": COMMON + "Calm atmospheric illustration of a generic Central European city skyline seen from a distance: "
            "low roofs, a church tower and modern blocks as simple silhouettes along the bottom, soft painterly style. ",
}
STYLE = STYLES["painterly"]

SCENES: dict[str, dict[str, str]] = {
    "clear": {
        "day": "Clear deep-blue sky, bright low sun near the top corner, crisp clean daylight.",
        "night": "Clear starry night sky, thin crescent moon, deep navy and indigo tones.",
    },
    "partly_cloudy": {
        "day": "Blue sky with a few scattered soft cumulus clouds, sunlight breaking through.",
        "night": "Moonlit night with scattered soft clouds lit by the moon, navy tones.",
    },
    "overcast": {
        "day": "Uniform soft grey overcast sky, flat diffuse light, muted colours.",
        "night": "Dark overcast night, heavy low clouds faintly lit from below, charcoal and slate tones.",
    },
    "fog": {
        "day": "Dense fog, rows of trees fading into pale mist, very low contrast.",
        "night": "Foggy night, dark trees dissolving into grey-blue mist, faint diffuse glow.",
    },
    "drizzle": {
        "day": "Light drizzle, damp air, soft grey sky, very fine rain, wet field.",
        "night": "Night drizzle, fine rain visible in a faint glow, dark blue-grey tones.",
    },
    "rain": {
        "day": "Steady rain from dark grey clouds, visible rain streaks, puddles reflecting the sky.",
        "night": "Rainy night, dark clouds, rain streaks catching faint light, wet reflections.",
    },
    "freezing_precip": {
        "day": "Freezing rain, ice-glazed branches and grass, cold blue-grey light.",
        "night": "Icy night, frozen glazed branches glinting, cold dark blue tones.",
    },
    "snow": {
        "day": "Gentle snowfall, snow-covered fields and trees, soft white and pale blue tones.",
        "night": "Snowy night, falling snowflakes, snow-covered fields under a dark blue sky.",
    },
    "thunderstorm": {
        "day": "Dramatic thunderstorm, towering dark cumulonimbus, a distant lightning bolt, heavy rain curtain.",
        "night": "Night thunderstorm, dark sky, a bright distant lightning bolt illuminating the clouds.",
    },
}

ALL_NAMES = [f"{cat}_{tod}" for cat in SCENES for tod in ("day", "night")]


def api_key() -> str:
    key = os.environ.get("KIE_API_KEY") or (ROOT / ".kei_api_key").read_text(encoding="utf-8").strip()
    if not key:
        sys.exit("Brak klucza kie.ai (.kei_api_key lub KIE_API_KEY).")
    return key


def call(method: str, path: str, key: str, body: dict | None = None) -> dict:
    req = urllib.request.Request(
        API + path,
        data=json.dumps(body).encode() if body is not None else None,
        method=method,
        headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=60) as r:
        payload = json.loads(r.read().decode())
    # kie.ai zwraca błędy jako HTTP 200 z innym "code" w treści.
    if payload.get("code") != 200:
        raise RuntimeError(f"kie.ai {path}: code={payload.get('code')} msg={payload.get('msg')}")
    return payload["data"]


# Z-Image słabiej trzyma się końca promptu i fraza „mobile app background” dawała czarne zaokrąglone rogi
# (rysował ekran telefonu) — dla niego scena idzie pierwsza, bez wzmianki o aplikacji, z jawną porą dnia.
Z_FRAME = (
    "Full-bleed vertical image without border or frame. The upper two thirds is a calm, smooth, empty sky; "
    "the ground at the bottom is darker. "
)
Z_TIME = {"day": "Daytime. ", "night": "Night time, dark sky, low light. "}
# Z-Image domyślnie daje fotografię — style ilustracyjne wymagają jawnego „digital painting, not a photograph”.
Z_STYLE_LEAD = {
    "painterly": "Digital painting illustration with soft visible brush strokes, not a photograph. ",
    "minimal": "Flat vector illustration, not a photograph. ",
    "city": "Digital painting illustration, not a photograph. ",
    "photo": "",
}


def slugify(text: str) -> str:
    cleaned = re.sub(r"[^A-Za-z0-9._-]+", "_", text.strip().lower()).strip("._")
    return cleaned[:48] or "city"


def city_style_body(style: str, place: str) -> str:
    if style == "photo":
        return (
            f"Realistic landscape photograph of the recognizable skyline and landmarks of {place} "
            "seen from a distance along the bottom third, natural colours, shallow depth, wide angle, gentle haze."
        )
    if style == "minimal":
        return (
            f"Minimalist flat vector skyline of {place} along the bottom third: "
            "clean layered silhouettes of its characteristic architecture, smooth colour gradients, geometric simplicity."
        )
    if style == "city":
        return (
            f"Calm atmospheric illustration of the recognizable city skyline of {place} seen from a distance along the bottom third: "
            "characteristic roofs, towers and landmarks as soft painterly silhouettes."
        )
    return (
        f"Calm atmospheric landscape illustration of {place} and its characteristic skyline seen from a distance along the bottom third, "
        "soft muted palette, smooth gradients, subtle film grain, painterly digital art."
    )


def prompt_for(name: str, style: str = "painterly", model: str = DEFAULT_MODEL, city: str | None = None) -> str:
    cat, tod = name.rsplit("_", 1)
    if city:
        return Z_STYLE_LEAD[style] + Z_TIME[tod] + SCENES[cat][tod] + " " + Z_FRAME + city_style_body(style, city)
    if model == LEGACY_MODEL:
        return STYLES[style] + SCENES[cat][tod]
    return Z_STYLE_LEAD[style] + Z_TIME[tod] + SCENES[cat][tod] + " " + Z_FRAME + STYLES[style].removeprefix(COMMON)


def raw_dir(style: str, model: str, city: str | None = None) -> Path:
    base = RAW if model == LEGACY_MODEL else RAW / model
    if city:
        return base / "cities" / slugify(city) / style
    return base if style == "painterly" else base / style


def generate(name: str, key: str, style: str = "painterly", model: str = DEFAULT_MODEL, city: str | None = None) -> dict:
    prompt = prompt_for(name, style, model, city=city)
    task = call("POST", "/jobs/createTask", key, {"model": model, "input": {"prompt": prompt, "aspect_ratio": "9:16"}})
    task_id = task["taskId"]
    delay = 3.0
    for _ in range(60):
        time.sleep(delay)
        info = call("GET", f"/jobs/recordInfo?taskId={task_id}", key)
        state = info.get("state")
        if state == "success":
            url = json.loads(info["resultJson"])["resultUrls"][0]
            folder = raw_dir(style, model, city=city)
            folder.mkdir(parents=True, exist_ok=True)
            ext = ".png" if url.lower().split("?")[0].endswith(".png") else ".jpg"
            out = folder / f"{name}{ext}"
            urllib.request.urlretrieve(url, out)
            return {
                "name": name, "style": style, "model": model, "prompt": prompt, "taskId": task_id,
                "credits": info.get("creditsConsumed"), "date": dt.date.today().isoformat(), "raw": out.name,
            }
        if state == "fail":
            raise RuntimeError(f"{name}: generowanie nieudane ({info.get('failCode')}: {info.get('failMsg')})")
        delay = min(delay * 1.4, 10.0)
    raise TimeoutError(f"{name}: brak wyniku po kilku minutach (taskId {task_id})")


def convert_pair(src: Path, dst: Path) -> tuple[Path, Path]:
    from PIL import Image  # tylko do konwersji; nie jest zależnością aplikacji

    im = Image.open(src).convert("RGB")
    if im.height > 1440:
        im = im.resize((round(im.width * 1440 / im.height), 1440), Image.LANCZOS)
    dst.parent.mkdir(parents=True, exist_ok=True)
    im.save(dst, "WEBP", quality=80, method=6)
    crop_h = round(im.width / 1.6)
    bottom = round(im.height * 0.94)
    wide = im.crop((0, max(0, bottom - crop_h), im.width, bottom))
    wide_dst = dst.with_name(dst.stem + "_w.webp")
    wide.save(wide_dst, "WEBP", quality=80, method=6)
    return dst, wide_dst


def install(names: list[str], style: str = "painterly", model: str = DEFAULT_MODEL) -> None:
    RES.mkdir(parents=True, exist_ok=True)
    for name in names:
        src = next((raw_dir(style, model) / f"{name}{e}" for e in (".png", ".jpg") if (raw_dir(style, model) / f"{name}{e}").exists()), None)
        if src is None:
            print(f"pomijam {name}: brak surowego obrazu w {raw_dir(style, model)}")
            continue
        dst = RES / (f"bg_{name}.webp" if style == "painterly" else f"bg_{style}_{name}.webp")
        dst, wide_dst = convert_pair(src, dst)
        print(f"{dst.relative_to(ROOT)}  {dst.stat().st_size // 1024} KB (+ kadr {wide_dst.stat().st_size // 1024} KB)")


def pack_zip(names: list[str], style: str, model: str, city: str | None, out_path: Path | None) -> Path:
    """Pakuje przekonwertowane obrazy WebP + kadry `*_w.webp` + `manifest.json` do paczki ZIP zgodnej z aplikacją."""
    import tempfile

    src_folder = raw_dir(style, model, city=city)
    slug = slugify(city) if city else "global"
    target = out_path if out_path is not None else (PACKS / f"pogodnik-tla-{slug}-{style}.zip")
    target.parent.mkdir(parents=True, exist_ok=True)
    scenes_meta: dict[str, dict] = {}
    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        written: list[Path] = []
        for name in names:
            src = next((src_folder / f"{name}{e}" for e in (".png", ".jpg", ".webp") if (src_folder / f"{name}{e}").exists()), None)
            if src is None:
                continue
            dst, wide_dst = convert_pair(src, tmp_dir / f"bg_{name}.webp")
            written.extend([dst, wide_dst])
            scenes_meta[name] = {"model": model, "dateIso": dt.date.today().isoformat()}
        if not written:
            sys.exit(f"Brak obrazów źródłowych do spakowania w {src_folder}")
        manifest = {
            "cityId": slug,
            "cityName": city or style,
            "style": style,
            "pack": "FULL_18" if len(scenes_meta) > 6 else "BASIC_6",
            "updatedAtEpochMillis": int(time.time() * 1000),
            "scenes": scenes_meta,
        }
        manifest_path = tmp_dir / "manifest.json"
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
        with zipfile.ZipFile(target, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            zf.write(manifest_path, "manifest.json")
            for p in written:
                zf.write(p, p.name)
    print(f"Paczka ZIP: {target} ({len(scenes_meta)} scen, {target.stat().st_size // 1024} KB)")
    return target


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", nargs="*", default=[], help=f"nazwy z: {', '.join(ALL_NAMES)}")
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--install", action="store_true", help="po wygenerowaniu skonwertuj do WebP w res/drawable-nodpi")
    ap.add_argument("--install-only", action="store_true")
    ap.add_argument("--style", default="painterly", choices=sorted(STYLES), help="styl ilustracji (zad. 3.7)")
    ap.add_argument("--model", default=DEFAULT_MODEL, choices=SUPPORTED_MODELS, help="model kie.ai")
    ap.add_argument("--city", default=None, help="nazwa miasta dla teł na zamówienie (np. 'Kraków, Poland')")
    ap.add_argument("--pack", nargs="?", const="", default=None, help="spakuj WebP + manifest.json do paczki .zip")
    args = ap.parse_args()

    names = ALL_NAMES if args.all else args.only
    unknown = [n for n in names if n not in ALL_NAMES]
    if unknown:
        sys.exit(f"Nieznane nazwy: {unknown}")
    if args.install_only:
        selected = names or ALL_NAMES
        if args.pack is not None:
            pack_zip(selected, args.style, args.model, args.city, Path(args.pack) if args.pack else None)
        else:
            install(selected, args.style, args.model)
        return
    if not names:
        sys.exit("Podaj --only <nazwy> albo --all.")

    key = api_key()
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8")) if MANIFEST.exists() else {"images": {}}
    print(f"Kredyty przed: {call('GET', '/chat/credit', key)}")
    for name in names:
        entry = generate(name, key, args.style, args.model, city=args.city)
        if not args.city:
            style_key = name if args.style == "painterly" else f"{args.style}:{name}"
            manifest["images"][style_key if args.model == LEGACY_MODEL else f"{args.model}/{style_key}"] = entry
            MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"OK {name} ({entry['credits']} kr.)")
    print(f"Kredyty po: {call('GET', '/chat/credit', key)}")
    if args.install and not args.city:
        install(names, args.style, args.model)
    if args.pack is not None:
        pack_zip(names, args.style, args.model, args.city, Path(args.pack) if args.pack else None)


if __name__ == "__main__":
    main()

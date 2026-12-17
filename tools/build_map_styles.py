"""Generates the ViceNav Day / Night MapLibre styles (OpenFreeMap, OpenMapTiles schema).

Run from the repository root:
    python tools/build_map_styles.py

Writes app/src/main/assets/themes/vice_day/style.json and vice_night/style.json.
Both styles share the same layer structure; only the palettes and building settings differ.

Labels follow a Google Maps-like hierarchy: cities -> towns -> villages -> suburbs/quarters ->
neighbourhoods, and highways -> primary -> secondary/tertiary -> minor streets. Each layer has
its own minzoom so names appear progressively while zooming in; layers added later win symbol
collisions, so the most important names stay on screen.
"""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
THEMES_DIR = ROOT / "app" / "src" / "main" / "assets" / "themes"

DAY = {
    "id": "vice_day",
    "name": "ViceNav Day",
    "background": "#969490",
    "blocks": "#8E8D8A",
    "civic": "#8A8986",
    "park": "#61806C",
    "park_opacity": 0.92,
    "sand": "#D2C6A5",
    "water": "#3B9CB8",
    "water_shore": "#5CC3CF",
    "water_shore_opacity": 0.55,
    "waterway": "#3B93AC",
    "road_major": "#CECBC6",
    "road_secondary": "#BDBAB4",
    "road_minor": "#AEABA5",
    "road_service": "#A3A09B",
    "rail": "#7E7D7A",
    "aeroway": "#A6A39E",
    "building": "#A4B2BE",
    "building_opacity": 0.5,
    "building_max_height": 16,
    "building_height_scale": 0.45,
    "label": "#5E5D5A",
    "label_halo": "#CECBC6",
    "place_label": "#383734",
    "light_intensity": 0.22,
}

NIGHT = {
    "id": "vice_night",
    "name": "ViceNav Night",
    "background": "#101622",
    "blocks": "#151D2B",
    "civic": "#141B28",
    "park": "#17282A",
    "park_opacity": 0.95,
    "sand": "#1A2230",
    "water": "#0F4A5E",
    "water_shore": "#1F8597",
    "water_shore_opacity": 0.45,
    "waterway": "#145A70",
    "road_major": "#4D5564",
    "road_secondary": "#3E4552",
    "road_minor": "#333A46",
    "road_service": "#2A313C",
    "rail": "#2A313C",
    "aeroway": "#232B38",
    "building": "#1C2434",
    "building_opacity": 0.55,
    "building_max_height": 8,
    "building_height_scale": 0.3,
    "label": "#8B93A1",
    "label_halo": "#101622",
    "place_label": "#CBD2DE",
    "light_intensity": 0.12,
}

LINES = ["match", ["geometry-type"], ["LineString", "MultiLineString"], True, False]
POLYGONS = ["match", ["geometry-type"], ["Polygon", "MultiPolygon"], True, False]
TUNNEL_OPACITY = ["case", ["==", ["get", "brunnel"], "tunnel"], 0.45, 1]


def width(*stops):
    """Exponential zoom -> line width ramp."""
    expression = ["interpolate", ["exponential", 1.5], ["zoom"]]
    for zoom, value in stops:
        expression += [zoom, value]
    return expression


def zoom_ramp(stops):
    """Linear zoom -> value ramp (font sizes of labels)."""
    expression = ["interpolate", ["linear"], ["zoom"]]
    for zoom, value in stops:
        expression += [zoom, value]
    return expression


def class_sort(classes):
    """Sort key that keeps the classes in the given order (0 = highest priority)."""
    args = []
    for index, name in enumerate(classes):
        args += [name, index]
    args.append(len(classes))
    return ["match", ["get", "class"], *args]


def road(layer_id, classes, color, widths, minzoom, extra_filter=None):
    conditions = [LINES, ["match", ["get", "class"], classes, True, False]]
    if extra_filter is not None:
        conditions.append(extra_filter)
    return {
        "id": layer_id,
        "type": "line",
        "source": "openmaptiles",
        "source-layer": "transportation",
        "minzoom": minzoom,
        "filter": ["all", *conditions],
        "layout": {"line-cap": "round", "line-join": "round"},
        "paint": {
            "line-color": color,
            "line-width": width(*widths),
            "line-opacity": TUNNEL_OPACITY,
        },
    }


def road_label(layer_id, classes, color, halo, sizes, minzoom, spacing, opacity):
    return {
        "id": layer_id,
        "type": "symbol",
        "source": "openmaptiles",
        "source-layer": "transportation_name",
        "minzoom": minzoom,
        "filter": ["all", LINES, ["match", ["get", "class"], classes, True, False]],
        "layout": {
            "symbol-placement": "line",
            "symbol-spacing": spacing,
            "text-field": ["coalesce", ["get", "name"], ["get", "name:latin"], ["get", "ref"]],
            "text-font": ["Noto Sans Regular"],
            "text-size": zoom_ramp(sizes),
            "text-rotation-alignment": "map",
            "text-pitch-alignment": "viewport",
            "text-max-angle": 30,
            "text-padding": 4,
            "symbol-sort-key": class_sort(classes),
        },
        "paint": {
            "text-color": color,
            "text-halo-color": halo,
            "text-halo-width": 1.3,
            "text-opacity": opacity,
        },
    }


def place_label(layer_id, classes, color, halo, sizes, minzoom, font, halo_width, opacity,
                uppercase=False, letter_spacing=None, padding=4):
    layout = {
        "text-field": ["coalesce", ["get", "name"], ["get", "name:latin"]],
        "text-font": [font],
        "text-size": zoom_ramp(sizes),
        "text-max-width": 8,
        "text-anchor": "center",
        "text-padding": padding,
        "text-allow-overlap": False,
        "text-ignore-placement": False,
        "symbol-sort-key": ["coalesce", ["get", "rank"], 99],
    }
    if uppercase:
        layout["text-transform"] = "uppercase"
    if letter_spacing is not None:
        layout["text-letter-spacing"] = letter_spacing
    return {
        "id": layer_id,
        "type": "symbol",
        "source": "openmaptiles",
        "source-layer": "place",
        "minzoom": minzoom,
        "filter": ["match", ["get", "class"], classes, True, False],
        "layout": layout,
        "paint": {
            "text-color": color,
            "text-halo-color": halo,
            "text-halo-width": halo_width,
            "text-opacity": opacity,
        },
    }


def label_layers(p):
    """Label layers, low priority first: later layers win symbol collisions."""
    road_color = p["label"]
    place_color = p["place_label"]
    halo = p["label_halo"]
    return [
        # --- Streets: minor roads appear last, highways first.
        road_label("road_label_minor", ["minor"], road_color, halo,
                   [(15.0, 9.5), (17.0, 11.0), (18.5, 12.0)], 15.0, 260, 0.78),
        road_label("road_label_medium", ["secondary", "tertiary"], road_color, halo,
                   [(13.0, 9.5), (15.0, 10.5), (17.0, 12.0), (18.5, 13.0)], 13.0, 380, 0.85),
        road_label("road_label_major", ["motorway", "trunk", "primary"], road_color, halo,
                   [(11.0, 10.0), (13.0, 10.8), (15.0, 11.8), (17.0, 13.0), (18.5, 14.0)], 11.0, 480, 0.9),
        # --- Places: neighbourhoods first, then villages, towns and cities on top.
        place_label("place_neighbourhood", ["neighbourhood", "hamlet", "isolated_dwelling"],
                    road_color, halo, [(13.0, 9.5), (15.0, 10.5), (17.0, 11.5), (18.5, 12.5)], 13.0,
                    "Noto Sans Regular", 1.4, 0.82, letter_spacing=0.04),
        place_label("place_suburb", ["suburb", "quarter"], road_color, halo,
                    [(11.0, 9.5), (13.0, 10.5), (15.0, 12.0), (17.0, 13.5), (18.5, 14.5)], 11.0,
                    "Noto Sans Regular", 1.4, 0.8, uppercase=True, letter_spacing=0.1),
        place_label("place_village", ["village"], place_color, halo,
                    [(10.0, 9.5), (12.0, 10.5), (14.0, 12.0), (16.5, 14.0)], 10.0,
                    "Noto Sans Regular", 1.6, 0.95),
        place_label("place_town", ["town"], place_color, halo,
                    [(7.5, 10.0), (10.0, 12.0), (13.0, 14.5), (16.0, 17.0)], 7.5,
                    "Noto Sans Bold", 1.8, 1.0, padding=6),
        place_label("place_city", ["city"], place_color, halo,
                    [(4.0, 11.0), (7.0, 13.5), (10.0, 16.0), (13.0, 19.0), (16.0, 21.0)], 4.0,
                    "Noto Sans Bold", 2.0, 1.0, padding=6),
    ]


def build(p):
    max_h = p["building_max_height"]
    scale = p["building_height_scale"]
    raw_height = ["coalesce", ["get", "render_height"], 6]
    raw_base = ["coalesce", ["get", "render_min_height"], 0]

    layers = [
        {"id": "background", "type": "background", "paint": {"background-color": p["background"]}},
        {
            "id": "landuse_blocks",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "landuse",
            "filter": ["match", ["get", "class"],
                       ["residential", "suburb", "neighbourhood", "quarter"], True, False],
            "paint": {"fill-color": p["blocks"]},
        },
        {
            "id": "landuse_civic",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "landuse",
            "filter": ["match", ["get", "class"],
                       ["school", "hospital", "university", "college", "commercial", "retail",
                        "industrial", "stadium", "railway"], True, False],
            "paint": {"fill-color": p["civic"]},
        },
        {
            "id": "landcover_sand",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "landcover",
            "filter": ["==", ["get", "class"], "sand"],
            "paint": {"fill-color": p["sand"]},
        },
        {
            "id": "landcover_green",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "landcover",
            "filter": ["match", ["get", "class"], ["grass", "wood", "farmland", "wetland"], True, False],
            "paint": {"fill-color": p["park"], "fill-opacity": p["park_opacity"]},
        },
        {
            "id": "park",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "park",
            "filter": POLYGONS,
            "paint": {"fill-color": p["park"], "fill-opacity": p["park_opacity"]},
        },
        {
            "id": "landuse_cemetery",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "landuse",
            "filter": ["match", ["get", "class"], ["cemetery", "pitch", "playground"], True, False],
            "paint": {"fill-color": p["park"], "fill-opacity": p["park_opacity"] * 0.8},
        },
        {
            "id": "water",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "water",
            "filter": ["all", POLYGONS, ["!=", ["get", "brunnel"], "tunnel"]],
            "paint": {"fill-color": p["water"], "fill-antialias": True},
        },
        {
            # Thin lighter band inside the coastline: reads as shallow turquoise water.
            # Kept narrower than the tile buffer so clipped polygon edges never show as seams.
            "id": "water_shore",
            "type": "line",
            "source": "openmaptiles",
            "source-layer": "water",
            "minzoom": 12,
            "filter": ["all", POLYGONS, ["!=", ["get", "brunnel"], "tunnel"]],
            "layout": {"line-join": "round"},
            "paint": {
                "line-color": p["water_shore"],
                "line-opacity": p["water_shore_opacity"],
                "line-width": width((12, 1.5), (14, 3), (16, 6), (18, 7)),
                "line-blur": width((12, 1), (14, 2), (16, 3), (18, 3.5)),
                "line-offset": width((12, 0.75), (14, 1.5), (16, 3), (18, 3.5)),
            },
        },
        {
            "id": "waterway",
            "type": "line",
            "source": "openmaptiles",
            "source-layer": "waterway",
            "filter": ["all", LINES, ["!=", ["get", "brunnel"], "tunnel"]],
            "layout": {"line-cap": "round"},
            "paint": {"line-color": p["waterway"], "line-width": width((12, 0.8), (16, 3), (18, 6))},
        },
        {
            "id": "aeroway_area",
            "type": "fill",
            "source": "openmaptiles",
            "source-layer": "aeroway",
            "minzoom": 11,
            "filter": POLYGONS,
            "paint": {"fill-color": p["aeroway"], "fill-opacity": 0.8},
        },
        {
            "id": "aeroway_runway",
            "type": "line",
            "source": "openmaptiles",
            "source-layer": "aeroway",
            "minzoom": 11,
            "filter": ["all", LINES, ["match", ["get", "class"], ["runway", "taxiway"], True, False]],
            "paint": {"line-color": p["road_secondary"], "line-width": width((11, 2), (14, 10), (17, 40))},
        },
        {
            "id": "rail",
            "type": "line",
            "source": "openmaptiles",
            "source-layer": "transportation",
            "minzoom": 13,
            "filter": ["all", LINES, ["match", ["get", "class"], ["rail", "transit"], True, False],
                       ["!=", ["get", "brunnel"], "tunnel"]],
            "paint": {"line-color": p["rail"], "line-width": width((13, 0.6), (16, 1.6), (18, 3))},
        },
        road("road_service", ["service", "track"], p["road_service"],
             [(14, 0.4), (16, 3), (18, 11)], 14),
        road("road_minor", ["minor", "busway"], p["road_minor"],
             [(12, 0.4), (14, 2), (16, 8), (18, 24)], 12),
        road("road_secondary_tertiary", ["secondary", "tertiary"], p["road_secondary"],
             [(10, 0.6), (12, 1.4), (14, 4), (16, 12), (18, 34)], 9),
        road("road_link", ["motorway", "trunk", "primary"], p["road_secondary"],
             [(12, 0.8), (14, 2.5), (16, 8), (18, 22)], 12, ["==", ["get", "ramp"], 1]),
        road("road_major", ["motorway", "trunk", "primary"], p["road_major"],
             [(6, 0.6), (10, 1.6), (12, 2.6), (14, 5.5), (16, 15), (18, 42)], 5,
             ["!=", ["get", "ramp"], 1]),
        {
            "id": "building_3d",
            "type": "fill-extrusion",
            "source": "openmaptiles",
            "source-layer": "building",
            "minzoom": 14,
            "filter": ["!", ["has", "hide_3d"]],
            "paint": {
                "fill-extrusion-color": p["building"],
                "fill-extrusion-height": ["min", max_h, ["*", scale, raw_height]],
                "fill-extrusion-base": ["min", max_h - 1, ["*", scale, raw_base]],
                "fill-extrusion-opacity": ["interpolate", ["linear"], ["zoom"],
                                           14, 0, 15, p["building_opacity"]],
                "fill-extrusion-vertical-gradient": False,
            },
        },
        *label_layers(p),
    ]

    return {
        "version": 8,
        "name": p["name"],
        "metadata": {
            "vicenav:theme": p["id"],
            "vicenav:description": "Flat minimal ViceNav map theme. Vector tiles from OpenFreeMap "
                                   "(OpenMapTiles schema).",
        },
        "center": [-80.1349, 25.7810],
        "zoom": 16,
        "pitch": 55,
        "bearing": 0,
        "light": {
            "anchor": "viewport",
            "color": "#FFFFFF",
            "intensity": p["light_intensity"],
            "position": [1.2, 210, 30],
        },
        "sources": {
            "openmaptiles": {"type": "vector", "url": "https://tiles.openfreemap.org/planet"},
        },
        "glyphs": "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
        "layers": layers,
    }


def main():
    for palette in (DAY, NIGHT):
        target = THEMES_DIR / palette["id"] / "style.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(build(palette), indent=2) + "\n", encoding="utf-8")
        print(f"wrote {target.relative_to(ROOT)}")


if __name__ == "__main__":
    main()

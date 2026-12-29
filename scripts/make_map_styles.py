#!/usr/bin/env python3
"""Writes the DriveOS night and day map styles. Edit colors here, then run: python3 scripts/make_map_styles.py"""
import json, os

# The default: pure black, charcoal roads with a fine lighter edge so ramps and lanes stay apart
BLACK = dict(bg="#000000", block="#030303", park="#08100B", water="#0A1016", bld="#2B2F37",
             minor="#232428", major="#2C2E33", mway="#34363D", case="#000000", edge="#575B64", path="#141416", rail="#222326",
             text="#F1F3F6", dim="#858A92", halo="#000000", clean=True)

# Neutral charcoal
# The default: deep navy with clear slate roads
MIDNIGHT = dict(bg="#1B3554", block="#1E3A5B", park="#17474F", water="#0E2A47", bld="#35598A",
             minor="#46608A", major="#6079A6", mway="#7E98C4", case="#132A45", path="#2B4A6E", rail="#2F4C6C",
             text="#F2F6FC", dim="#C3D2E8", halo="#10233B")
GRAPHITE = dict(bg="#2A2D32", block="#2E3136", park="#2E3B34", water="#24384A", bld="#4A505A",
             minor="#4B5057", major="#6C737D", mway="#8D95A1", case="#212328", path="#3A3E44", rail="#3E4249",
             text="#F0F2F4", dim="#B4BAC2", halo="#24262A", quiet=True)
OCEAN = dict(bg="#151B24", block="#19212B", park="#17302B", water="#10314D", bld="#354458",
             minor="#3A4757", major="#55667B", mway="#7A8FAB", case="#0E131A", path="#2B3542", rail="#303B49",
             text="#E4EAF1", dim="#A9B6C6", halo="#10161E")

# Calm, neutral, the way car makers draw it: soft roads, no outlines, names that don't shout
CARBON = dict(bg="#1D1F23", block="#212328", park="#1F2D26", water="#152A3D", bld="#3B404A",
             minor="#383C43", major="#4A4F58", mway="#646B76", case="#1D1F23", path="#2A2D32", rail="#30343A",
             text="#E3E6EA", dim="#9AA1AB", halo="#1D1F23", clean=True)
DAY = dict(bg="#F1F2F4", block="#ECEEF1", park="#D3E8D2", water="#B3D4F0", bld="#CDD3DB",
           minor="#FFFFFF", major="#FFFFFF", mway="#B9C6D8", case="#D5DAE1", path="#DEE2E7", rail="#CDD2D8",
           text="#2A313B", dim="#68717E", halo="#FFFFFF", clean=True)

MINOR = ["minor", "service", "track", "raceway"]
MAJOR = ["primary", "secondary", "tertiary", "trunk"]

def width(*stops):
    return ["interpolate", ["exponential", 1.6], ["zoom"], *[x for s in stops for x in s]]

def style(c):
    clean = c.get("clean", False)
    quiet = c.get("quiet", False) or clean
    cls = lambda names: ["match", ["get", "class"], names, True, False]
    surface = ["!=", ["get", "brunnel"], "tunnel"]
    def road(id, flt, color, w, cap="round", minzoom=4, **paint):
        return dict(id=id, type="line", source="omt", minzoom=minzoom, filter=flt, **{"source-layer": "transportation"},
                    layout={"line-cap": cap, "line-join": "round"}, paint={"line-color": color, "line-width": w, **paint})
    def area(id, layer, color, flt=None, **kw):
        d = dict(id=id, type="fill", source="omt", paint={"fill-color": color, **kw}); d["source-layer"] = layer
        if flt: d["filter"] = flt
        return d
    def label(id, layer, flt, size, color, font="Noto Sans Regular", line=False, minzoom=0, **layout):
        lay = {"text-field": ["coalesce", ["get", "name:en"], ["get", "name"]], "text-font": [font], "text-size": size, **layout}
        if line: lay.update({"symbol-placement": "line", "symbol-spacing": 320, "text-rotation-alignment": "map", "text-pitch-alignment": "viewport", "text-max-angle": 26, "text-padding": 4})
        if line:
            # At junction scale leave the centre of the carriageway for arrows.
            lay["text-offset"] = ["interpolate", ["linear"], ["zoom"], 17, ["literal", [0, 0]],
                                  19, ["literal", [0, -1.85 if id == "major-name" else -1.35]]]
        return dict(id=id, type="symbol", source="omt", minzoom=minzoom, filter=flt, **{"source-layer": layer}, layout=lay,
                    paint={"text-color": color, "text-halo-color": c["halo"], "text-halo-width": 1.4 if clean else 2})
    w_service = width((13, .5), (16, 4), (18, 12))
    w_minor = width((12, .6), (15, 5), (17, 14), (19, 40))
    w_major = width((7, .8), (12, 3), (15, 9), (17, 22), (19, 60))
    w_mway = width((5, 1), (10, 3), (13, 6), (15, 12), (17, 28), (19, 74))
    grow = lambda w, by: w[:3] + [x if i % 2 == 0 else round(x + by, 1) for i, x in enumerate(w[3:])]
    street = ["all", surface, cls(["minor", "raceway"])]
    alley = ["all", surface, cls(["service", "track"])]
    # Ramps are drawn narrower than through lanes, so an interchange reads as separate roads, not one blob
    no_ramp = ["!=", ["get", "ramp"], 1]
    major = ["all", surface, cls(MAJOR), no_ramp]
    mway = ["all", surface, cls(["motorway"]), no_ramp]
    ramp = ["all", surface, cls(["motorway", "trunk", "primary", "secondary", "tertiary"]), ["==", ["get", "ramp"], 1]]
    w_ramp = width((10, 1), (13, 2.5), (15, 6), (17, 13), (19, 32))
    edge = c.get("edge")
    # Bridge decks sit above all surface roads and their casings. Preserve the
    # original widths and keep rounded joins off the ends of bridge shadows.
    decks = []
    for name, flt, w, color in [("street", street, w_minor, c["minor"]), ("major", major, w_major, c["major"]),
                                ("ramp", ramp, w_ramp, c["mway"]), ("motorway", mway, w_mway, c["mway"])]:
        bridge = ["all", flt, ["==", ["get", "brunnel"], "bridge"]]
        decks.append(road(name+"-bridge-edge", bridge, c["case"], grow(w, 4), "butt", 13,
                          **{"line-opacity": 0.94}))
        decks.append(road(name+"-bridge", bridge, color, w, "butt", 13))
    def detail(kind, z, paint, typ="line"):
        return dict(id="detail-"+kind, source="road-detail", type=typ, minzoom=z,
                    filter=["==", ["get", "kind"], kind], paint=paint)
    ink = "#475568" if c is DAY else "#E8EDF6"
    street_ink = "#B7BFCB" if c is BLACK else "#BFC6CF" if c is CARBON else "#515D6E" if c is DAY else c["dim"]
    road_size = ["interpolate", ["linear"], ["zoom"], 13, 10, 16, 14, 19, 16]
    bold = "Noto Sans Regular" if clean else "Noto Sans Bold"
    # Places people steer by get a small colored dot, one color per kind
    kinds = ["match", ["get", "class"], "fuel", "#4C9BFF", "fast_food", "#FF9F45", "grocery", "#4CC38A", "#A78BFA"]
    wanted = ["match", ["get", "class"], ["fuel", "bank", "fast_food", "grocery"], True, False]
    dots = [dict(id="poi-dot", type="circle", source="omt", minzoom=15.5, filter=wanted, **{"source-layer": "poi"},
                 paint={"circle-radius": 4.5, "circle-color": kinds, "circle-stroke-color": c["bg"], "circle-stroke-width": 1.5})] if clean else []
    poi = label("poi-name", "poi", wanted, 12 if clean else 13, c["dim"] if clean else "#A9B8FF", bold, minzoom=15.5,
                **{"text-max-width": 9, "text-padding": 12, **({"text-anchor": "top", "text-offset": [0, .6]} if clean else {})})
    return {
        "version": 8, "name": "DriveOS",
        "sources": {"road-detail": {"type": "geojson", "data": {"type": "FeatureCollection", "features": []}},
                    "omt": {"type": "vector", "url": "https://tiles.openfreemap.org/planet"}},
        "glyphs": "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
        "layers": [
            {"id": "background", "type": "background", "paint": {"background-color": c["bg"]}},
            area("block", "landuse", c["block"], cls(["residential", "commercial", "industrial", "retail", "school", "university", "hospital"])),
            area("green", "landcover", c["park"], cls(["wood", "grass"]), **{"fill-opacity": 0.8}),
            area("park", "park", c["park"], **{"fill-opacity": 0.8}),
            area("water", "water", c["water"], surface),
            dict(id="river", type="line", source="omt", **{"source-layer": "waterway"}, paint={"line-color": c["water"], "line-width": width((10, 1), (17, 6))}),
            road("tunnel", ["==", ["get", "brunnel"], "tunnel"], c["path"], w_minor, "butt", 11, **{"line-dasharray": [1, .6]}),
            road("rail", cls(["rail", "transit"]), c["rail"], width((12, .6), (17, 3)), "butt", 12, **{"line-dasharray": [4, 2]}),
            road("path", cls(["path"]), c["path"], width((15, 1), (18, 4)), minzoom=17 if quiet else 15),
            # Mapped parking aisles stay subordinate to through streets.
            road("parking-aisle", ["all", alley, ["==", ["get", "service"], "parking_aisle"]],
                 c["minor"], grow(w_service, 1.5), minzoom=16),
            road("alley", alley, c["path"], w_service, minzoom=16 if quiet else 14),
            *([road("street-edge", street, edge, grow(w_minor, 1.6), minzoom=15),
               road("major-edge", major, edge, grow(w_major, 2), minzoom=13),
               road("ramp-edge", ramp, edge, grow(w_ramp, 2), minzoom=12),
               road("mway-edge", mway, edge, grow(w_mway, 2.4), minzoom=11)] if edge else []),
            *([] if clean and c["case"] == c["bg"] else [road("street-case", street, c["case"], grow(w_minor, 3), minzoom=13),
            road("major-case", major, c["case"], grow(w_major, 4), minzoom=11),
            road("mway-case", mway, c["case"], grow(w_mway, 4), minzoom=9)]),
            road("ramp-case", ramp, edge or c["case"], grow(w_ramp, 2.4), minzoom=12),
            road("street", street, c["minor"], w_minor, minzoom=11),
            road("major", major, c["major"], w_major, minzoom=6),
            road("ramp", ramp, c["mway"], w_ramp, minzoom=9),
            road("mway", mway, c["mway"], w_mway),
            *decks,
            detail("island", 16.5, {"fill-color": c["block"], "fill-outline-color": street_ink}, "fill"),
            detail("bay", 18, {"line-color": street_ink, "line-width": width((18, .65), (20, 1.4)), "line-opacity": .75}),
            dict(id="detail-entrance", type="symbol", source="road-detail", minzoom=17,
                 filter=["==", ["get", "kind"], "entrance"],
                 layout={"text-field": "P", "text-font": ["Noto Sans Bold"], "text-size": 14, "text-padding": 6},
                 paint={"text-color": "#2359A5" if c is DAY else "#93BBF2",
                        "text-halo-color": c["halo"], "text-halo-width": 2}),
            detail("crossing", 17, {"line-color": ink, "line-opacity": .76, "line-dasharray": [.19, .19],
                                    "line-width": width((17, 4), (19, 12), (20, 20))}),
            detail("lane", 17.8, {"line-color": ink, "line-opacity": .87, "line-width": width((18, 1.1), (20, 2.5))}),
            dict(id="building-shadow", type="fill", source="omt", minzoom=15, **{"source-layer": "building"},
                 paint={"fill-color": "#05080F", "fill-opacity": .11 if c is DAY else .32,
                        "fill-translate": [1.5, 2.5], "fill-translate-anchor": "viewport"}),
            dict(id="building-edge", type="line", source="omt", minzoom=16, **{"source-layer": "building"},
                 paint={"line-color": street_ink, "line-width": width((16, .6), (19, 1.1)), "line-opacity": .25}),
            dict(id="buildings", type="fill-extrusion", source="omt", minzoom=15, **{"source-layer": "building"},
                 paint={"fill-extrusion-color": c["bld"], "fill-extrusion-vertical-gradient": True,
                        "fill-extrusion-opacity": ["interpolate", ["linear"], ["zoom"], 15, .55, 17, .8, 19, .84],
                        # Close to real height, so towers stand tall and houses stay low. Capped so the road ahead stays in view.
                        "fill-extrusion-height": ["min", ["*", ["coalesce", ["get", "render_height"], 6], 0.7], 70]}),
            label("street-name", "transportation_name", cls(["minor"]), road_size, street_ink, line=True, minzoom=15.5 if quiet else 15),
            label("major-name", "transportation_name", cls(MAJOR + ["motorway"]), ["interpolate", ["linear"], ["zoom"], 11, 11, 16, 15, 19, 17], c["text"], "Noto Sans Bold", True, 11),
            label("water-name", "water_name", ["has", "name"], 14, c["dim"], "Noto Sans Italic", minzoom=9),
            *dots,
            poi,
            label("area-name", "place", cls(["suburb", "neighbourhood", "village"]), 15, c["dim"], minzoom=11, **{"text-max-width": 8}),
            label("town-name", "place", cls(["town"]), 17, c["text"], "Noto Sans Bold", minzoom=7),
            label("city-name", "place", cls(["city"]), 21, c["text"], "Noto Sans Bold", minzoom=4),
        ],
    }

out = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets")
for name, colors in (("map_black", BLACK), ("map_carbon", CARBON), ("map_midnight", MIDNIGHT), ("map_graphite", GRAPHITE), ("map_ocean", OCEAN), ("map_day", DAY)):
    with open(os.path.join(out, name + ".json"), "w") as f: json.dump(style(colors), f, indent=1)

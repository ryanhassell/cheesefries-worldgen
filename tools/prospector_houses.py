#!/usr/bin/env python3
"""Author the village workshops with Python 3.11+ (standard library only).

Run python tools/prospector_houses.py to rebuild, or pass --check to verify.
Layers read from north (street) to south. A space preserves terrain, a dot
clears it. The floor, doorstep and eaves all count toward the jigsaw bounds.
"""
import argparse
import gzip
import json
import struct
from pathlib import Path

DATA = Path(__file__).resolve().parents[1] / "src/main/resources/data/realistic_worldgen"
TABLE = "realistic_worldgen:prospecting_table"


def compressed_nbt(root):
    """The templates use only ASCII, ints, doubles, lists and compounds."""
    def string(value):
        data = value.encode("ascii")
        return struct.pack(">H", len(data)) + data

    def tag(value):
        return {int: 3, float: 6, str: 8, list: 9, dict: 10}[type(value)]

    def encode(value):
        if isinstance(value, dict):
            return b"".join(bytes([tag(v)]) + string(k) + encode(v)
                            for k, v in value.items()) + b"\0"
        if isinstance(value, list):
            kind = tag(value[0]) if value else 0
            if any(tag(v) != kind for v in value):
                raise ValueError("Mixed NBT list")
            return struct.pack(">Bi", kind, len(value)) + b"".join(map(encode, value))
        if isinstance(value, str):
            return string(value)
        return struct.pack(">i" if isinstance(value, int) else ">d", value)

    return gzip.compress(b"\x0a\0\0" + encode(root), compresslevel=9, mtime=0)


def state(name, **props):
    result = {"id": name if ":" in name else "minecraft:" + name}
    if props:
        result["properties"] = {k: str(v).lower() for k, v in props.items()}
    return result


def entrance(path, step):
    return {
        "id": "minecraft:jigsaw", "name": "minecraft:building_entrance",
        "target": "minecraft:building_entrance", "joint": "aligned",
        "pool": "minecraft:" + path + "streets",
        "final_state": f"minecraft:{step}_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]",
    }


def pool(template, processors, weight):
    element = {
        "element_type": "minecraft:single_pool_element",
        "location": "realistic_worldgen:" + template,
        "processors": processors, "projection": "rigid",
    }
    return {"elements": [{"element": element, "weight": weight}], "fallback": "minecraft:empty"}


def stair(material, facing, half="bottom", shape="straight"):
    return state(material + "_stairs", facing=facing, half=half, shape=shape, waterlogged=False)


def slab(material, side="bottom"):
    return state(material + "_slab", type=side, waterlogged=False)


def rail(name, *directions):
    return state(name, waterlogged=False, **{
        d: d in directions for d in ("north", "east", "south", "west")
    })


class Plan:
    def __init__(self, wood, bed, facing, *, stripped=False, **legend):
        log = ("stripped_" if stripped else "") + wood + "_log"
        self.blocks = {}
        self.legend = {
            ".": "air", "@": "air", "J": state("jigsaw", orientation="north_up"), "T": TABLE,
            "a": "polished_andesite", "d": "polished_diorite", "g": "polished_granite",
            "A": slab("polished_andesite"), "D": slab("polished_diorite"), "G": slab("polished_granite"),
            "|": state(log, axis="y"), "-": state(log, axis="x"), "/": state(log, axis="z"),
            "p": wood + "_planks", "c": "cobblestone",
            "=": rail("glass_pane", "west", "east"), ":": rail("glass_pane", "north", "south"),
            "*": state("lantern", hanging=True, waterlogged=False),
            **{k: state(wood + "_door", facing="south", half=v, hinge="left", open=False, powered=False)
               for k, v in (("o", "lower"), ("O", "upper"))},
            **{k: state(bed + "_bed", facing=facing, occupied=False, part=v)
               for k, v in (("b", "foot"), ("B", "head"))},
            **{d[0]: state("wall_torch", facing=d) for d in ("north", "east", "south", "west")},
            **legend,
        }

    def put(self, x, y, z, block):
        self.blocks[x, y, z] = state(block) if isinstance(block, str) else block

    def layer(self, y, *rows):
        for z, row in enumerate(rows):
            for x, key in enumerate(row):
                if key == "@":
                    self.resident = [x, y, z]
                if key != " ":
                    self.put(x, y, z, self.legend[key])

    def banner(self, x, dye, *layers):
        """A local variation on the lozenge used to mark a sample display."""
        self.put(x, 1, 0, "air")
        self.put(x, 2, 0, state(dye + "_wall_banner", facing="north"))
        self.patterns = [{"pattern": "minecraft:" + pattern, "color": color} for pattern, color in layers]

    def derelict(self, *, floor, holes, webs):
        # Vanilla zombie processors can replace the local planks with cobwebs.
        # Keep a solid floor under the bed and workstation and a passable aisle.
        for (x, y, z), block in self.blocks.items():
            if y == 0 and block["id"].endswith("_planks"):
                self.put(x, y, z, floor)
            if block["id"].endswith(("_door", "_wall_banner", ":wall_torch", ":lantern")):
                self.put(x, y, z, "air")
        for pos in holes:
            self.put(*pos, "air")
        for pos in webs:
            self.put(*pos, "cobweb")

    def template(self, style, abandoned, path):
        palette, blocks, entities = [], [], []
        for pos in sorted(self.blocks, key=lambda p: (p[1], p[0], p[2])):
            value = self.blocks[pos]
            if value not in palette:
                palette.append(value)
            entry = {"state": palette.index(value), "pos": list(pos)}
            if value["id"] == "minecraft:jigsaw":
                step = {"desert": "sandstone", "snowy": "spruce", "savanna": "acacia"}.get(style, "cobblestone")
                # Jigsaw replacement runs before the savanna processor webs acacia stairs.
                if abandoned and style == "savanna":
                    step = "polished_andesite"
                entry["nbt"] = entrance(path, step)
            if value["id"].endswith("_wall_banner"):
                entry["nbt"] = {"id": "minecraft:banner", "patterns": self.patterns}
            blocks.append(entry)
        if not abandoned:
            x, y, z = self.resident
            kind = "snow" if style == "snowy" else style
            data = {"type": "minecraft:" + kind, "profession": "minecraft:none", "level": 1}
            entities.append({
                "pos": [x + 0.5, float(y), z + 0.5], "blockPos": self.resident,
                "nbt": {"id": "minecraft:villager", "Age": 0, "VillagerData": data},
            })
        size = [max(axis) + 1 for axis in zip(*self.blocks)]
        return {"DataVersion": 5141, "size": size, "palette": palette, "blocks": blocks, "entities": entities}


def plains(abandoned):
    # Oak frame, plaster gable and a two-stone sample tray under the front sill.
    h = Plan("oak", "yellow", "west", W="white_terracotta", F="potted_oxeye_daisy")
    h.layer(0, " pJppp ", " cpccc ", " cpppc ", " cpppc ", " cpppc ", " ccccc ")
    h.layer(1, " ..GDa ", " |o|p| ", " c..Tc ", " c..@c ", " cBb.c ", " |ccc| ")
    h.layer(2, " ....F ", " |O|=| ", " W...W ", " :...: ", " W...W ", " |W=W| ")
    h.layer(3, "  n    ", " |---| ", " /.../ ", " /.../ ", " /..n/ ", " |---| ")
    h.banner(1, "white", ("triangle_bottom", "brown"), ("rhombus", "yellow"), ("border", "brown"))
    h.layer(4, "", "  W|W  ", "  ...  ", "  ---  ", "  ...  ", "  W|W  ")
    h.layer(5, "", "   |   ", "   .   ", "   .   ", "   .   ", "   |   ")
    for z in range(7):
        for i in range(3):
            h.put(i, 3 + i, z, stair("oak", "east"))
            h.put(6 - i, 3 + i, z, stair("oak", "west"))
        h.put(3, 6, z, state("oak_log", axis="z"))
    for x in (1, 5):
        h.put(x, 3, 0, stair("oak", "south", "top"))
        h.put(x, 3, 6, stair("oak", "north", "top"))
    if abandoned:
        h.derelict(floor="andesite", holes=[(5, 2, 0), (5, 4, 1), (4, 5, 1), (4, 5, 2), (4, 4, 1)],
                   webs=[(3, 4, 1), (1, 2, 3), (4, 2, 5), (5, 4, 2)])
    return h


def taiga(abandoned):
    # A deep log porch, shutters and a stone chimney through a crosswise roof.
    h = Plan("spruce", "purple", "south", M="mossy_cobblestone")
    h.layer(0, "   J   ", " Mpppc ", " ccpcc ", " cpppc ", " cpppc ", " Mpppc ", " cccMc ")
    h.layer(1, "   .   ", " |D.g| ", " |-oa| ", " /T../ ", " /@.b/ ", " c..B/ ", " |---| ")
    h.layer(2, "   .   ", " |..n| ", " |-O-| ", " /.../ ", " :...: ", " c.../ ", " |-=-| ")
    h.layer(3, "   .   ", " |---| ", " |---| ", " /.../ ", " /.../ ", " ce../ ", " |---| ")
    h.banner(5, "green", ("triangles_bottom", "brown"), ("rhombus", "white"), ("circle", "blue"))
    for x in range(7):
        for z in range(7):
            y = 6 - abs(z - 3)
            h.put(x, y, z, state("spruce_log", axis="x"))
            if 1 <= x <= 5 and 2 <= z <= 4:
                h.put(x, y - 1, z, "spruce_planks")
        if 2 <= x <= 4:
            h.put(x, 4, 3, "air")
        if x in (1, 5):
            h.put(x, 4, 3, state("spruce_log", axis="z"))
    for x, facing in ((0, "west"), (6, "east")):
        for z in (3, 5):
            h.put(x, 2, z, state("spruce_trapdoor", half="bottom", facing=facing,
                                 open=True, powered=False, waterlogged=False))
    for y in range(1, 7):
        h.put(1, y, 5, "mossy_cobblestone" if y == 4 else "cobblestone")
    h.put(1, 7, 5, slab("cobblestone"))
    if abandoned:
        h.derelict(floor="spruce_planks", holes=[(1, 7, 5), (0, 2, 3), (4, 3, 0), (5, 3, 0), (5, 4, 1)],
                   webs=[(1, 2, 4), (5, 3, 1), (2, 3, 2)])
    return h


def snowy(abandoned):
    # Windbreak with a lantern beneath the lintel. Top slabs carry the snow.
    h = Plan("spruce", "blue", "west", stripped=True, I="diorite")
    h.layer(0, "   J   ", " IdpII ", " IIpII ", " IpppI ", " IpppI ", " IpppI ", " IIIII ")
    h.layer(1, "   ..  ", " G|.|A ", " |pop| ", " p..Tp ", " p..@p ", " pBb.p ", " |---| ")
    h.layer(2, "   .*  ", " .|.|. ", " |pOp| ", " p...p ", " :...: ", " p...p ", " |p=p| ")
    h.layer(3, "  ---  ", "  |-|  ", " |---| ", " /.../ ", " /.*./ ", " /.../ ", " |---| ")
    h.banner(2, "blue", ("triangles_top", "white"), ("triangles_bottom", "white"),
             ("rhombus", "light_blue"), ("circle", "white"))
    for x in range(2, 5):
        if abandoned:
            h.put(x, 3, 0, state("spruce_log", axis="x"))
        h.put(x, 4, 0, state("snow", layers=1))
    # The abandoned processor can replace planks, slabs and stripped logs
    # with cobwebs. Rest drifts on raw eave logs and packed snow instead.
    for x in range(7):
        for z in range(1, 7):
            inner = 1 <= x <= 5 and 2 <= z <= 5
            if inner:
                h.put(x, 4, z, "spruce_planks")
                h.put(x, 5, z, "snow_block" if abandoned else "spruce_planks")
                h.put(x, 6, z, state("snow", layers=4 if x in (2, 3, 4) and z in (3, 4) else 2))
            else:
                log = state("spruce_log", axis="x" if z in (1, 6) else "z")
                h.put(x, 4, z, log if abandoned else slab("spruce", "top"))
                h.put(x, 5, z, state("snow", layers=1))
    if abandoned:
        h.derelict(floor="diorite",
                   holes=[(6, 5, 3), (6, 4, 3), (6, 5, 2), (6, 4, 2), (5, 6, 2), (5, 5, 2), (2, 3, 1)],
                   webs=[(1, 2, 4), (2, 3, 2), (4, 2, 6), (4, 2, 1), (5, 4, 2)])
    return h


def savanna(abandoned):
    # The worktop opens onto a shaded side counter framed by acacia rails.
    h = Plan("acacia", "orange", "south", Y="yellow_terracotta", R="orange_terracotta",
             X="smooth_stone", H=rail("acacia_fence", "west"),
             L=rail("acacia_fence", "west", "south"), K=rail("acacia_fence", "west", "north"))
    h.layer(0, "   J   ", " XXpXX ", " XpppX ", " XpppX ", " XpppX ", " XXXXX ")
    h.layer(1, "   .   ", " |Yo|L ", " Y...g ", " Yb.Td ", " YB.@a ", " |YY|K ")
    h.layer(2, "  n.   ", " |RO|H ", " Y.... ", " :.... ", " Y.... ", " |RR|H ")
    h.layer(3, "   .   ", " |--|- ", " /e./. ", " /../. ", " /../. ", " |--|- ")
    h.banner(4, "orange", ("half_horizontal_bottom", "brown"), ("rhombus", "yellow"), ("circle", "red"))
    # A shallow hipped roof. The outer corners climb in both directions.
    for i in (0, 1):
        y, end = 3 + i, 6 - i
        for p in range(i + 1, end):
            h.put(p, y, i, stair("acacia", "south"))
            h.put(p, y, end, stair("acacia", "north"))
            h.put(i, y, p, stair("acacia", "east"))
            h.put(end, y, p, stair("acacia", "west"))
        for x, z, facing, shape in [(i, i, "south", "outer_left"), (end, i, "south", "outer_right"),
                                    (i, end, "north", "outer_right"), (end, end, "north", "outer_left")]:
            h.put(x, y, z, stair("acacia", facing, shape=shape))
    for x in range(2, 5):
        for z in range(2, 5):
            h.put(x, 4, z, "acacia_planks")
            h.put(x, 5, z, slab("acacia"))
    if abandoned:
        h.derelict(floor="smooth_stone", holes=[(5, 1, 1), (5, 2, 1), (6, 3, 1), (6, 3, 2), (5, 4, 2)],
                   webs=[(5, 3, 1), (2, 2, 5), (1, 2, 3)])
    return h


def desert(abandoned):
    # Narrow sandstone shop with a shaded stone bench, breeze slots and blue tiles.
    h = Plan("jungle", "lime", "north", C="cut_sandstone", S="smooth_sandstone", X="sandstone",
             F="potted_cactus", U=state("light_blue_glazed_terracotta", facing="north"),
             V=rail("iron_bars", "north", "south"), P=slab("smooth_sandstone"))
    h.layer(0, "XXJXX", "XXXXXX", "XXXXXX", "XXXXXX", "XXXXXX", "XXXXXX", "XXXXX")
    h.layer(1, "C..aG", "CSoSCC", "SB..Sg", "Sb..Sd", "S.@.Sa", "S.T.SC", "CSSSC")
    h.layer(2, "...F.", "CSOSCC", "S...S.", "V.....", "S...S.", "S...SC", "CSUSC")
    h.layer(3, "  n  ", "CCUCCC", "C...CP", "C...CP", "C...CP", "C..nCC", "CCCCC")
    h.layer(4, "PPPPP", "SSSSSP", "SSSSS", "SSSSS", "SSSSS", "SSSSSP", "SSSSS")
    h.layer(5, "", "CP.PC", "P...P", "P...P", "P...P", "P...P", "CP.PC")
    h.banner(1, "white", ("stripe_top", "cyan"), ("stripe_bottom", "cyan"),
             ("rhombus", "light_blue"), ("circle", "yellow"))
    for x in (0, 4):
        h.put(x, 3, 0, stair("smooth_sandstone", "south", "top"))
    if abandoned:
        h.derelict(floor="sandstone", holes=[(3, 2, 0), (4, 5, 1), (3, 5, 1), (4, 4, 0), (4, 4, 1), (5, 3, 2)],
                   webs=[(0, 2, 3), (4, 3, 0), (3, 2, 6), (5, 2, 4)])
    return h


# Occupied and abandoned pool weights, respectively. The two sets of village
# pools have different vanilla weights, even for the same building footprint.
WEIGHTS = {plains: (2, 2), taiga: (3, 3), snowy: (3, 3), savanna: (3, 2), desert: (3, 3)}


def resources():
    for design, weights in WEIGHTS.items():
        style = design.__name__
        for abandoned, weight in zip((False, True), weights):
            path = f"village/{style}/" + ("zombie/" if abandoned else "")
            processors = {"processors": []}
            if abandoned:
                processors = "minecraft:zombie_" + style
            elif style in ("plains", "taiga"):
                processors = "minecraft:mossify_10_percent"
            nbt = design(abandoned).template(style, abandoned, path)
            # Saved occupied pieces still resolve prospector.nbt at the original 9x10 footprint.
            template = path + ("prospector" if abandoned else "workshop")
            extension = pool(template, processors, weight)
            yield DATA / "structure" / (template + ".nbt"), compressed_nbt(nbt)
            yield DATA / "worldgen/template_pool" / path / "prospector.json", (json.dumps(extension, indent=2) + "\n").encode()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="fail on missing or stale resources without writing")
    args = parser.parse_args()
    for file, expected in resources():
        if args.check:
            actual = file.read_bytes()
            if file.suffix == ".nbt":
                actual, expected = gzip.decompress(actual), gzip.decompress(expected)
            if actual != expected:
                raise SystemExit(f"Out of date: {file}")
        else:
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(expected)

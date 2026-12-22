package com.michael.roam.map

import com.michael.roam.model.BaseMap

/*
 * The base maps, as MapLibre style JSON. The app shows these from memory. The copies in /map on
 * GitHub are the same text, because MapLibre's offline download only takes a web address.
 * AreasTest fails when the two differ.
 */

/** Debug builds point at their own commit, so a changed style can be tested before it reaches main. */
internal const val HOSTED = "https://raw.githubusercontent.com/23mccabemi/ROAM/" + com.michael.roam.BuildConfig.STYLE_REF + "/map/"

/**
 * "latest" instead of OpenFreeMap's dated address, on purpose. The dated one changes every week, and
 * tiles saved under last week's address would no longer be found with no signal.
 */
internal const val STREETS_TILES = "https://tiles.openfreemap.org/planet/latest/{z}/{x}/{y}.pbf"
private const val GLYPHS = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"
private fun usgs(service: String) = "https://basemap.nationalmap.gov/arcgis/rest/services/$service/MapServer/tile/{z}/{y}/{x}"

internal fun BaseMap.hostedStyle() = HOSTED + fileName()
internal fun BaseMap.fileName() = when (this) {
    BaseMap.STREETS -> "streets.json"
    BaseMap.TOPO -> "topo.json"
    BaseMap.SATELLITE -> "satellite.json"
}

/** Short line on the map, and the full credit with its link behind a tap. */
internal class Credit(val text: String, val url: String)

internal fun BaseMap.shortCredit() = when (this) {
    BaseMap.STREETS -> "OpenFreeMap © OpenMapTiles, data from OpenStreetMap"
    BaseMap.TOPO, BaseMap.SATELLITE -> "USGS The National Map"
}

internal fun BaseMap.credits() = when (this) {
    BaseMap.STREETS -> listOf(
        Credit("OpenFreeMap", "https://openfreemap.org"),
        Credit("© OpenMapTiles", "https://www.openmaptiles.org/"),
        Credit("Data from OpenStreetMap", "https://www.openstreetmap.org/copyright"),
    )
    BaseMap.TOPO, BaseMap.SATELLITE -> listOf(
        Credit("Map services and data available from U.S. Geological Survey, National Geospatial Program.", "https://www.usgs.gov/programs/national-geospatial-program/national-map"),
    )
}

/** One line on what each map is good for. */
fun BaseMap.about() = when (this) {
    BaseMap.STREETS -> "Roads, paths and place names, worldwide"
    BaseMap.TOPO -> "Contours, trails and water. US only."
    BaseMap.SATELLITE -> "Aerial photos. US only."
}

internal fun styleJson(map: BaseMap, dark: Boolean): String = when (map) {
    BaseMap.STREETS -> streets(ink(dark))
    BaseMap.TOPO -> raster("ROAM topographic", usgs("USGSTopo"), if (dark) TOPO_NIGHT else "", if (dark) "#18181b" else "#f4f3ee")
    BaseMap.SATELLITE -> raster("ROAM satellite", usgs("USGSImageryOnly"), if (dark) PHOTO_NIGHT else "", if (dark) "#18181b" else "#dfe3e0")
}

private const val TOPO_NIGHT = ""","raster-brightness-max":0.55,"raster-saturation":-0.25,"raster-contrast":0.1"""
private const val PHOTO_NIGHT = ""","raster-brightness-max":0.7,"raster-saturation":-0.15"""

private fun raster(name: String, tiles: String, paint: String, ground: String) = """
{"version":8,"name":"$name",
"sources":{"base":{"type":"raster","tiles":["$tiles"],"tileSize":256,"minzoom":0,"maxzoom":16,"attribution":"USGS The National Map"}},
"layers":[
{"id":"ground","type":"background","paint":{"background-color":"$ground"}},
{"id":"base","type":"raster","source":"base","paint":{"raster-fade-duration":150$paint}}
]}
""".trim()

internal class Ink(
    val ground: String, val town: String, val wood: String, val grass: String, val park: String, val sand: String, val ice: String, val water: String, val river: String,
    val building: String, val runway: String, val path: String, val road: String, val edge: String, val big: String, val bigEdge: String, val rail: String, val border: String,
    val text: String, val soft: String, val waterText: String, val halo: String,
)

/** Greys with a hint of green and blue where there are trees and water, so the people on top are the only strong colours. */
private val Day = Ink(
    ground = "#f1f2f3", town = "#edeeef", wood = "#dfe7dd", grass = "#e6ebe3", park = "#dbe6d8", sand = "#eeebe3", ice = "#fafbfc", water = "#c5d6df", river = "#b7cbd6",
    building = "#e5e6e8", runway = "#e2e3e5", path = "#a9a69e", road = "#ffffff", edge = "#dcdee0", big = "#ffffff", bigEdge = "#c9ccd0", rail = "#c3c5c8", border = "#a3a6aa",
    text = "#3f4347", soft = "#6c7176", waterText = "#5f7d8c", halo = "#f7f8f8",
)

private val Night = Ink(
    ground = "#151517", town = "#17171a", wood = "#1c211e", grass = "#1d211f", park = "#1e2521", sand = "#242321", ice = "#27292c", water = "#151f26", river = "#1b2830",
    building = "#1e1e21", runway = "#2a2a2e", path = "#55534e", road = "#2c2c31", edge = "#131315", big = "#3d3d43", bigEdge = "#1b1b1f", rail = "#38383d", border = "#5c5c62",
    text = "#c8c9cc", soft = "#8f9094", waterText = "#6d8693", halo = "#151517",
)

internal fun ink(dark: Boolean) = if (dark) Night else Day

private const val NAME = """["coalesce",["get","name:en"],["get","name:latin"],["get","name"]]"""
private const val FONT = """"text-font":["Noto Sans Regular"]"""

private fun size(vararg stops: Pair<Number, Number>, base: Double = 1.4) =
    """["interpolate",["exponential",$base],["zoom"],${stops.joinToString(",") { "${it.first},${it.second}" }}]"""

private fun oneOf(key: String, vararg values: String) = """["match",["get","$key"],[${values.joinToString(",") { "\"$it\"" }}],true,false]"""

private fun shape(type: String) = """["match",["geometry-type"],["$type","Multi$type"],true,false]"""

private fun fill(id: String, layer: String, color: String, filter: String? = null, min: Int = 0, more: String = "") =
    """{"id":"$id","type":"fill","source":"base","source-layer":"$layer"${if (min > 0) ""","minzoom":$min""" else ""}${filter?.let { ""","filter":$it""" } ?: ""},"paint":{"fill-color":"$color"$more}}"""

private fun line(id: String, layer: String, color: String, width: String, filter: String? = null, min: Int = 0, more: String = "", cap: String = "round") =
    """{"id":"$id","type":"line","source":"base","source-layer":"$layer"${if (min > 0) ""","minzoom":$min""" else ""}${filter?.let { ""","filter":$it""" } ?: ""},"layout":{"line-cap":"$cap","line-join":"round"},"paint":{"line-color":"$color","line-width":$width$more}}"""

/**
 * No icons are drawn, yet "icon-color" is set too. MapLibre's shader for names picks between the text's and the icon's
 * colour, and on the emulator every name lost its green, which is what the icon's default black would give. Grey came
 * out purple. With both the same, it doesn't matter which one a graphics driver takes.
 */
private fun text(id: String, layer: String, color: String, halo: String, size: String, filter: String? = null, min: Int = 0, max: Int = 0, field: String = NAME, layout: String = "") =
    """{"id":"$id","type":"symbol","source":"base","source-layer":"$layer"${if (min > 0) ""","minzoom":$min""" else ""}${if (max > 0) ""","maxzoom":$max""" else ""}${filter?.let { ""","filter":$it""" } ?: ""},"layout":{"text-field":$field,$FONT,"text-size":$size,"text-max-width":8$layout},"paint":{"icon-color":"$color","text-color":"$color","text-halo-color":"$halo","text-halo-width":1.4}}"""

private const val ALONG = ""","symbol-placement":"line","symbol-spacing":320"""

private fun streets(c: Ink): String {
    val small = oneOf("class", "minor", "service")
    val medium = oneOf("class", "secondary", "tertiary")
    val main = oneOf("class", "primary", "trunk")
    val solid = """["!=",["get","brunnel"],"tunnel"]"""
    fun open(f: String) = """["all",$f,$solid]"""
    val layers = listOf(
        """{"id":"ground","type":"background","paint":{"background-color":"${c.ground}"}}""",
        fill("grass", "landcover", c.grass, oneOf("class", "grass", "farmland")),
        fill("wood", "landcover", c.wood, oneOf("class", "wood")),
        fill("wetland", "landcover", c.wood, oneOf("class", "wetland"), more = ""","fill-opacity":0.6"""),
        fill("sand", "landcover", c.sand, oneOf("class", "sand", "rock")),
        fill("ice", "landcover", c.ice, oneOf("class", "ice")),
        fill("town", "landuse", c.town, oneOf("class", "residential", "suburb", "neighbourhood", "commercial", "industrial", "retail")),
        fill("park", "park", c.park, more = ""","fill-opacity":0.7"""),
        fill("green", "landuse", c.park, oneOf("class", "cemetery", "pitch", "stadium", "playground", "zoo"), more = ""","fill-opacity":0.7"""),
        fill("water", "water", c.water, solid),
        line("river", "waterway", c.river, size(8 to 0.6, 14 to 2, 18 to 7), solid),
        fill("runway-area", "aeroway", c.runway, shape("Polygon")),
        line("runway", "aeroway", c.runway, size(11 to 1, 16 to 18), shape("LineString"), cap = "butt"),
        fill("building", "building", c.building, min = 14),
        line("park-edge", "park", c.wood, size(8 to 0.6, 14 to 1.6), min = 8),
        line("tunnel", "transportation", c.edge, size(12 to 1, 18 to 10), """["all",["==",["get","brunnel"],"tunnel"],${oneOf("class", "motorway", "trunk", "primary", "secondary", "tertiary", "minor")}]""", more = ""","line-dasharray":[2,2]""", cap = "butt"),
        line("track", "transportation", c.path, size(12 to 0.6, 16 to 1.8, 19 to 4), open(oneOf("class", "track")), min = 12, more = ""","line-dasharray":[5,2]""", cap = "butt"),
        line("path", "transportation", c.path, size(12 to 0.7, 16 to 1.6, 19 to 3), open(oneOf("class", "path")), min = 12, more = ""","line-dasharray":[2,1.5]""", cap = "butt"),
        line("small-edge", "transportation", c.edge, size(12 to 0.8, 14 to 3.2, 18 to 15), open(small), min = 12),
        line("medium-edge", "transportation", c.edge, size(9 to 0.8, 14 to 5, 18 to 20), open(medium), min = 9),
        line("main-edge", "transportation", c.bigEdge, size(7 to 0.8, 14 to 6.5, 18 to 24), open(main), min = 7),
        line("motorway-edge", "transportation", c.bigEdge, size(5 to 0.8, 14 to 7.5, 18 to 27), open(oneOf("class", "motorway")), min = 5),
        line("small", "transportation", c.road, size(12.5 to 0.4, 14 to 2, 18 to 13), open(small), min = 12),
        line("medium", "transportation", c.road, size(9 to 0.4, 14 to 3.8, 18 to 18), open(medium), min = 9),
        line("main", "transportation", c.big, size(7 to 0.4, 14 to 5, 18 to 22), open(main), min = 7),
        line("motorway", "transportation", c.big, size(5 to 0.4, 14 to 6, 18 to 25), open(oneOf("class", "motorway")), min = 5),
        line("rail", "transportation", c.rail, size(10 to 0.6, 16 to 2), open(oneOf("class", "rail", "transit")), min = 10, more = ""","line-dasharray":[4,2]""", cap = "butt"),
        line("ferry", "transportation", c.river, size(8 to 0.6, 16 to 1.6), oneOf("class", "ferry"), more = ""","line-dasharray":[3,3]""", cap = "butt"),
        line("state", "boundary", c.border, size(4 to 0.5, 12 to 1.4), """["all",["==",["get","admin_level"],4],["!=",["get","maritime"],1]]""", min = 3, more = ""","line-dasharray":[4,2],"line-opacity":0.7""", cap = "butt"),
        line("country", "boundary", c.border, size(2 to 0.6, 12 to 2.2), """["all",["==",["get","admin_level"],2],["!=",["get","maritime"],1]]"""),
        text("river-name", "waterway", c.waterText, c.halo, "12", min = 12, layout = ALONG),
        text("lake-name", "water_name", c.waterText, c.halo, size(4 to 12, 14 to 14)),
        text("road-name", "transportation_name", c.soft, c.halo, size(12 to 11, 17 to 14), """["!",${oneOf("class", "path", "track")}]""", min = 12, layout = ALONG),
        text("path-name", "transportation_name", c.path, c.halo, "12", oneOf("class", "path", "track"), min = 13, layout = ALONG),
        text("peak", "mountain_peak", c.soft, c.halo, "12", min = 11),
        text("useful", "poi", c.soft, c.halo, "12", """["all",${oneOf("class", "campsite", "drinking_water", "information", "hospital", "toilets", "parking", "park", "lodging", "attraction", "shelter")},["has","name"]]""", min = 15),
        text("park-name", "park", c.soft, c.halo, "12", shape("Point"), min = 9),
        text("hamlet", "place", c.soft, c.halo, size(11 to 11, 16 to 14), oneOf("class", "hamlet", "suburb", "neighbourhood", "quarter", "isolated_dwelling", "island"), min = 11),
        text("village", "place", c.text, c.halo, size(8 to 11, 14 to 16), oneOf("class", "village"), min = 9),
        text("town-name", "place", c.text, c.halo, size(6 to 11, 14 to 18), oneOf("class", "town"), min = 7),
        text("state-name", "place", c.soft, c.halo, size(4 to 11, 7 to 14), oneOf("class", "state", "province"), min = 4, max = 8, layout = ""","text-letter-spacing":0.08"""),
        text("city", "place", c.text, c.halo, size(4 to 12, 12 to 21), oneOf("class", "city"), min = 4, max = 15),
        text("country-name", "place", c.text, c.halo, size(1 to 10, 6 to 16), oneOf("class", "country"), max = 8),
    )
    return """
{"version":8,"name":"ROAM streets",
"sources":{"base":{"type":"vector","tiles":["$STREETS_TILES"],"minzoom":0,"maxzoom":14,"attribution":"OpenFreeMap © OpenMapTiles Data from OpenStreetMap"}},
"glyphs":"$GLYPHS",
"layers":[
${layers.joinToString(",\n")}
]}
""".trim()
}

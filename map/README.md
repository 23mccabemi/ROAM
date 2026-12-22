# Map styles

`streets.json`, `topo.json` and `satellite.json` are the styles ROAM's offline download reads. MapLibre
only accepts a web address there, so the app points it at the copies on the `main` branch. The app shows the
same styles from memory (`MapStyles.kt`), so the map itself doesn't need these files.

Both have to name the same tile addresses, or saved tiles won't be found without signal. `AreasTest`
fails when they differ. Don't edit the files by hand: change `MapStyles.kt` and write `styleJson(map, dark = false)` here.

## Sources and terms

Checked December 2026.

| Map | Source | Coverage | Offline use | Credit |
| --- | --- | --- | --- | --- |
| Streets | [OpenFreeMap](https://openfreemap.org), data from [OpenStreetMap](https://www.openstreetmap.org/copyright) in the [OpenMapTiles](https://www.openmaptiles.org/) schema | Worldwide | [Allowed](https://openfreemap.org/tos/) up to 3,000 tiles and 50 MB per download, with at most 4 connections or MapLibre Native's own download, and a User-Agent that names the app | OpenFreeMap © OpenMapTiles Data from OpenStreetMap |
| Topographic | [USGSTopo](https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer), The National Map | US and territories, to zoom 16 | [Public domain, no restrictions](https://www.usgs.gov/faqs/what-are-terms-uselicensing-map-services-and-data-national-map) | Map services and data available from U.S. Geological Survey, National Geospatial Program. |
| Satellite | [USGSImageryOnly](https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer), The National Map | US and territories, to zoom 16 | As above | As above |

How ROAM keeps to them (`Areas.kt`, `TileHttp.kt`):

- Streets: 3,000 tiles and 50 MB per area, and a download stops if it passes 50 MB. USGS has no limit, so ROAM sets 6,000 tiles and 250 MB.
- Every saved area is started by a person. Saving uses at most 4 connections.
- Requests say `ROAM/<version> (+https://github.com/23mccabemi/ROAM)`.
- The credit is always on the map. A tap shows it in full with links.

## Why the streets address says "latest"

OpenFreeMap's normal tile address contains a date that changes every week. Tiles saved under one date
can't be found under the next. Its server gives the current tiles for any name it doesn't know, and that is
[deliberate](https://github.com/hyperknot/openfreemap/blob/main/linux_host/linux_host_lib/nginx_config_gen.py),
so ROAM uses `/planet/latest/`, which never changes.

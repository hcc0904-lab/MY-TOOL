package com.bustool.bus1878

import android.content.Context
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RouteMeta(
    val key: String,
    val code: String,
    val direction: String,
    val shortLabel: String,
    val title: String,
    val colorHex: String,
    val isWeekendOnly: Boolean = false
) {
    val colorInt: Int get() = Color.parseColor(colorHex)
}

data class WidgetRouteRow(
    val key: String,
    val title: String,
    val colorHex: String,
    val summaryState: String,
    val summaryText: String,
    val detailText: String
)

object Bus1878Repository {
    private const val BASE_API_URL = "https://www.taiwanbus.tw/eBUSPage/Query/ws/getRData.ashx"
    private const val PREFS_NAME = "bus1878_widget_prefs"
    private const val KEY_WIDGET_CACHE = "widget_cache_json"
    private const val KEY_GEOMETRY_CACHE = "geometry_cache_json"
    private const val KEY_GEOMETRY_TS = "geometry_cache_ts"
    private const val GEOMETRY_TTL_MS = 6L * 3600L * 1000L

    val ROUTES: List<RouteMeta> = listOf(
        RouteMeta("187801", "1878", "去程", "1878 去", "1878 往宜蘭轉運站", "#0EA5E9"),
        RouteMeta("187802", "1878", "返程", "1878 返", "1878 往圓山轉運站(玉門)", "#F97316"),
        RouteMeta("1878A1", "1878A", "去程", "1878A 去", "1878A 往宜蘭轉運站 [假日]", "#8B5CF6", true),
        RouteMeta("1878A2", "1878A", "返程", "1878A 往圓山", "1878A 往圓山轉運站 [假日]", "#EC4899", true),
        RouteMeta("1878B1", "1878B", "去程", "1878B 去", "1878B 南港→宜蘭轉運站", "#10B981"),
        RouteMeta("1878B2", "1878B", "返程", "1878B 返", "1878B 宜蘭→南港轉運站", "#14B8A6"),
        RouteMeta("1878C1", "1878C", "去程", "1878C 去", "1878C 南港→宜蘭 [假日]", "#6366F1", true),
        RouteMeta("1878C2", "1878C", "返程", "1878C 返", "1878C 宜蘭→南港 [假日]", "#A855F7", true)
    )

    private fun fetchApiJson(type: Int, key: String): JSONObject {
        val url = URL("$BASE_API_URL?type=$type&key=$key")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            setRequestProperty("Referer", "https://www.taiwanbus.tw/eBUSPage/Query/QueryResult.aspx?rno=18780&lan=C")
        }
        return conn.useInputStreamText().let { JSONObject(it) }
    }

    private fun HttpURLConnection.useInputStreamText(): String {
        return try {
            inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            disconnect()
        }
    }

    fun decodePolyline(encoded: String): JSONArray {
        val points = JSONArray()
        var index = 0
        val len = encoded.length
        var lat = 0
        var lng = 0

        while (index < len) {
            for (isLng in listOf(false, true)) {
                var shift = 0
                var result = 0
                while (index < len) {
                    val b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                val delta = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
                if (isLng) lng += delta else lat += delta
            }
            val pt = JSONArray()
            pt.put(lat / 1e5)
            pt.put(lng / 1e5)
            points.put(pt)
        }
        return points
    }

    private fun parseDoubleOrNull(raw: Any?): Double? {
        val s = raw?.toString()?.trim().orEmpty()
        if (s.isEmpty()) return null
        val v = s.toDoubleOrNull() ?: return null
        return if (v == 0.0) null else v
    }

    private fun parseRouteStatus(meta: RouteMeta, payload: JSONObject): JSONObject {
        val rawRows = payload.optJSONArray("data") ?: JSONArray()
        val rawStops = payload.optJSONArray("stop") ?: JSONArray()
        val rawCars = payload.optJSONArray("cars") ?: JSONArray()
        val disColorStr = payload.optString("disColor", "3分,2分,1分,即將進站,進站中,動態發車")
        val urgentTokens = disColorStr.split(",").map { it.trim() }.filter { it.isNotEmpty() }

        val addrBySid = mutableMapOf<String, String>()
        for (i in 0 until rawStops.length()) {
            val s = rawStops.optJSONObject(i) ?: continue
            val sid = s.optString("sid", "")
            if (sid.isNotEmpty()) addrBySid[sid] = s.optString("addr", "")
        }

        val stopsByIdx = linkedMapOf<String, JSONObject>()
        val approachingByIdx = linkedMapOf<String, MutableList<JSONObject>>()
        val carNextStop = mutableMapOf<String, JSONObject>()

        for (i in 0 until rawRows.length()) {
            val row = rawRows.optJSONObject(i) ?: continue
            val idxKey = row.optString("idx").ifEmpty {
                row.optString("sequence").ifEmpty { (stopsByIdx.size + 1).toString() }
            }
            val sid = row.optString("sid", "")
            val ptime = row.optString("ptime", "").trim()
            val carPlate = row.optString("car", "").trim()
            val obuId = row.optString("obu_id", "").trim()
            val isUrgent = ptime.isNotEmpty() && urgentTokens.any { ptime.contains(it) }

            if (!stopsByIdx.containsKey(idxKey)) {
                val seq = stopsByIdx.size + 1
                val stopObj = JSONObject().apply {
                    put("seq", seq)
                    put("idx", idxKey)
                    put("sid", sid)
                    put("name", row.optString("na", ""))
                    put("ename", row.optString("ena", ""))
                    put("addr", addrBySid[sid] ?: "")
                    put("lat", parseDoubleOrNull(row.opt("lat")) ?: JSONObject.NULL)
                    put("lon", parseDoubleOrNull(row.opt("lon")) ?: JSONObject.NULL)
                    put("ptime", ptime)
                    put("is_urgent", isUrgent)
                    put("approaching_cars", JSONArray())
                }
                stopsByIdx[idxKey] = stopObj
                approachingByIdx[idxKey] = mutableListOf()
            }

            if (carPlate.isNotEmpty()) {
                val list = approachingByIdx[idxKey]!!
                if (list.none { it.optString("car") == carPlate }) {
                    val carEntry = JSONObject().apply {
                        put("car", carPlate)
                        put("obu_id", obuId)
                        put("ptime", ptime)
                        put("is_accessible", row.optString("t", "0") == "1")
                        put("is_full", row.optBoolean("f", false))
                        put("is_urgent", isUrgent)
                    }
                    list.add(carEntry)
                    stopsByIdx[idxKey]!!.getJSONArray("approaching_cars").put(carEntry)
                }

                val lookupKey = obuId.ifEmpty { carPlate }
                if (!carNextStop.containsKey(lookupKey)) {
                    carNextStop[lookupKey] = JSONObject().apply {
                        put("stop_name", row.optString("na", ""))
                        put("ptime", ptime)
                        put("is_accessible", row.optString("t", "0") == "1")
                        put("is_urgent", isUrgent)
                    }
                }
            }
        }

        val stopsArr = JSONArray()
        val ptimes = mutableListOf<String>()
        for (s in stopsByIdx.values) {
            stopsArr.put(s)
            val pt = s.optString("ptime", "")
            if (pt.isNotEmpty()) ptimes.add(pt)
        }

        val busesArr = JSONArray()
        for (i in 0 until rawCars.length()) {
            val c = rawCars.optJSONObject(i) ?: continue
            val lat = parseDoubleOrNull(c.opt("lat")) ?: continue
            val lon = parseDoubleOrNull(c.opt("lon")) ?: continue
            val carPlate = c.optString("car", "").trim()
            val obuId = c.optString("obu_id", "").trim()
            val lookupKey = obuId.ifEmpty { carPlate }
            val nextInfo = carNextStop[lookupKey] ?: carNextStop[carPlate] ?: JSONObject()

            busesArr.put(JSONObject().apply {
                put("car", carPlate)
                put("obu_id", obuId)
                put("lat", lat)
                put("lon", lon)
                put("dir", c.optString("dir", ""))
                put("is_full", c.optBoolean("f", false))
                put("is_accessible", nextInfo.optBoolean("is_accessible", false))
                put("next_stop", nextInfo.optString("stop_name", ""))
                put("eta", nextInfo.optString("ptime", ""))
                put("is_urgent", nextInfo.optBoolean("is_urgent", false))
                put("route_key", meta.key)
                put("route_code", meta.code)
                put("short_label", meta.shortLabel)
                put("route_title", meta.title)
                put("color", meta.colorHex)
            })
        }

        val isUnoperated = ptimes.isNotEmpty() && ptimes.all { it.contains("未營運") }
        var nextDeparture = ""
        if (busesArr.length() == 0 && !isUnoperated) {
            nextDeparture = ptimes.firstOrNull { !it.contains("未發車") && !it.contains("末班") }
                ?: ptimes.firstOrNull().orEmpty()
        }

        val (summaryState, summaryText) = when {
            busesArr.length() > 0 -> "running" to "${busesArr.length()} 輛行駛中"
            isUnoperated -> "unoperated" to "今日未營運"
            nextDeparture.isNotEmpty() -> "scheduled" to nextDeparture
            else -> "idle" to "目前無班次"
        }

        return JSONObject().apply {
            put("key", meta.key)
            put("code", meta.code)
            put("direction", meta.direction)
            put("short_label", meta.shortLabel)
            put("title", meta.title)
            put("color", meta.colorHex)
            put("is_weekend_only", meta.isWeekendOnly)
            put("server_time", payload.optString("time", ""))
            put("summary_state", summaryState)
            put("summary_text", summaryText)
            put("bus_count", busesArr.length())
            put("buses", busesArr)
            put("stops", stopsArr)
            put("error", JSONObject.NULL)
        }
    }

    suspend fun fetchAllStatuses(context: Context): JSONObject = withContext(Dispatchers.IO) {
        val routeResults = coroutineScope {
            ROUTES.map { meta ->
                async {
                    try {
                        val raw = fetchApiJson(4, meta.key)
                        parseRouteStatus(meta, raw)
                    } catch (e: Exception) {
                        JSONObject().apply {
                            put("key", meta.key)
                            put("code", meta.code)
                            put("direction", meta.direction)
                            put("short_label", meta.shortLabel)
                            put("title", meta.title)
                            put("color", meta.colorHex)
                            put("summary_state", "error")
                            put("summary_text", "讀取失敗")
                            put("bus_count", 0)
                            put("buses", JSONArray())
                            put("stops", JSONArray())
                            put("error", e.message ?: "Network error")
                        }
                    }
                }
            }.awaitAll()
        }

        val routesArr = JSONArray()
        var totalBuses = 0
        var updatedAt = ""
        for (r in routeResults) {
            routesArr.put(r)
            totalBuses += r.optInt("bus_count", 0)
            if (updatedAt.isEmpty()) {
                updatedAt = r.optString("server_time", "")
            }
        }
        if (updatedAt.isEmpty()) {
            updatedAt = SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(Date())
        }

        val bundle = JSONObject().apply {
            put("updated_at", updatedAt)
            put("total_buses", totalBuses)
            put("routes", routesArr)
        }

        saveWidgetCache(context, bundle)
        bundle
    }

    suspend fun fetchAllGeometries(context: Context, forceRefresh: Boolean = false): JSONObject =
        withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cachedJson = prefs.getString(KEY_GEOMETRY_CACHE, null)
            val cachedTs = prefs.getLong(KEY_GEOMETRY_TS, 0L)
            if (!forceRefresh && cachedJson != null && (System.currentTimeMillis() - cachedTs) < GEOMETRY_TTL_MS) {
                return@withContext JSONObject(cachedJson)
            }

            val geomResults = coroutineScope {
                ROUTES.map { meta ->
                    async {
                        try {
                            val raw = fetchApiJson(5, meta.key)
                            val data = raw.optJSONObject("data") ?: JSONObject()
                            val lines = data.optJSONArray("line") ?: JSONArray()
                            val polylines = JSONArray()
                            for (i in 0 until lines.length()) {
                                val seg = lines.optJSONObject(i) ?: continue
                                val li = seg.optString("li", "")
                                if (li.isNotEmpty()) polylines.put(decodePolyline(li))
                            }
                            val rawStops = data.optJSONArray("stop") ?: JSONArray()
                            val stops = JSONArray()
                            for (i in 0 until rawStops.length()) {
                                val s = rawStops.optJSONObject(i) ?: continue
                                val lat = parseDoubleOrNull(s.opt("lat")) ?: continue
                                val lon = parseDoubleOrNull(s.opt("lon")) ?: continue
                                stops.put(JSONObject().apply {
                                    put("seq", i + 1)
                                    put("sid", s.optString("sid", ""))
                                    put("name", s.optString("na", ""))
                                    put("addr", s.optString("addr", ""))
                                    put("lat", lat)
                                    put("lon", lon)
                                })
                            }
                            JSONObject().apply {
                                put("key", meta.key)
                                put("code", meta.code)
                                put("direction", meta.direction)
                                put("short_label", meta.shortLabel)
                                put("title", meta.title)
                                put("color", meta.colorHex)
                                put("polylines", polylines)
                                put("stops", stops)
                            }
                        } catch (_: Exception) {
                            JSONObject().apply {
                                put("key", meta.key)
                                put("code", meta.code)
                                put("direction", meta.direction)
                                put("short_label", meta.shortLabel)
                                put("title", meta.title)
                                put("color", meta.colorHex)
                                put("polylines", JSONArray())
                                put("stops", JSONArray())
                            }
                        }
                    }
                }.awaitAll()
            }

            val routesArr = JSONArray()
            geomResults.forEach { routesArr.put(it) }
            val bundle = JSONObject().apply { put("routes", routesArr) }

            prefs.edit()
                .putString(KEY_GEOMETRY_CACHE, bundle.toString())
                .putLong(KEY_GEOMETRY_TS, System.currentTimeMillis())
                .apply()

            bundle
        }

    private fun saveWidgetCache(context: Context, statusBundle: JSONObject) {
        val rowsArr = JSONArray()
        val routes = statusBundle.optJSONArray("routes") ?: JSONArray()
        for (i in 0 until routes.length()) {
            val r = routes.optJSONObject(i) ?: continue
            val detailText = buildWidgetDetailLine(r)
            rowsArr.put(JSONObject().apply {
                put("key", r.optString("key"))
                put("title", r.optString("title"))
                put("color", r.optString("color"))
                put("summary_state", r.optString("summary_state"))
                put("summary_text", r.optString("summary_text"))
                put("detail_text", detailText)
            })
        }

        val cache = JSONObject().apply {
            put("updated_at", statusBundle.optString("updated_at", "--:--"))
            put("total_buses", statusBundle.optInt("total_buses", 0))
            put("rows", rowsArr)
        }

        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_WIDGET_CACHE, cache.toString())
            .apply()
    }

    private fun buildWidgetDetailLine(route: JSONObject): String {
        val state = route.optString("summary_state")
        if (state == "unoperated") return "假日動線，今日未營運"
        if (state == "error") return "網路連線異常，點擊重試"

        val buses = route.optJSONArray("buses") ?: JSONArray()
        if (buses.length() > 0) {
            val parts = mutableListOf<String>()
            for (i in 0 until buses.length()) {
                val b = buses.optJSONObject(i) ?: continue
                val stop = b.optString("next_stop", "").ifEmpty { "行駛中" }
                val eta = b.optString("eta", "")
                val plate = b.optString("car", "")
                val fullMark = if (b.optBoolean("is_full", false)) "滿" else ""
                val item = buildString {
                    append(stop)
                    if (eta.isNotEmpty()) append(" $eta")
                    if (plate.isNotEmpty()) append("($plate$fullMark)")
                }
                parts.add(item)
            }
            return parts.joinToString(" · ")
        }

        val stops = route.optJSONArray("stops") ?: JSONArray()
        val stopParts = mutableListOf<String>()
        for (i in 0 until minOf(3, stops.length())) {
            val s = stops.optJSONObject(i) ?: continue
            val name = s.optString("name", "")
            val pt = s.optString("ptime", "")
            if (name.isNotEmpty() && pt.isNotEmpty()) {
                stopParts.add("$name $pt")
            }
        }
        return if (stopParts.isNotEmpty()) stopParts.joinToString(" · ") else "尚無預估到站資料"
    }

    fun readWidgetCache(context: Context): Triple<String, Int, List<WidgetRouteRow>> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_WIDGET_CACHE, null)
            ?: return Triple("尚未更新", 0, ROUTES.map {
                WidgetRouteRow(it.key, it.title, it.colorHex, "idle", "點擊更新", "點擊右上角 ⟳ 取得即時狀態")
            })

        return try {
            val json = JSONObject(raw)
            val updatedAt = json.optString("updated_at", "--:--")
            val totalBuses = json.optInt("total_buses", 0)
            val rowsJson = json.optJSONArray("rows") ?: JSONArray()
            val list = mutableListOf<WidgetRouteRow>()
            for (i in 0 until rowsJson.length()) {
                val obj = rowsJson.optJSONObject(i) ?: continue
                list.add(
                    WidgetRouteRow(
                        key = obj.optString("key"),
                        title = obj.optString("title"),
                        colorHex = obj.optString("color", "#0EA5E9"),
                        summaryState = obj.optString("summary_state", "idle"),
                        summaryText = obj.optString("summary_text", ""),
                        detailText = obj.optString("detail_text", "")
                    )
                )
            }
            Triple(updatedAt, totalBuses, list)
        } catch (_: Exception) {
            Triple("格式錯誤", 0, emptyList())
        }
    }
}

package com.michael.roam.engine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.michael.roam.model.*
import com.michael.roam.radio.LoraInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Everything ROAM remembers. One JSON row per thing, written in order on one background thread. */
class Store(context: Context, fileName: String? = "roam.db") : SQLiteOpenHelper(context, fileName, null, 1), Storage {
    private val writer = Executors.newSingleThreadExecutor { r -> java.lang.Thread(r, "roam-store") }

    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE rows(kind TEXT NOT NULL, id INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY(kind, id))")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun write(block: (SQLiteDatabase) -> Unit) {
        writer.execute {
            try { block(writableDatabase) } catch (e: Exception) { Log.e("ROAM", "Saving failed", e) }
        }
    }

    private fun put(kind: String, id: Long, json: () -> JSONObject) = write { db ->
        val row = ContentValues().apply { put("kind", kind); put("id", id); put("json", json().toString()) }
        db.insertWithOnConflict("rows", null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun delete(kind: String, id: Long) = write { it.delete("rows", "kind = ? AND id = ?", arrayOf(kind, id.toString())) }

    /** A row that can't be read is skipped: one bad message mustn't lock someone out of the app. */
    private fun <T> read(kind: String, parse: (JSONObject) -> T): List<T> {
        val out = ArrayList<T>()
        readableDatabase.rawQuery("SELECT json FROM rows WHERE kind = ? ORDER BY id", arrayOf(kind)).use { c ->
            while (c.moveToNext()) try { out += parse(JSONObject(c.getString(0))) } catch (e: Exception) { Log.e("ROAM", "Skipped a $kind", e) }
        }
        return out
    }

    override fun load(): Saved = read("state") { readSaved(it) }.firstOrNull() ?: Saved()
    override fun save(saved: Saved) = put("state", 0) { json(saved) }

    override fun members() = read("member") { readMember(it) }
    override fun messages() = read("message") { readMessage(it) }
    override fun places() = read("place") { readPlace(it) }
    override fun crewSos() = read("sos") { readCrewSos(it) }

    override fun reach() = read("reach") { readReach(it) }
    override fun put(cell: ReachCell) = put("reach", cell.id) { json(cell) }
    override fun deleteReach(id: Long) = delete("reach", id)
    override fun wipeReach() = write { it.delete("rows", "kind = 'reach'", null) }

    override fun put(member: Member) = put("member", member.node) { json(member) }
    override fun put(message: Message) = put("message", message.id) { json(message) }
    override fun put(place: Place) = put("place", place.id) { json(place) }
    override fun put(sos: CrewSos) = put("sos", sos.node) { json(sos) }

    override fun deleteMember(node: NodeNum) = delete("member", node)
    override fun deleteMessage(id: Long) = delete("message", id)
    override fun deletePlace(id: Long) = delete("place", id)
    override fun deleteSos(node: NodeNum) = delete("sos", node)

    override fun wipeCrewData() = write { it.delete("rows", "kind <> 'state'", null) }

    /** Waits for everything asked for so far. For tests. */
    fun flush() { writer.submit {}.get() }
}

// ---- JSON. Missing fields fall back to defaults, so adding one later needs no migration.

private fun JSONObject.longOrNull(key: String): Long? = if (isNull(key)) null else getLong(key)
private fun JSONObject.intOrNull(key: String): Int? = if (isNull(key)) null else getInt(key)
private fun JSONObject.floatOrNull(key: String): Float? = if (isNull(key)) null else getDouble(key).toFloat()
private fun JSONObject.textOrNull(key: String): String? = if (isNull(key)) null else getString(key)

private inline fun <reified T : Enum<T>> JSONObject.enum(key: String, fallback: T): T =
    enumValues<T>().firstOrNull { it.name == optString(key) } ?: fallback

private fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { (k, v) -> if (v != null) put(k, v) } }
private fun <T> JSONArray?.items(read: JSONArray.(Int) -> T): List<T> = if (this == null) emptyList() else List(length()) { read(it) }

private fun json(p: GeoPoint) = obj("lat" to p.lat, "lon" to p.lon)
private fun readPoint(o: JSONObject?) = o?.let { GeoPoint(it.getDouble("lat"), it.getDouble("lon")) }

private fun json(f: Fix) = json(f.point).apply {
    put("time", f.timeMs)
    f.accuracyM?.let { put("acc", it.toDouble()) }
    f.altitudeM?.let { put("alt", it) }
}
private fun readFix(o: JSONObject?) = o?.let { Fix(GeoPoint(it.getDouble("lat"), it.getDouble("lon")), it.getLong("time"), it.floatOrNull("acc"), it.intOrNull("alt")) }

internal fun json(m: Member) = obj(
    "node" to m.node, "name" to m.name, "user" to m.userId, "color" to m.color, "status" to m.status, "fix" to m.fix?.let(::json),
    "heard" to m.lastHeardMs, "phone" to m.phoneBattery, "radio" to m.radioBattery, "hops" to m.hops, "snr" to m.snr?.toDouble(),
    "key" to m.canMessagePrivately, "muted" to m.muted, "moving" to m.moving,
)

internal fun readMember(o: JSONObject) = Member(
    o.getLong("node"), o.getString("name"), o.longOrNull("user"), o.optInt("color"), o.optString("status"), readFix(o.optJSONObject("fix")),
    lastHeardMs = o.optLong("heard"), phoneBattery = o.intOrNull("phone"), radioBattery = o.intOrNull("radio"), hops = o.intOrNull("hops"), snr = o.floatOrNull("snr"),
    canMessagePrivately = o.optBoolean("key"), muted = o.optBoolean("muted"), moving = o.optBoolean("moving"),
)

internal fun json(r: ReachCell) = obj("id" to r.id, "point" to json(r.point), "good" to r.good, "none" to r.none, "last" to r.lastMs)
internal fun readReach(o: JSONObject) = ReachCell(o.getLong("id"), readPoint(o.getJSONObject("point"))!!, o.optInt("good"), o.optInt("none"), o.optLong("last"))

private fun json(a: CheckAnswer) = obj("ok" to a.ok, "time" to a.timeMs)
private fun readAnswer(o: JSONObject?) = o?.let { CheckAnswer(it.getBoolean("ok"), it.getLong("time")) }
private fun json(c: CheckIn) = obj(
    "id" to c.id, "by" to c.by, "name" to c.byName, "mine" to c.mine, "started" to c.startedMs, "asked" to c.askedMs,
    "answers" to JSONObject().apply { c.answers.forEach { (n, a) -> put(n.toString(), json(a)) } }, "my" to c.myAnswer?.let(::json), "sent" to c.answerSent,
)
private fun readCheckIn(o: JSONObject): CheckIn {
    val answers = LinkedHashMap<NodeNum, CheckAnswer>()
    o.optJSONObject("answers")?.let { all -> all.keys().forEach { k -> readAnswer(all.getJSONObject(k))?.let { answers[k.toLong()] = it } } }
    return CheckIn(
        o.getInt("id"), o.getLong("by"), o.optString("name"), o.optBoolean("mine"), o.getLong("started"), answers,
        readAnswer(o.optJSONObject("my")), o.optBoolean("sent"), o.optLong("asked"),
    )
}

internal fun json(m: Message) = obj(
    "id" to m.id, "packet" to m.packetId, "thread" to m.thread, "from" to m.from, "name" to m.fromName, "color" to m.fromColor,
    "mine" to m.mine, "text" to m.text, "time" to m.timeMs, "kind" to m.kind.name, "delivery" to m.delivery.name, "problem" to m.problem,
    "reply" to m.replyToPacket, "point" to m.point?.let(::json), "place" to m.placeId,
    "reactions" to m.reactions.takeIf { it.isNotEmpty() }?.let { all -> JSONObject().apply { all.forEach { (emoji, names) -> put(emoji, JSONArray(names)) } } },
)

internal fun readMessage(o: JSONObject): Message {
    val reactions = LinkedHashMap<String, List<String>>()
    o.optJSONObject("reactions")?.let { r -> r.keys().forEach { emoji -> reactions[emoji] = r.getJSONArray(emoji).items { getString(it) } } }
    return Message(
        o.getLong("id"), o.optLong("packet"), o.getLong("thread"), o.getLong("from"), o.optString("name"), o.optInt("color"),
        o.optBoolean("mine"), o.optString("text"), o.getLong("time"), o.enum("kind", MessageKind.TEXT), o.enum("delivery", Delivery.SENT),
        o.textOrNull("problem"), o.longOrNull("reply"), reactions, readPoint(o.optJSONObject("point")), o.longOrNull("place"),
    )
}

internal fun json(p: Place) = obj(
    "id" to p.id, "kind" to p.kind.name, "name" to p.name, "point" to json(p.point), "by" to p.by, "byName" to p.byName,
    "time" to p.timeMs, "expires" to p.expiresMs,
)

internal fun readPlace(o: JSONObject) = Place(
    o.getLong("id"), o.enum("kind", PlaceKind.NOTE), o.optString("name"), readPoint(o.getJSONObject("point"))!!,
    o.getLong("by"), o.optString("byName"), o.getLong("time"), o.longOrNull("expires"),
)

internal fun json(s: CrewSos) = obj(
    "node" to s.node, "name" to s.name, "started" to s.startedMs, "heard" to s.lastHeardMs, "fix" to s.fix?.let(::json),
    "silenced" to s.silenced, "coming" to s.iAmComing,
)

internal fun readCrewSos(o: JSONObject) = CrewSos(
    o.getLong("node"), o.optString("name"), o.getLong("started"), o.getLong("heard"), readFix(o.optJSONObject("fix")),
    o.optBoolean("silenced"), o.optBoolean("coming"),
)

private fun json(l: LoraInfo) = obj("usePreset" to l.usePreset, "preset" to l.preset, "region" to l.region, "hops" to l.hopLimit, "slot" to l.channelNum)
private fun readLora(o: JSONObject?) = o?.let { LoraInfo(it.getBoolean("usePreset"), it.getInt("preset"), it.getInt("region"), it.getInt("hops"), it.getInt("slot")) }

private fun json(map: Map<Long, Long>) = JSONObject().apply { map.forEach { (k, v) -> put(k.toString(), v) } }
private fun readLongs(o: JSONObject?): Map<Long, Long> {
    val out = HashMap<Long, Long>()
    o?.keys()?.forEach { out[it.toLong()] = o.getLong(it) }
    return out
}

internal fun json(s: Saved) = obj(
    "name" to s.name, "color" to s.color, "status" to s.status, "sharing" to s.sharing,
    "settings" to s.settings.let { obj("pace" to it.pace.name, "theme" to it.theme.name, "map" to it.baseMap.name, "units" to it.units.name, "autoUpdate" to it.autoUpdate, "loudLight" to it.loudLight, "far" to it.farMeters, "quiet" to it.quietMinutes, "range" to it.rangeLog, "rangeMap" to it.rangeOnMap) },
    "userId" to s.userId, "node" to s.node, "radio" to s.radioAddress, "radioWanted" to s.radioWanted,
    "crew" to s.crew?.let { obj("name" to it.name, "key" to it.sealedKey, "channel" to it.channelName, "lora" to it.lora?.let(::json), "mine" to it.mine, "link" to it.sealedLink) },
    "backups" to JSONObject().apply {
        s.backups.forEach { (address, c) ->
            put(address, obj("role" to c.role, "name" to c.name, "psk" to c.sealedPsk, "precision" to c.positionPrecision, "raw" to c.sealedRaw, "lora" to c.lora?.let(::json), "tries" to c.tries))
        }
    },
    "marks" to json(s.readMarks), "mutes" to JSONArray(s.mutes),
    "mySos" to s.mySos?.let {
        obj(
            "started" to it.startedMs, "last" to it.lastSentMs, "times" to it.timesSent, "relayed" to it.relayed,
            "seen" to JSONArray(it.seenBy), "coming" to JSONArray(it.coming), "fix" to it.fix?.let(::json), "problem" to it.problem,
        )
    },
    "mySosFirst" to s.mySosFirstSentMs, "mySosMessage" to s.mySosMessage, "mySosTried" to s.mySosTried,
    "safe" to s.safe?.let { obj("message" to it.message, "times" to it.times, "next" to it.nextMs) },
    "closedSos" to json(s.closedSos), "sosCalls" to json(s.sosCalls), "notSame" to JSONArray(s.notSamePerson.map { (a, b) -> JSONArray(listOf(a, b)) }),
    "hidden" to JSONArray(s.hiddenPlaces), "removals" to JSONArray(s.placeRemovals.map { json(it) }),
    "profileSent" to s.profileSent, "profileSentAt" to s.profileSentMs,
    "sentPoint" to s.sentPoint?.let(::json), "sentPointAt" to s.sentPointMs, "lastFix" to s.lastFix?.let(::json),
    "checkIn" to s.checkIn?.let(::json),
)

internal fun readSaved(o: JSONObject): Saved {
    val settings = o.optJSONObject("settings") ?: JSONObject()
    val defaults = Settings()
    val backups = LinkedHashMap<String, SavedChannel>()
    o.optJSONObject("backups")?.let { all ->
        all.keys().forEach { address ->
            val c = all.getJSONObject(address)
            backups[address] = SavedChannel(c.getInt("role"), c.optString("name"), c.getString("psk"), c.intOrNull("precision"), c.textOrNull("raw"), readLora(c.optJSONObject("lora")), c.optInt("tries"))
        }
    }
    return Saved(
        name = o.optString("name"), color = o.optInt("color"), status = o.optString("status"), sharing = o.optBoolean("sharing", true),
        settings = Settings(
            settings.enum("pace", defaults.pace), settings.enum("theme", defaults.theme), settings.enum("map", defaults.baseMap),
            settings.enum("units", defaults.units), settings.optBoolean("autoUpdate", defaults.autoUpdate), settings.optBoolean("loudLight", defaults.loudLight),
            settings.optInt("far"), settings.optInt("quiet"), settings.optBoolean("range"), settings.optBoolean("rangeMap", true),
        ),
        userId = o.optLong("userId"), node = o.optLong("node"), radioAddress = o.textOrNull("radio"), radioWanted = o.optBoolean("radioWanted"),
        crew = o.optJSONObject("crew")?.let {
            SavedCrew(it.getString("name"), it.getString("key"), it.optString("channel"), readLora(it.optJSONObject("lora")), it.optBoolean("mine"), it.textOrNull("link"))
        },
        backups = backups,
        readMarks = readLongs(o.optJSONObject("marks")), mutes = o.optJSONArray("mutes").items { getLong(it) }.toSet(),
        mySos = o.optJSONObject("mySos")?.let {
            MySos(
                it.getLong("started"), it.longOrNull("last"), it.optInt("times"), it.optBoolean("relayed"),
                it.optJSONArray("seen").items { i -> getString(i) }, it.optJSONArray("coming").items { i -> getString(i) }, readFix(it.optJSONObject("fix")), it.textOrNull("problem"),
            )
        },
        mySosFirstSentMs = o.longOrNull("mySosFirst"), mySosMessage = o.optLong("mySosMessage"), mySosTried = o.optBoolean("mySosTried"),
        safe = o.optJSONObject("safe")?.let { SafeOwed(it.getLong("message"), it.optInt("times"), it.optLong("next")) },
        closedSos = readLongs(o.optJSONObject("closedSos")), sosCalls = readLongs(o.optJSONObject("sosCalls")),
        notSamePerson = o.optJSONArray("notSame").items { getJSONArray(it).let { p -> p.getLong(0) to p.getLong(1) } }.toSet(),
        hiddenPlaces = o.optJSONArray("hidden").items { getLong(it) }.toSet(),
        placeRemovals = o.optJSONArray("removals").items { readPlace(getJSONObject(it)) },
        profileSent = o.optString("profileSent"), profileSentMs = o.optLong("profileSentAt"),
        sentPoint = readPoint(o.optJSONObject("sentPoint")), sentPointMs = o.optLong("sentPointAt"), lastFix = readFix(o.optJSONObject("lastFix")),
        checkIn = o.optJSONObject("checkIn")?.let(::readCheckIn),
    )
}

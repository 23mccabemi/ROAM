package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.model.Thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A pretend group, for trying the app without a radio. It's given no radio, no storage and no notifications, so it
 * can't send, save or sound anything: everything here is gone when it's left. SOS does nothing at all, and the
 * screens say so.
 *
 * The user's own position and compass are used to look around with, through [realMe]. They're only read.
 */
class PracticeRoam(
    private val realMe: StateFlow<Me>,
    settings: Settings,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val compass: (Boolean) -> Unit = {},
) : RoamApi {
    /** Someone pretend. They walk round and round [atX], [atY], in meters from the middle. */
    private class Actor(
        val node: NodeNum, val name: String, val color: Int, val atX: Double, val atY: Double, val round: Double, val lapS: Double,
        val status: String = "", val quietMin: Int? = null, val replies: List<String>,
    )

    private val start = clock.now()
    private val middle = realMe.value.fix?.point ?: FALLBACK
    private val actors = listOf(
        Actor(1, "Ana", 1, 260.0, 180.0, 90.0, 420.0, "Heading back", replies = listOf("On my way", "Two minutes", "I see the trail sign")),
        Actor(2, "Dev", 2, -220.0, 60.0, 140.0, 600.0, replies = listOf("Sounds good", "Grabbing water first", "Where are you now?")),
        Actor(3, "Wren", 3, 60.0, -30.0, 0.0, 1.0, "At camp", replies = listOf("I'm at camp", "I'll wait here", "Got it")),
        Actor(4, "Luis", 4, 80.0, -50.0, 0.0, 1.0, "At camp", replies = listOf("Same, at camp", "OK")),
        Actor(5, "Theo", 5, -480.0, -420.0, 0.0, 1.0, quietMin = 38, replies = emptyList()),
    )
    private var turn = 0
    private var lastId = start
    private var asked = 0
    private val marks = HashMap<ThreadId, Long>()

    override val me = MutableStateFlow(mine())
    /** No link: an invite to a group that isn't there would only confuse whoever gets it. */
    override val crew = MutableStateFlow<Crew?>(Crew("Practice group", ""))
    override val radio = MutableStateFlow(READY)
    override val members = MutableStateFlow(actors.map { member(it, start - 20 * SECOND) })
    private val chats = HashMap<ThreadId, MutableStateFlow<List<Message>>>()
    override val threads = MutableStateFlow<List<Thread>>(emptyList())
    override val places = MutableStateFlow(
        listOf(Place(1, PlaceKind.CAMP, "Camp", point(70.0, -10.0), 3, "Wren", start - HOUR), Place(2, PlaceKind.WARNING, "Loose rocks", point(170.0, 300.0), 1, "Ana", start - 20 * MINUTE)),
    )
    override val settings = MutableStateFlow(settings)
    override val mySos = MutableStateFlow<MySos?>(null)
    override val crewSos = MutableStateFlow<List<CrewSos>>(emptyList())
    override val request = MutableStateFlow<LocationRequest?>(null)
    override val finding = MutableStateFlow<Finding?>(null)
    override val closeBy = MutableStateFlow<CloseBy?>(null)
    override val lightRequest = MutableStateFlow<LightRequest?>(null)
    override val checkIn = MutableStateFlow<CheckIn?>(null)
    override val reach = MutableStateFlow<List<ReachCell>>(emptyList())
    override val found = MutableStateFlow<List<FoundRadio>>(emptyList())
    override val scanning = MutableStateFlow(false)
    override val samePerson = MutableStateFlow<Pair<Member, Member>?>(null)
    override val sent = MutableSharedFlow<ThreadId>(extraBufferCapacity = 8)
    override val notices = MutableSharedFlow<String>(extraBufferCapacity = 8)

    init {
        say(actors[2], GROUP, "Camp is set up by the big oak", 9 * MINUTE)
        say(actors[0], GROUP, "Nice. Heading back now", 3 * MINUTE)
        read(GROUP)
        scope.launch { realMe.collect { me.value = me.value.copy(fix = it.fix ?: pretendFix(), headingDeg = it.headingDeg) } }
        scope.launch { while (true) { clock.sleep(15 * SECOND); actors.forEachIndexed { i, a -> if (a.round > 0 && ((clock.now() - start) / (15 * SECOND)) % 2 == i % 2L) hear(a) } } }
    }

    private fun mine() = realMe.value.let { Me(it.name.ifBlank { "You" }, it.color, "", true, it.fix ?: pretendFix(), it.headingDeg) }
    private fun pretendFix() = Fix(middle, clock.now(), 6f)
    private fun point(x: Double, y: Double) = GeoPoint(middle.lat + y / 111_320, middle.lon + x / (111_320 * cos(Math.toRadians(middle.lat))))

    private fun fix(a: Actor, at: Long): Fix {
        if (a.quietMin != null) return Fix(point(a.atX, a.atY), start - a.quietMin * MINUTE, 25f)
        val angle = 2 * PI * ((at - start) / 1000.0) / a.lapS + a.color
        return Fix(point(a.atX + a.round * cos(angle), a.atY + a.round * sin(angle)), at, 8f)
    }

    private fun member(a: Actor, at: Long): Member {
        val fix = fix(a, at)
        return Member(a.node, a.name, a.node, a.color, a.status, fix, fix.timeMs, 95 - a.color * 9, 90 - a.color * 7, if (a.quietMin == null) a.color % 2 else 2, 6f, true, moving = a.round > 0)
    }

    private fun hear(a: Actor) {
        if (a.quietMin != null) return
        members.value = members.value.map { if (it.node == a.node) member(a, clock.now()).copy(muted = it.muted) else it }
    }

    private fun later(ms: Long, block: () -> Unit) { scope.launch { clock.sleep(ms); block() } }

    // ---- Chat

    override fun messages(thread: ThreadId) = chats.getOrPut(thread) { MutableStateFlow(emptyList()) }

    private fun add(m: Message) {
        val flow = messages(m.thread)
        flow.value = flow.value.filter { it.id != m.id } + m
        publish()
    }

    private fun publish() {
        val order = listOf(GROUP) + chats.keys.filter { it != GROUP }
        threads.value = order.mapNotNull { id ->
            val list = messages(id).value
            if (id != GROUP && list.isEmpty()) return@mapNotNull null
            Thread(id, if (id == GROUP) "Practice group" else actors.first { it.node == id }.name, list.lastOrNull(), list.count { !it.mine && it.id > (marks[id] ?: 0) }, false)
        }
    }

    private fun nextId(): Long { lastId = maxOf(lastId + 1, clock.now()); return lastId }

    private fun say(a: Actor, thread: ThreadId, text: String, ago: Long = 0) =
        add(Message(nextId(), nextId(), thread, a.node, a.name, a.color, false, text, clock.now() - ago))

    override fun send(thread: ThreadId, text: String, replyToPacket: Long?) {
        val m = Message(nextId(), nextId(), thread, ME, me.value.name, me.value.color, true, text, clock.now(), delivery = Delivery.SENDING, replyToPacket = replyToPacket)
        add(m)
        arrive(m)
        val who = if (thread == GROUP) actors[turn % 4] else actors.first { it.node == thread }
        if (who.replies.isEmpty()) return
        val reply = who.replies[turn++ % who.replies.size]
        later(5 * SECOND) { hear(who); say(who, thread, reply) }
    }

    private fun arrive(m: Message) {
        later(SECOND) { sent.tryEmit(m.thread) }
        // Theo is out of touch, so a private message to him shows what that looks like.
        val lost = actors.any { it.node == m.thread && it.quietMin != null }
        later(3 * SECOND) { add(m.copy(delivery = if (lost) Delivery.FAILED else if (m.thread == GROUP) Delivery.RELAYED else Delivery.DELIVERED, problem = "No reply from their radio.".takeIf { lost })) }
    }

    override fun react(message: Message, emoji: String) = add(message.copy(reactions = message.reactions + (emoji to (message.reactions[emoji].orEmpty() + me.value.name).distinct())))
    override fun retry(message: Message) { val m = message.copy(delivery = Delivery.SENDING, problem = null, timeMs = clock.now()); add(m); arrive(m) }
    override fun delete(message: Message) { messages(message.thread).let { f -> f.value = f.value.filter { it.id != message.id } }; publish() }
    override fun markRead(thread: ThreadId) = read(thread)
    private fun read(thread: ThreadId) { marks[thread] = lastId; publish() }
    override fun setMuted(thread: ThreadId, muted: Boolean) { members.value = members.value.map { if (it.node == thread) it.copy(muted = muted) else it } }

    // ---- People

    override fun askLocation(node: NodeNum) {
        sent.tryEmit(node)
        val a = actors.firstOrNull { it.node == node } ?: return
        if (finding.value?.node == node) finding.value = Finding(node, FindStep.ASKING)
        later(3 * SECOND) {
            hear(a)
            if (finding.value?.node == node) finding.value = Finding(node, if (a.quietMin != null) FindStep.NO_ANSWER else if (a.round > 0) FindStep.FRESH else FindStep.STILL)
        }
    }

    override fun askEveryone() {
        if (request.value != null) return
        sent.tryEmit(GROUP)
        val now = clock.now()
        request.value = LocationRequest(now, actors.size, emptySet())
        actors.filter { it.quietMin == null }.forEachIndexed { i, a -> later((2 + 2L * i) * SECOND) { hear(a); request.value = request.value?.let { it.copy(answered = it.answered + a.node) } } }
        later(20 * SECOND) { request.value = null }
    }

    override fun setFinding(node: NodeNum?) {
        if (node == null) { finding.value = null; return }
        if (finding.value?.node == node) return
        finding.value = Finding(node, FindStep.ASKING)
        askLocation(node)
    }

    // Wren and Luis are close enough to try the last stretch with. Their signal comes and goes as if you were walking.
    private var search = 0

    override fun seek(node: NodeNum?) {
        val mine = ++search
        val a = actors.firstOrNull { it.node == node && it.round == 0.0 && it.quietMin == null }
        closeBy.value = if (node == null) null else CloseBy(node, listening = a != null)
        if (a == null) return
        scope.launch {
            var step = 0
            while (search == mine) {
                clock.sleep(SECOND)
                if (search != mine) return@launch
                step++
                val wave = sin(step / 6.0)
                val going = cos(step / 6.0)
                closeBy.value = closeBy.value?.copy(strength = (0.62 + 0.3 * wave).toFloat(), trend = if (going > 0.4) Trend.WARMER else if (going < -0.4) Trend.COLDER else Trend.STEADY)
            }
        }
    }

    override fun askLight(node: NodeNum) {
        val mine = search
        fun state(s: LightState?) { closeBy.value = closeBy.value?.takeIf { it.node == node }?.copy(light = s) ?: closeBy.value }
        state(LightState.ASKED)
        later(4 * SECOND) { if (search == mine && closeBy.value?.light == LightState.ASKED) state(LightState.LIT) }
    }
    override fun stopLight() { closeBy.value = closeBy.value?.copy(light = null) }
    override fun answerLight(yes: Boolean) = Unit

    override fun startCheckIn() {
        val now = clock.now()
        sent.tryEmit(GROUP)
        val id = ++asked
        checkIn.value = CheckIn(id, ME, me.value.name, true, now)
        actors.filter { it.quietMin == null }.forEachIndexed { i, a ->
            later((3 + 3L * i) * SECOND) { checkIn.value?.takeIf { it.id == id }?.let { checkIn.value = it.copy(answers = it.answers + (a.node to CheckAnswer(true, clock.now()))) } }
        }
    }
    override fun answerCheckIn(ok: Boolean) = Unit
    override fun closeCheckIn() { checkIn.value = null }
    override fun clearReach() = Unit
    override fun mergeMembers(old: NodeNum, new: NodeNum) = Unit
    override fun dismissSamePerson() = Unit
    override fun removeMember(node: NodeNum) { members.value = members.value.filter { it.node != node } }

    override fun addPlace(kind: PlaceKind, name: String, point: GeoPoint, hours: Int?) {
        val now = clock.now()
        val p = Place(nextId(), kind, name.ifBlank { kind.label }, point, ME, me.value.name, now, hours?.let { now + it * HOUR })
        places.value += p
        val m = Message(nextId(), nextId(), GROUP, ME, me.value.name, me.value.color, true, p.name, now, MessageKind.PLACE, Delivery.SENDING, point = point, placeId = p.id)
        add(m)
        arrive(m)
    }
    override fun removePlace(id: Long) { places.value = places.value.filter { it.id != id } }

    // ---- Me and the pretend radio

    override fun setProfile(name: String, color: Int) { me.value = me.value.copy(name = name, color = color) }
    override fun setStatus(text: String) { me.value = me.value.copy(status = text) }
    override fun setSharing(on: Boolean) { me.value = me.value.copy(sharing = on) }
    override fun changeSettings(change: (Settings) -> Settings) { settings.value = change(settings.value) }
    override fun setCompass(on: Boolean) = compass(on)
    override fun permissionsChanged() = Unit
    override fun createCrew(name: String) = Unit
    override fun joinCrew(link: String) = false
    override fun leaveCrew() = Unit
    override fun startScan() = Unit
    override fun stopScan() = Unit
    override fun connect(address: String) { radio.value = READY }
    override fun reconnect() { radio.value = READY }
    override fun disconnect() { radio.value = READY.copy(state = LinkState.LOST) }
    override fun setUpRadio() = Unit
    override fun setRegion(code: Int) = Unit
    override fun setRadioName() = Unit
    override fun setScreenSeconds(seconds: Int) = Unit

    // ---- SOS is left out on purpose. Someone who needs help must never end up in a pretend one.

    override fun startSos() = Unit
    override fun endSos() = Unit
    override fun respondToSos(node: NodeNum) = Unit
    override fun silenceSos(node: NodeNum) = Unit
    override fun closeSos(node: NodeNum) = Unit

    private companion object {
        const val ME: NodeNum = 0x9999
        /** Carolina Beach State Park, for when the phone has no position. */
        val FALLBACK = GeoPoint(34.0487, -77.9074)
        val READY = RadioStatus(LinkState.READY, "Practice radio", 82, false, null, ME, crewChannelActive = true)
    }
}

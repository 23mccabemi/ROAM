package com.michael.roam.engine

import com.michael.roam.model.*
import com.michael.roam.radio.*
import com.michael.roam.ui.ageInSentence
import com.michael.roam.ui.distance
import com.michael.roam.ui.joinNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Turns packets into a crew and actions into packets.
 *
 * [scope] must run on a single thread. Every change happens there, in order, so nothing here needs
 * a lock. Rules that can stand alone live in Rules.kt.
 */
class RoamEngine(
    private val link: Radio,
    private val store: Storage,
    private val vault: Vault,
    private val location: LocationSource,
    private val alerts: Alerts,
    private val host: Host,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val random: Random = Random.Default,
    private val onError: (Throwable) -> Unit = {},
    nearby: Nearby = NoNearby,
) : RoamApi {

    private class CrewKey(val key: ByteArray, val link: String?)
    /** Handed to the radio, which hasn't said yet whether it took it. */
    private class Attempt(val id: Long, val sinceMs: Long)
    private class Flight(val message: Long, val group: Boolean, var sinceMs: Long)

    // ---- State. Touched only on the engine's thread once it runs.

    private var saved: Saved = store.load()
    private var crewKey: CrewKey? = null
    private val people = LinkedHashMap<NodeNum, Member>()
    private val chats = HashMap<ThreadId, List<Message>>()
    private val byId = HashMap<Long, Message>()
    private val placeMap = LinkedHashMap<Long, Place>()
    private lateinit var sosBook: SosBook
    private val pacer = PositionPacer(saved.sentPoint, saved.sentPointMs)

    /** Names and keys from the radio's database, for nodes that aren't crew. */
    private val knownNames = HashMap<NodeNum, String>()
    private val knownKeys = HashSet<NodeNum>()

    private val seenPackets = recent<Pair<NodeNum, Long>, Unit>(1000)
    private val flights = recent<Long, Flight>(500)
    /** Packets the map shows leaving, and who they're for. */
    private val shownPackets = recent<Long, ThreadId>(100)
    /** Every try of my running SOS, and whether the radio accepted it. */
    private val sosPackets = recent<Long, Boolean>(200)
    private val safePackets = recent<Long, Unit>(20)
    private val profilePackets = recent<Long, Unit>(20)
    private val positionPackets = recent<Long, Unit>(50)
    private val askPackets = recent<Long, String>(50)
    private val receipts = HashMap<NodeNum, SeenReceipt>()

    private val answers = AnswerLimiter()
    private val lowBattery = LowBattery()
    private var lastId = 0L
    private var sosAttempt: Attempt? = null
    private var sosRetryAt = 0L
    private var sosRefusal: String? = null
    private var safeAttempt: Attempt? = null
    private var safeRefusals = 0
    private var profileRetryAt = 0L
    private var positionRetryAt = 0L
    private var profileScheduled = false
    private var profileAsked = false
    private var askedAt = HashMap<ThreadId, Long>()
    private var askedNode: NodeNum? = null
    private var crewChannel = false
    private var settingUp = false
    private var stuckReason: String? = null
    private var sosPositionOwed = false
    private var precisionBusy = false
    private var precisionRetryAt = 0L
    private var precisionFailures = 0
    private var find: FindPlan? = null
    /** My running question or answer in a check-in. */
    private val checkPackets = recent<Long, Int>(20)
    private var answerAttempt: Attempt? = null
    private var answerRetryAt = 0L
    private var answerTries = 0
    private val apart = ApartWatch()
    /** Since when my radio has been able to hear the group. */
    private var listeningSince: Long? = null
    private lateinit var reachLog: ReachLog
    private var silenceMarkedAt = 0L

    private val closeFind = CloseFind(
        ::now, nearby, alerts, ::tellOne, { crewKey?.key }, { saved.node }, { saved.sharing }, { saved.settings.loudLight }, { people[it] },
        gap = { node -> location.fix.value?.let { me -> people[node]?.fix?.let { metersBetween(me.point, it.point) } } },
        post = { block -> post { block() } }, random,
    )

    // ---- What the screens see

    private val meFlow = MutableStateFlow(Me())
    private val crewFlow = MutableStateFlow<Crew?>(null)
    private val radioFlow = MutableStateFlow(RadioStatus())
    private val membersFlow = MutableStateFlow<List<Member>>(emptyList())
    private val threadsFlow = MutableStateFlow<List<Thread>>(emptyList())
    private val placesFlow = MutableStateFlow<List<Place>>(emptyList())
    private val settingsFlow = MutableStateFlow(saved.settings)
    private val mySosFlow = MutableStateFlow<MySos?>(saved.mySos)
    private val crewSosFlow = MutableStateFlow<List<CrewSos>>(emptyList())
    private val requestFlow = MutableStateFlow<LocationRequest?>(null)
    private val findingFlow = MutableStateFlow<Finding?>(null)
    private val checkInFlow = MutableStateFlow(saved.checkIn)
    private val reachFlow = MutableStateFlow<List<ReachCell>>(emptyList())
    private val samePersonFlow = MutableStateFlow<Pair<Member, Member>?>(null)
    private val noticeFlow = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val sentFlow = MutableSharedFlow<ThreadId>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val threadFlows = ConcurrentHashMap<ThreadId, MutableStateFlow<List<Message>>>()

    override val me: StateFlow<Me> = meFlow
    override val crew: StateFlow<Crew?> = crewFlow
    override val radio: StateFlow<RadioStatus> = radioFlow
    override val members: StateFlow<List<Member>> = membersFlow
    override val threads: StateFlow<List<Thread>> = threadsFlow
    override val places: StateFlow<List<Place>> = placesFlow
    override val settings: StateFlow<Settings> = settingsFlow
    override val mySos: StateFlow<MySos?> = mySosFlow
    override val crewSos: StateFlow<List<CrewSos>> = crewSosFlow
    override val request: StateFlow<LocationRequest?> = requestFlow
    override val closeBy: StateFlow<CloseBy?> = closeFind.closeBy
    override val lightRequest: StateFlow<LightRequest?> = closeFind.request
    override val finding: StateFlow<Finding?> = findingFlow
    override val checkIn: StateFlow<CheckIn?> = checkInFlow
    override val reach: StateFlow<List<ReachCell>> = reachFlow
    override val found: StateFlow<List<FoundRadio>> = link.found
    override val scanning: StateFlow<Boolean> = link.scanning
    override val samePerson: StateFlow<Pair<Member, Member>?> = samePersonFlow
    override val sent: SharedFlow<ThreadId> = sentFlow.asSharedFlow()
    override val notices: SharedFlow<String> = noticeFlow.asSharedFlow()

    override fun messages(thread: ThreadId): StateFlow<List<Message>> {
        val flow = threadFlows.getOrPut(thread) { MutableStateFlow(emptyList()) }
        post { flow.value = chats[thread].orEmpty() }
        return flow
    }

    init {
        if (saved.userId == 0L) update { it.copy(userId = nonZeroLong()) }
        // Read before the first frame, so a returning user never sees the welcome screen flash by.
        saved.crew?.let { c ->
            vault.open(c.sealedKey)?.let { key -> crewKey = CrewKey(key, c.sealedLink?.let(vault::open)?.let { String(it) }) }
        }
        store.members().forEach { people[it.node] = it }
        store.places().forEach { placeMap[it.id] = it }
        sosBook = SosBook(store.crewSos(), saved.closedSos, saved.sosCalls)
        reachLog = ReachLog(store.reach())
        reachFlow.value = reachLog.list
        setPace()
        publishCrew(); publishMe(); publishMembers(); publishPlaces(); publishThreads()
        crewSosFlow.value = sosBook.list
        guardSos()
        // At once: when Android restarts the service, it asks right after this whether it's still wanted.
        keepRunning()

        post {
            loadMessages()
            publishSos(alarm = sosBook.list.any { !it.silenced && now() - it.lastHeardMs < HOUR })
            saved.crew?.let { if (crewKey == null) say("This phone can't open the group's key any more. Ask for a new invite.") }
        }
        watch(link.events) { event(it) }
        watch(link.status) { publishRadio(); pump() }
        watch(link.channels) { publishRadio(); adoptLora(); pump() }
        watch(link.lora) { publishRadio(); adoptLora(); pump() }
        watch(location.fix) { fix ->
            if (fix != null && fix.timeMs - (saved.lastFix?.timeMs ?: 0) >= MINUTE) update { it.copy(lastFix = fix) }
            publishMe()
            tick()
        }
        watch(location.problem) { publishMe() }
        watch(location.heading) { publishMe() }
        post {
            val address = saved.radioAddress
            if (address != null && saved.radioWanted) link.connect(address)
        }
        scope.launch {
            while (true) {
                clock.sleep(5 * SECOND)
                guarded { tick() }
            }
        }
    }

    // ---- Plumbing

    private fun now() = clock.now()

    private fun post(block: suspend () -> Unit) { scope.launch { guarded { block() } } }

    private fun <T> watch(flow: kotlinx.coroutines.flow.Flow<T>, block: (T) -> Unit) {
        scope.launch { flow.collect { value -> guarded { block(value) } } }
    }

    /** One bad packet or one full disk mustn't stop the rest. */
    private inline fun guarded(block: () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { onError(e) }
    }

    private fun update(change: (Saved) -> Saved) {
        val next = change(saved)
        if (next != saved) { saved = next; store.save(next) }
    }

    private fun say(text: String) { noticeFlow.tryEmit(text) }

    private fun nonZeroLong(): Long { while (true) { val v = random.nextLong(); if (v != 0L) return v } }

    private fun <K, V> recent(max: Int) = object : LinkedHashMap<K, V>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    }

    /**
     * Hands a packet to the radio. What's meant for the group carries the group's key, and the radio lets it go only
     * on a channel with that key: by the time it's sent, this may be another radio or another channel.
     */
    private fun air(p: OutPacket): Long {
        val id = link.send(if (p.to == BROADCAST) p.copy(channelKey = checkNotNull(crewKey).key) else p)
        // ROAM's own small packets are housekeeping, apart from a question somebody asked.
        if (p.port != Port.PRIVATE || RoamPacket.decode(p.payload).let { it == RoamPacket.AskLocation || it is RoamPacket.AskOk || it is RoamPacket.Ok }) shownPackets[id] = p.to
        return id
    }

    private fun setPace() = location.setPace(saved.settings.pace, urgent = saved.mySos != null, sharing = saved.sharing)

    private fun saveCalls() = update { it.copy(closedSos = sosBook.closed, sosCalls = sosBook.calls) }

    private fun ready() = link.status.value.state == LinkState.READY

    /** True only when the radio really has this crew's key on its primary channel. */
    private fun onCrewChannel(): Boolean {
        val key = crewKey?.key ?: return false
        return link.channels.value.any { it.index == 0 && it.psk.contentEquals(key) }
    }

    /** Crew data may be transmitted right now. */
    private fun onAir() = ready() && !settingUp && onCrewChannel() && !regionMissing()

    /** Without a region the radio isn't allowed to transmit at all. */
    private fun regionMissing() = link.status.value.regionNeeded || link.lora.value?.region == 0

    private fun whyNotOnAir(): String = when {
        link.status.value.state == LinkState.NO_RADIO -> "No radio is connected."
        link.status.value.state == LinkState.BLUETOOTH_OFF -> "Bluetooth is off."
        link.status.value.state == LinkState.NEEDS_PERMISSION -> "ROAM isn't allowed to use Bluetooth."
        !ready() -> "The radio isn't in reach."
        settingUp -> "The radio is being set up."
        regionMissing() -> "The radio needs a region before it can send."
        else -> "The radio isn't on the group's channel yet."
    }

    private fun keepRunning() = host.keepRunning(saved.crew != null && saved.radioWanted && saved.radioAddress != null)

    // ---- Publishing

    private fun publishMe() {
        meFlow.value = Me(
            saved.name, saved.color, saved.status, saved.sharing,
            fix = myFix(), headingDeg = location.heading.value, locationProblem = location.problem.value,
        )
    }

    private fun myFix(): Fix? = location.fix.value ?: saved.lastFix

    private fun publishCrew() {
        val c = saved.crew
        val k = crewKey
        crewFlow.value = if (c == null || k == null) null else Crew(c.name, k.link ?: Codec.invite(c.name, k.key, c.lora))
    }

    private fun publishRadio() {
        val status = link.status.value
        // Channels are unknown while reconnecting. Until they're read again, the last answer stands.
        if (link.channels.value.isNotEmpty() || crewKey == null) crewChannel = onCrewChannel()
        radioFlow.value = status.copy(
            crewChannelActive = crewChannel,
            note = status.note ?: leakyChannel()?.let { "Sharing is off, but this radio can still share its position on another channel, $it. Turn that off in the Meshtastic app." },
            regionNeeded = status.regionNeeded || (status.state == LinkState.READY && link.lora.value?.region == 0),
        )
        lowBattery.step(status.battery, status.charging)?.let { alerts.lowRadioBattery(status.battery.takeIf { _ -> it }) }
    }

    /** With the crew's channel hidden, the radio's own position reports move to the next channel that allows them. */
    private fun leakyChannel(): String? {
        if (!ready() || !onCrewChannel() || wantedPrecision(saved.sharing, saved.mySos != null) != Codec.HIDDEN) return null
        val c = link.channels.value.firstOrNull { it.index != 0 && it.role != 0 && (it.positionPrecision ?: 0) != 0 } ?: return null
        return c.name.ifEmpty { "number ${c.index + 1}" }
    }

    private fun guardSos() = host.sosActive(saved.mySos != null || sosBook.list.any { !it.silenced })

    private fun publishMembers() { membersFlow.value = people.values.sortedWith(compareBy({ it.name.lowercase() }, { it.node })) }

    private fun publishPlaces() { placesFlow.value = placeMap.values.sortedByDescending { it.timeMs } }

    private fun publishThreads() {
        val list = mutableListOf<Thread>()
        saved.crew?.let { list += thread(GROUP, it.name) }
        list += chats.filter { it.key != GROUP && it.value.isNotEmpty() }.keys
            .map { thread(it, nameOf(it)) }.sortedByDescending { it.last?.timeMs ?: 0 }
        threadsFlow.value = list
    }

    private fun thread(id: ThreadId, title: String): Thread {
        val all = chats[id].orEmpty()
        return Thread(id, title, all.lastOrNull(), unread(id).size, id in saved.mutes)
    }

    private fun unread(id: ThreadId): List<Message> {
        val mark = saved.readMarks[id] ?: 0
        return chats[id].orEmpty().filter { !it.mine && it.id > mark }
    }

    private fun publishSos(alarm: Boolean = sosBook.list.any { !it.silenced }) {
        crewSosFlow.value = sosBook.list
        guardSos()
        alerts.sos(sosBook.list, alarm)
    }

    private fun nameOf(node: NodeNum): String =
        people[node]?.name ?: knownNames[node] ?: chats[node]?.lastOrNull { !it.mine }?.fromName ?: node.nodeId()

    // ---- Me

    override fun setProfile(name: String, color: Int) = post {
        update { it.copy(name = cleanLine(name, RoamPacket.MAX_NAME_BYTES), color = color) }
        publishMe()
        sendProfileSoon()
    }

    override fun setStatus(text: String) = post {
        update { it.copy(status = cleanLine(text, RoamPacket.MAX_STATUS_BYTES)) }
        publishMe()
        sendProfileSoon()
    }

    override fun setSharing(on: Boolean) = post {
        update { it.copy(sharing = on) }
        publishMe()
        setPace()
        precisionRetryAt = 0
        if (!on) {
            dropPositions()
            if (saved.crew != null && saved.radioAddress != null && !ready()) say("Your radio may still share its last position until it reconnects.")
        }
        pump()
        publishRadio()
    }

    override fun changeSettings(change: (Settings) -> Settings) = post {
        update { it.copy(settings = change(it.settings)) }
        settingsFlow.value = saved.settings
        setPace()
    }

    override fun permissionsChanged() = post {
        link.recheck()
        location.refresh()
        keepRunning()
    }

    override fun setCompass(on: Boolean) = location.setCompass(on)

    // ---- Crew

    override fun createCrew(name: String) = post {
        startCrew(cleanLine(name, 40).ifEmpty { "Group" }, vault.newKey(), "", lora = null, mine = true, link = null)
        adoptLora()
    }

    override fun joinCrew(link: String): Boolean {
        val invite = Codec.readInvite(link.trim()) ?: return false
        post {
            if (crewKey?.key?.contentEquals(invite.psk) == true) return@post
            val name = cleanLine(invite.crewName ?: invite.channelName, 40).ifEmpty { "Group" }
            // A named channel changes the frequency, and a link rebuilt from the key alone would lose the name.
            startCrew(name, invite.psk, invite.channelName, invite.lora, mine = false, link = LINK.find(link)?.value.takeIf { invite.channelName.isNotEmpty() })
        }
        return true
    }

    private fun startCrew(name: String, key: ByteArray, channelName: String, lora: LoraInfo?, mine: Boolean, link: String?) {
        if (saved.mySos != null) return say("End your SOS first.")
        val crew = try {
            SavedCrew(name, vault.seal(key), channelName, lora, mine, link?.let { vault.seal(it.toByteArray()) })
        } catch (e: Exception) {
            onError(e)
            return say("This phone couldn't store the group's key safely, so the group wasn't saved.")
        }
        forgetCrew()
        crewKey = CrewKey(key, link)
        update { it.copy(crew = crew) }
        publishEverything()
        keepRunning()
    }

    /** A position that's still waiting was allowed when it was made, and isn't any more. */
    private fun dropPositions() = link.clearQueue { it.port == Port.POSITION && it.lane != Lane.SOS }

    /** The radio's old channel stays in [Saved.backups] until it's back on the radio. */
    private fun forgetCrew() {
        // Before any other channel is written: what was meant for this crew mustn't reach another.
        closeFind.reset()
        link.clearQueue()
        safeAttempt = null
        crewKey = null
        people.clear(); chats.clear(); byId.clear(); placeMap.clear(); receipts.clear(); flights.clear()
        sosBook = SosBook()
        reachLog.clear()
        reachFlow.value = emptyList()
        find = null
        findingFlow.value = null
        answerAttempt = null
        checkInFlow.value = null
        listeningSince = null
        store.wipeCrewData()
        update {
            it.copy(
                crew = null, readMarks = emptyMap(), mutes = emptySet(), safe = null, closedSos = emptyMap(), sosCalls = emptyMap(), notSamePerson = emptySet(),
                hiddenPlaces = emptySet(), placeRemovals = emptyList(), profileSent = "", profileSentMs = 0, sentPoint = null, sentPointMs = 0, checkIn = null,
            )
        }
        pacer.lastPoint = null
        requestFlow.value = null
        samePersonFlow.value = null
        alerts.clearAll()
    }

    private fun publishEverything() {
        publishCrew(); publishMe(); publishRadio(); publishMembers(); publishPlaces(); publishThreads(); publishSos()
        threadFlows.forEach { (id, flow) -> flow.value = chats[id].orEmpty() }
    }

    override fun leaveCrew() = post {
        if (saved.crew == null) return@post
        if (saved.mySos != null) return@post say("End your SOS first.")
        if (settingUp) return@post say("The radio is still being set up. Try again in a moment.")
        val hadChannel = onCrewChannel()
        forgetCrew()
        publishEverything()
        keepRunning()
        val address = saved.radioAddress
        when {
            address == null -> Unit
            saved.backups[address] == null -> if (hadChannel) say("Your radio still has the group's channel. ROAM has no older one to put back.")
            ready() -> restoreRadio(address)
            else -> say("ROAM puts your radio's old channel back when it next connects.")
        }
    }

    private suspend fun restoreRadio(address: String) {
        if (settingUp || address !in saved.backups) return
        fun change(f: (SavedChannel) -> SavedChannel?) = update { s ->
            val next = s.backups[address]?.let(f)
            s.copy(backups = if (next == null) s.backups - address else s.backups + (address to next))
        }
        settingUp = true
        try {
            // Each part is written only if it differs, and forgotten once it's right.
            var ok = true
            saved.backups[address]?.takeIf { it.sealedPsk.isNotEmpty() }?.let { b ->
                val psk = vault.open(b.sealedPsk)
                if (psk == null) say("The radio's old channel couldn't be read back. Set one in the Meshtastic app.")
                val old = psk?.let { ChannelInfo(0, b.role, b.name, it, b.positionPrecision, b.sealedRaw?.let(vault::open)) }
                ok = old == null || link.channels.value.any { it == old } || link.writeChannel(old)
                if (ok) change { it.copy(sealedPsk = "", sealedRaw = null) }
            }
            saved.backups[address]?.lora?.let { old ->
                val now = link.lora.value
                val same = now != null && loraKey(now) == loraKey(old)
                if (same || (ok && link.writeLora(old))) change { it.copy(lora = null) } else ok = false
            }
            if (ok) {
                change { null }
                return say("Your radio is back on its old channel and settings.")
            }
            // Losing the radio halfway isn't the radio refusing.
            if (ready()) change { it.copy(tries = it.tries + 1) }
            if ((saved.backups[address]?.tries ?: 0) >= 5) {
                change { null }
                say("ROAM couldn't put your radio's old settings back. Set them in the Meshtastic app.")
            } else say("Your radio's old settings aren't back yet. ROAM tries again when it next connects.")
        } finally {
            settingUp = false
            publishRadio()
        }
    }

    // ---- Radio

    override fun startScan() = link.startScan()
    override fun stopScan() = link.stopScan()

    override fun connect(address: String) = post {
        if (address != saved.radioAddress) crewChannel = false
        update { it.copy(radioAddress = address, radioWanted = true) }
        link.connect(address)
        keepRunning()
    }

    override fun reconnect() = post {
        val address = saved.radioAddress ?: return@post
        if (saved.radioWanted) link.reconnectNow() else {
            update { it.copy(radioWanted = true) }
            link.connect(address)
            keepRunning()
        }
    }

    override fun disconnect() = post {
        update { it.copy(radioWanted = false) }
        link.disconnect()
        keepRunning()
    }

    override fun setUpRadio() = post {
        val crew = saved.crew
        val key = crewKey?.key
        val address = saved.radioAddress
        val current = link.channels.value.firstOrNull { it.index == 0 }
        if (settingUp || crew == null || key == null) return@post
        if (!ready() || address == null || current == null) return@post say("Connect the radio first.")
        settingUp = true
        try {
            val had = link.lora.value
            val want = crew.lora
            val retune = want != null && had != null && loraKey(want) != loraKey(had)
            if (retune && had?.usePreset != true)
                return@post say("This radio has custom radio settings that ROAM couldn't put back later, so nothing was changed. Match them to the group's in the Meshtastic app, or use another radio.")
            // Taken once and kept through any number of groups: it's what was there before ROAM.
            val old = saved.backups[address] ?: SavedChannel()
            var backup = old
            if (backup.sealedPsk.isEmpty() && !current.psk.contentEquals(key))
                backup = backup.copy(
                    role = current.role, name = current.name, sealedPsk = vault.seal(current.psk),
                    positionPrecision = current.positionPrecision, sealedRaw = current.settingsRaw?.let(vault::seal),
                )
            if (retune && backup.lora == null) backup = backup.copy(lora = had)
            if (backup != old) update { it.copy(backups = it.backups + (address to backup.copy(tries = 0))) }
            if (want != null && retune) {
                say("Matching the group's radio settings. The radio may restart.")
                if (!link.writeLora(want) || !waitForRadio()) return@post say("The radio didn't take the group's settings. Try again when it's connected.")
            }
            val precision = wantedPrecision(saved.sharing, saved.mySos != null)
            // The key is what makes it the crew's channel. A wrong precision is put right on its own.
            val ok = link.writeChannel(Codec.crewChannel(key, crew.channelName, precision)) || onCrewChannel()
            say(if (ok) "Your radio is on the group's channel." else "The radio didn't keep the group's channel. Try again.")
        } finally {
            settingUp = false
            publishRadio()
            adoptLora()
            pump()
        }
    }

    /** Older firmware restarts the radio after a LoRa change. */
    private suspend fun waitForRadio(): Boolean {
        repeat(180) {
            if (ready() && link.channels.value.isNotEmpty()) return true
            clock.sleep(500)
        }
        return false
    }

    private fun loraKey(l: LoraInfo) = LoraKey(l.usePreset, l.preset, l.region, l.channelNum)

    /** The invite carries the settings of the radio the crew was made on, so everyone ends up on one frequency. */
    private fun adoptLora() {
        val crew = saved.crew ?: return
        val lora = link.lora.value ?: return
        if (settingUp || !crew.mine || lora.region == 0 || !onCrewChannel()) return
        if (crew.lora == null || loraKey(crew.lora) != loraKey(lora)) {
            update { it.copy(crew = crew.copy(lora = lora)) }
            publishCrew()
        }
    }

    override fun setRegion(code: Int) = radioChange("The radio didn't take the region. Try again.") { link.setRegion(code) }

    override fun setRadioName() = radioChange("The radio didn't take the name. Try again.") {
        val name = clipUtf8(saved.name, 24)
        name.isNotBlank() && link.setOwner(name, clipUtf8(name.filterNot { it.isWhitespace() }, 4))
    }

    override fun setScreenSeconds(seconds: Int) = radioChange("The radio didn't take the screen setting. Try again.") { link.setScreenSeconds(seconds) }

    private fun radioChange(failed: String, change: suspend () -> Boolean) = post {
        if (!ready()) say("Connect the radio first.") else if (!change()) say(failed)
        publishRadio()
    }

    // ---- Radio events

    private fun event(e: RadioEvent) {
        when (e) {
            is RadioEvent.Ready -> {
                update { it.copy(node = e.node) }
                // Set up as a member before this phone moved to that radio.
                if (people.remove(e.node) != null) { store.deleteMember(e.node); publishMembers() }
                publishRadio()
                val address = saved.radioAddress
                if (saved.crew == null && address != null && address in saved.backups) post { restoreRadio(address) }
                pump()
            }
            is RadioEvent.Packet -> packet(e)
            is RadioEvent.NodeKnown -> nodeKnown(e)
            is RadioEvent.Sending -> accepted(e.id)
            is RadioEvent.Relayed -> relayed(e.id)
            is RadioEvent.Delivered -> {
                mark(good = true)
                flights[e.id]?.let { report(it.message, if (it.group) Delivery.RELAYED else Delivery.DELIVERED) }
            }
            is RadioEvent.Failed -> failed(e)
            is RadioEvent.Notice -> say(e.text)
        }
    }

    private fun accepted(id: Long) {
        shownPackets.remove(id)?.let { sentFlow.tryEmit(it) }
        val now = now()
        flights[id]?.let { flight ->
            flight.sinceMs = now
            report(flight.message, Delivery.SENDING)
            byId[flight.message]?.let { if (it.packetId == 0L) save(it.copy(packetId = id, from = saved.node)) }
        }
        if (sosPackets[id] == false) {
            sosPackets[id] = true
            if (sosAttempt?.id == id) sosAttempt = null
            sosRetryAt = 0
            sosRefusal = null
            update { it.copy(mySosFirstSentMs = it.mySosFirstSentMs ?: now) }
            changeMySos { it.copy(lastSentMs = now, timesSent = it.timesSent + 1) }
            stuck(null)
        }
        if (id in checkPackets && answerAttempt?.id == id) {
            answerAttempt = null
            changeCheckIn { it.copy(answerSent = true) }
        }
        if (id in safePackets && safeAttempt?.id == id) {
            safeAttempt = null
            update { it.copy(safe = it.safe?.let { s -> s.copy(times = s.times + 1, nextMs = now + SosPlan.FAST_MS) }) }
        }
    }

    private fun relayed(id: Long) {
        mark(good = true)
        // Proof can come after the radio seemed not to answer.
        if (sosPackets[id] == false) accepted(id)
        flights[id]?.let { report(it.message, Delivery.RELAYED) }
        if (id in sosPackets) changeMySos { it.copy(relayed = true) }
        if (id in safePackets) update { it.copy(safe = null) }
    }

    private fun failed(e: RadioEvent.Failed) {
        if (e.heardNoRelay) mark(good = false)
        flights[e.id]?.let { flight ->
            val m = byId[flight.message]
            if (m != null && flight.group && !e.heardNoRelay && m.delivery == Delivery.WAITING && !onCrewChannel()) {
                // Held back because the radio is on another channel. It waits for the right one.
                flights.remove(e.id)
                save(m.copy(packetId = 0))
            } else report(flight.message, DeliveryRules.onFailed(flight.group, e.heardNoRelay), e.reason)
        }
        if (closeFind.owns(e.id)) closeFind.failed(e.id)
        if (e.heardNoRelay && e.id !in askPackets) return
        val now = now()
        when (e.id) {
            in checkPackets -> if (answerAttempt?.id == e.id) {
                answerAttempt = null
                answerRetryAt = now + 30 * SECOND
            } else if (checkInFlow.value?.let { it.mine && it.id == checkPackets[e.id] } == true) say("The question may not have gone out. ${e.reason}")
            in sosPackets -> if (sosAttempt?.id == e.id) {
                sosAttempt = null
                sosRetryAt = now + 15 * SECOND
                sosRefusal = e.reason
                if (onAir()) stuck(e.reason)
            }
            in safePackets -> if (safeAttempt?.id == e.id) {
                safeAttempt = null
                safeRefusals++
                update { it.copy(safe = it.safe?.copy(nextMs = now + SosPlan.FAST_MS)) }
            }
            in profilePackets -> { update { it.copy(profileSent = "") }; profileRetryAt = now + MINUTE }
            in positionPackets -> { pacer.lastPoint = null; positionRetryAt = now + 30 * SECOND }
            in askPackets -> askPackets[e.id]?.let { say("Couldn't reach $it.") }
        }
    }

    private fun nodeKnown(e: RadioEvent.NodeKnown) {
        if (e.node == saved.node) return
        val name = cleanLine(e.longName, RoamPacket.MAX_NAME_BYTES).ifEmpty { cleanLine(e.shortName, 8) }
        if (name.isNotEmpty()) knownNames[e.node] = name
        if (e.hasKey) knownKeys += e.node else knownKeys -= e.node
        val m = people[e.node] ?: return
        val fix = e.fix?.takeIf { it.point.isSane() && it.timeMs > (m.fix?.timeMs ?: 0) && it.timeMs <= now() + MINUTE }
        save(
            m.copy(
                name = if (m.userId == null && name.isNotEmpty()) name else m.name,
                canMessagePrivately = e.hasKey,
                radioBattery = e.battery ?: m.radioBattery,
                lastHeardMs = maxOf(m.lastHeardMs, e.lastHeardMs?.takeIf { it <= now() } ?: 0),
                hops = m.hops ?: e.hops,
                fix = fix ?: m.fix,
                moving = if (fix == null) m.moving else wasMoving(m.fix, fix) ?: false,
            )
        )
    }

    // ---- Incoming packets

    private fun packet(p: RadioEvent.Packet) {
        if (saved.crew == null || p.from == saved.node || p.from == 0L || p.from == BROADCAST) return
        val toMe = p.to == saved.node
        if (!toMe && p.to != BROADCAST) return
        val fromCrew = p.channel == 0 && !p.pkiEncrypted && onCrewChannel()
        // Anyone can write any sender on a packet. The group's key or the sender's own is what proves who it's from.
        if (!fromCrew && !(toMe && p.pkiEncrypted && p.from in people)) return
        if (p.id != 0L) {
            if ((p.from to p.id) in seenPackets) return
            seenPackets[p.from to p.id] = Unit
        }
        val at = messageTime(p.rxTimeMs, now())
        heard(p, at)
        // A packet the radio kept while I was away says nothing about where I am now.
        if (now() - at < MINUTE) mark(good = true)
        when (p.port) {
            Port.TEXT -> text(p, at)
            Port.ALERT -> alert(p, at)
            Port.POSITION -> position(p, at)
            Port.WAYPOINT -> if (fromCrew) waypoint(p, at)
            Port.NODEINFO -> nodeInfo(p)
            Port.TELEMETRY -> Codec.readBattery(p.payload)?.let { b -> member(p.from) { it.copy(radioBattery = b.coerceIn(0, 100)) } }
            Port.PRIVATE -> when (val r = RoamPacket.decode(p.payload)) {
                is RoamPacket.Profile -> profile(p.from, r)
                RoamPacket.AskLocation -> if (now() - at < 2 * MINUTE) answer()
                is RoamPacket.SosSeen -> sosSeen(p.from, r)
                // Only for me: a whole group can't be made to ring at once.
                is RoamPacket.Light -> if (toMe) closeFind.light(p.from, r, fresh = now() - at < 2 * MINUTE)
                is RoamPacket.Beacon -> if (toMe) closeFind.beacon(p.from, r.on, fresh = now() - at < 2 * MINUTE)
                is RoamPacket.AskOk -> if (fromCrew) askedIfOk(p.from, r.id, at)
                is RoamPacket.Ok -> if (fromCrew) saidOk(p.from, r.id, r.ok, at)
                null -> Unit
            }
        }
    }

    private fun heard(p: RadioEvent.Packet, at: Long) {
        val m = people[p.from] ?: Member(
            p.from, knownNames[p.from] ?: p.from.nodeId(), color = (p.from % 10).toInt(),
            canMessagePrivately = p.from in knownKeys, muted = p.from in saved.mutes,
        )
        save(
            m.copy(
                lastHeardMs = maxOf(m.lastHeardMs, at), hops = p.hops ?: m.hops, snr = p.snr ?: m.snr,
                canMessagePrivately = m.canMessagePrivately || p.pkiEncrypted,
            )
        )
    }

    private fun save(m: Member) {
        if (people[m.node] == m) return
        val renamed = people[m.node]?.name != m.name
        people[m.node] = m
        store.put(m)
        publishMembers()
        if (renamed) publishThreads()
    }

    private fun member(node: NodeNum, change: (Member) -> Member) { people[node]?.let { save(change(it)) } }

    private fun text(p: RadioEvent.Packet, at: Long) {
        val thread = if (p.to == BROADCAST) GROUP else p.from
        val text = String(p.payload).replace("\u0007", "").trim()
        // Old ROAM versions put control messages in text packets, starting with a zero byte.
        if (text.isEmpty() || p.payload[0] == 0.toByte()) return
        CheckText.idOf(text)?.let { id -> if (thread == GROUP) return askedIfOk(p.from, id, at) }
        // Someone on the official app answers a check-in in words.
        checkInFlow.value?.let { if (people[p.from]?.userId == null && at >= it.startedMs && CheckText.isYes(text)) saidOk(p.from, it.id, true, at) }
        val replyId = p.replyId?.takeIf { it != 0L }
        if (p.emoji && replyId != null) {
            find(thread, replyId)?.let { save(it.withReaction(text, nameOf(p.from))) }
            return
        }
        if (chats[thread].orEmpty().any { it.from == p.from && it.packetId == p.id && p.id != 0L }) return
        val m = add(incoming(p.from, thread, text, at, MessageKind.TEXT, p.id).copy(replyToPacket = replyId))
        if (thread !in saved.mutes) notify(m)
    }

    private fun Message.withReaction(emoji: String, who: String): Message {
        val names = reactions[emoji].orEmpty()
        return if (who in names) this else copy(reactions = reactions + (emoji to names + who))
    }

    private fun incoming(from: NodeNum, thread: ThreadId, text: String, at: Long, kind: MessageKind, packetId: Long) = Message(
        id = nextId(), packetId = packetId, thread = thread, from = from, fromName = nameOf(from),
        fromColor = people[from]?.color ?: (from % 10).toInt(), mine = false, text = text, timeMs = at, kind = kind,
    )

    private fun notify(m: Message) {
        if (now() - m.timeMs > NOTIFY_WITHIN_MS) return
        scope.launch {
            // A thread that's open marks itself read. Give it a moment to do that first.
            if (host.inFront()) clock.sleep(700)
            guarded {
                val unread = unread(m.thread)
                if (unread.any { it.id == m.id }) alerts.messages(m.thread, if (m.thread == GROUP) saved.crew?.name ?: "Group" else nameOf(m.thread), m.thread == GROUP, unread.takeLast(8))
            }
        }
    }

    private fun position(p: RadioEvent.Packet, at: Long) {
        val read = Codec.readPosition(p.payload)?.takeIf { it.point.isSane() } ?: return
        // A sender without a clock says 1970, or nothing.
        val fix = read.copy(timeMs = if (messageTime(read.timeMs, now()) == read.timeMs) read.timeMs else at)
        val sosChanged = sosBook.position(p.from, fix)
        if (sosChanged) {
            sosBook[p.from]?.let(store::put)
            crewSosFlow.value = sosBook.list
        }
        val before = people[p.from]?.fix
        val moving = wasMoving(before, fix)
        member(p.from) { if (sosChanged || fix.timeMs >= (it.fix?.timeMs ?: 0)) it.copy(fix = fix, moving = moving ?: (it.moving && fix.timeMs == it.fix?.timeMs)) else it }
        if (find?.node == p.from) {
            // The same position again: their phone has nothing newer, so asking on wouldn't help.
            find?.heard(moving ?: false.takeIf { before?.timeMs == fix.timeMs })
            pumpFind()
        }
        requestFlow.value?.let { r ->
            if ((askedNode == null || askedNode == p.from) && at >= r.startedMs - SECOND) requestFlow.value = r.copy(answered = r.answered + p.from)
        }
    }

    private fun nodeInfo(p: RadioEvent.Packet) {
        val name = Codec.readUserName(p.payload)?.let { (long, short) -> cleanLine(long, RoamPacket.MAX_NAME_BYTES).ifEmpty { cleanLine(short, 8) } }.orEmpty()
        if (name.isNotEmpty()) knownNames[p.from] = name
        if (name.isNotEmpty()) member(p.from) { if (it.userId == null) it.copy(name = name) else it }
    }

    private fun profile(from: NodeNum, r: RoamPacket.Profile) {
        // My own old radio, still carrying my last profile.
        if (r.userId == saved.userId) return
        member(from) {
            it.copy(name = r.name.ifEmpty { it.name }, userId = r.userId.takeIf { id -> id != 0L }, color = r.color, status = r.status, phoneBattery = r.phoneBattery)
        }
        people[from]?.let { m -> findSamePerson(people.values, m, saved.notSamePerson)?.let { samePersonFlow.value = it } }
    }

    // ---- Messages

    private fun loadMessages() {
        val loaded = store.messages().map {
            // Whatever was in the air when the app stopped, nobody is waiting for its result any more.
            if (it.mine && it.delivery == Delivery.SENDING && it.kind != MessageKind.SOS) it.copy(delivery = Delivery.FAILED, problem = UNCONFIRMED).also(store::put) else it
        }
        loaded.forEach { byId[it.id] = it }
        loaded.groupBy { it.thread }.forEach { (id, list) -> chats[id] = list.sortedWith(ORDER) }
        lastId = maxOf(loaded.maxOfOrNull { it.id } ?: 0, saved.readMarks.values.maxOrNull() ?: 0)
        publishThreads()
        threadFlows.forEach { (id, flow) -> flow.value = chats[id].orEmpty() }
    }

    /** Ids grow in the order messages arrive, which is what "unread" is measured by. */
    private fun nextId(): Long { lastId = maxOf(lastId + 1, now()); return lastId }

    private fun find(thread: ThreadId, packetId: Long) = chats[thread].orEmpty().lastOrNull { it.packetId == packetId }

    private fun add(m: Message): Message {
        save(m)
        if (byId.size > MAX_MESSAGES) byId.keys.minOrNull()?.let { drop(it) }
        return m
    }

    private fun save(m: Message) {
        byId[m.id] = m
        store.put(m)
        chats[m.thread] = (chats[m.thread].orEmpty().filter { it.id != m.id } + m).sortedWith(ORDER)
        publishThread(m.thread)
    }

    private fun drop(id: Long) {
        val m = byId.remove(id) ?: return
        store.deleteMessage(id)
        chats[m.thread] = chats[m.thread].orEmpty().filter { it.id != id }
        publishThread(m.thread)
    }

    private fun publishThread(id: ThreadId) {
        threadFlows[id]?.value = chats[id].orEmpty()
        publishThreads()
    }

    private fun report(messageId: Long, delivery: Delivery, problem: String? = null) {
        val m = byId[messageId] ?: return
        val next = DeliveryRules.merge(m.delivery, delivery)
        // My SOS keeps being resent, so one lost packet isn't its result.
        if (next == m.delivery || (next == Delivery.FAILED && m.kind == MessageKind.SOS && saved.mySos != null)) return
        save(m.copy(delivery = next, problem = problem.takeIf { next == Delivery.FAILED }))
    }

    private fun mine(thread: ThreadId, text: String, kind: MessageKind) = Message(
        id = nextId(), thread = thread, from = saved.node, fromName = saved.name, fromColor = saved.color, mine = true,
        text = text, timeMs = now(), kind = kind, delivery = Delivery.WAITING,
    )

    override fun send(thread: ThreadId, text: String, replyToPacket: Long?) = post {
        if (saved.crew == null) return@post
        splitText(text).forEachIndexed { i, piece ->
            add(mine(thread, piece, MessageKind.TEXT).copy(replyToPacket = replyToPacket.takeIf { i == 0 }))
        }
        pumpMessages()
    }

    override fun react(message: Message, emoji: String) = post {
        val m = byId[message.id] ?: return@post
        if (saved.name in m.reactions[emoji].orEmpty()) return@post
        if (m.packetId == 0L || !ready() || (m.thread == GROUP && !onAir())) return@post say("Reactions need the radio. ${whyNotOnAir()}")
        air(OutPacket(Port.TEXT, emoji.toByteArray(), to = m.thread, wantAck = true, replyId = m.packetId, emoji = true))
        save(m.withReaction(emoji, saved.name))
    }

    override fun retry(message: Message) = post {
        val m = byId[message.id] ?: return@post
        if (!m.mine || m.delivery !in setOf(Delivery.FAILED, Delivery.SENT) || m.kind == MessageKind.SOS || m.kind == MessageKind.SAFE) return@post
        flights.values.removeAll { it.message == m.id }
        save(m.copy(packetId = 0, delivery = Delivery.WAITING, problem = null, timeMs = now()))
        pumpMessages()
    }

    override fun delete(message: Message) = post { drop(message.id) }

    override fun markRead(thread: ThreadId) = post {
        val last = chats[thread].orEmpty().maxOfOrNull { it.id } ?: return@post
        if (last > (saved.readMarks[thread] ?: 0)) {
            update { it.copy(readMarks = it.readMarks + (thread to last)) }
            publishThreads()
        }
        alerts.clearThread(thread)
    }

    override fun setMuted(thread: ThreadId, muted: Boolean) = post {
        update { it.copy(mutes = if (muted) it.mutes + thread else it.mutes - thread) }
        member(thread) { it.copy(muted = muted) }
        publishThreads()
    }

    /** Hands waiting messages to the radio, oldest first. The radio's queue does the pacing. */
    private fun pumpMessages() {
        if (!ready() || saved.node == 0L) return
        val inFlight = flights.values.mapTo(HashSet()) { it.message }
        for (m in byId.values.filter { it.mine && it.delivery == Delivery.WAITING && it.id !in inFlight }.sortedBy { it.timeMs }) {
            if (m.thread == GROUP && !onAir()) continue
            val packet = when (m.kind) {
                MessageKind.TEXT -> OutPacket(Port.TEXT, m.text.toByteArray(), to = m.thread, wantAck = true, replyId = m.replyToPacket)
                MessageKind.PLACE -> {
                    val place = placeMap[m.placeId]
                    if (place == null) { report(m.id, Delivery.FAILED, "This place was removed before it was sent."); continue }
                    waypointPacket(place, place.expiresMs)
                }
                MessageKind.SOS, MessageKind.SAFE -> continue
            }
            val id = air(packet)
            flights[id] = Flight(m.id, m.thread == GROUP, now())
            save(m.copy(packetId = id, from = saved.node))
        }
    }

    // ---- Everything that waits for a moment to be sent

    /** Order matters: the most urgent goes to the radio first. */
    private fun pump() {
        pumpPrecision()
        pumpSos()
        if (sosPositionOwed && transmitPosition(Why.SOS)) sosPositionOwed = false
        pumpSafe()
        pumpReceipts()
        pumpRemovals()
        pumpMessages()
        sendProfileSoon()
        pumpAnswer()
        transmitPosition(Why.ROUTINE)
        host.keepAwake((saved.mySos != null && saved.mySos?.problem != SOS_OVER) || saved.safe != null)
    }

    private fun tick() {
        val now = now()
        pump()
        closeFind.tick()
        pumpFind()
        watchGroup(now)
        checkInFlow.value?.let { if (now - it.askedMs > CHECK_IN_MS) endCheckIn() }
        requestFlow.value?.let { if (now - it.startedMs > 2 * MINUTE) requestFlow.value = null }
        placeMap.values.filter { p -> p.expiresMs?.let { it <= now } == true }.forEach { removeLocalPlace(it.id) }
        // The radio went quiet on these: no result will come.
        if (ready()) flights.values.filter { now - it.sinceMs > 4 * MINUTE }.forEach { f ->
            if (byId[f.message]?.delivery == Delivery.SENDING) report(f.message, Delivery.FAILED, UNCONFIRMED)
        }
    }

    // ---- My position and profile

    /** Keeps the radio's own position reports in step with the sharing switch. Writing a channel doesn't restart it. */
    private fun pumpPrecision() {
        val want = wantedPrecision(saved.sharing, saved.mySos != null)
        val current = link.channels.value.firstOrNull { it.index == 0 }
        if (precisionBusy || !onAir() || current == null || (current.positionPrecision ?: 0) == want) return
        if (now() < precisionRetryAt) return
        precisionBusy = true
        post {
            val ok = try { link.writeChannel(current.copy(positionPrecision = want)) } finally { precisionBusy = false }
            precisionRetryAt = if (ok) 0 else now() + (MINUTE shl precisionFailures.coerceAtMost(5))
            if (!ok && want == Codec.HIDDEN && precisionFailures == 0) say("Your radio may still share its last position. ROAM keeps trying to stop it.")
            precisionFailures = if (ok) 0 else precisionFailures + 1
            publishRadio()
            pump()
        }
    }

    /** The only place a position leaves this phone, so the only place that has to respect the switch. */
    private fun transmitPosition(why: Why): Boolean {
        if (!mayTransmitPosition(why, saved.sharing, saved.mySos != null) || !onAir()) return false
        // The radio would strip the coordinates and send an empty shell.
        if ((link.channels.value.firstOrNull { it.index == 0 }?.positionPrecision ?: 0) == Codec.HIDDEN) return false
        val fix = (if (why == Why.ROUTINE) location.fix.value else myFix()) ?: return false
        val now = now()
        if (why == Why.ROUTINE && (now < positionRetryAt || !pacer.due(fix, saved.settings.pace, now))) return false
        val id = air(
            OutPacket(
                Port.POSITION, Codec.position(fix), hopLimit = if (why == Why.SOS) SOS_HOPS else null,
                lane = when (why) { Why.ROUTINE -> Lane.BACKGROUND; Why.ANSWER -> Lane.NORMAL; Why.SOS -> Lane.SOS },
            )
        )
        positionPackets[id] = Unit
        pacer.sent(fix, now)
        update { it.copy(sentPoint = fix.point, sentPointMs = now) }
        return true
    }

    private fun answer() {
        if (!saved.sharing || !answers.allow(now())) return
        scope.launch {
            // Spread out, so a crew doesn't answer all at once and drown itself out.
            clock.sleep(random.nextLong(0, 5 * SECOND))
            guarded {
                transmitPosition(Why.ANSWER)
                if (now() - saved.profileSentMs > 30 * MINUTE) { profileAsked = true; sendProfile() }
            }
        }
    }

    private fun profileKey() = listOf(saved.node, saved.userId, saved.color, saved.name, saved.status).joinToString("|")

    /** Waits a little, so changing name, colour and status together is one packet. */
    private fun sendProfileSoon() {
        if (profileScheduled || !profileDue()) return
        profileScheduled = true
        scope.launch {
            clock.sleep(3 * SECOND)
            profileScheduled = false
            guarded { sendProfile() }
        }
    }

    private fun profileDue() = onAir() && saved.name.isNotEmpty() && now() >= profileRetryAt && (profileAsked || profileKey() != saved.profileSent)

    private fun sendProfile() {
        if (!profileDue()) return
        val changed = profileKey() != saved.profileSent
        profileAsked = false
        val packet = RoamPacket.Profile(saved.userId, saved.color, host.phoneBattery(), saved.name, saved.status)
        profilePackets[air(OutPacket(Port.PRIVATE, packet.encode(), wantAck = changed))] = Unit
        update { it.copy(profileSent = profileKey(), profileSentMs = now()) }
    }

    // ---- People

    override fun askLocation(node: NodeNum) = ask(node)
    override fun askEveryone() = ask(null)

    private fun ask(node: NodeNum?) = post {
        val now = now()
        val key = node ?: GROUP
        if (!onAir()) return@post say("Can't ask right now. ${whyNotOnAir()}")
        if (now - (askedAt[key] ?: 0) < 30 * SECOND) return@post say("Already asked. Give it a moment.")
        if (node != null && people[node]?.canMessagePrivately != true) return@post say("Your radio doesn't have ${nameOf(node)}'s key yet. Ask everyone instead.")
        askedAt[key] = now
        if (node != null && find?.node == node) find?.asked(now, myFix())
        askedNode = node
        val id = air(OutPacket(Port.PRIVATE, RoamPacket.AskLocation.encode(), to = node ?: BROADCAST, wantAck = node != null))
        if (node != null) askPackets[id] = nameOf(node)
        requestFlow.value = LocationRequest(now, if (node == null) people.size else 1, emptySet())
    }

    // ---- The last stretch

    private fun tellOne(node: NodeNum, packet: RoamPacket): Long? {
        if (!onAir() || people[node]?.canMessagePrivately != true) return null
        return air(OutPacket(Port.PRIVATE, packet.encode(), to = node, wantAck = true))
    }

    override fun seek(node: NodeNum?) = post { closeFind.seek(node) }
    override fun stopLight() = post { closeFind.stop() }
    override fun answerLight(yes: Boolean) = post { closeFind.answer(yes) }
    override fun askLight(node: NodeNum) = post {
        if (!onAir()) return@post say("Can't ask right now. ${whyNotOnAir()}")
        if (!closeFind.ask(node)) say("Your radio doesn't have ${nameOf(node)}'s key yet. Try again once you've heard from them.")
    }

    // ---- Find

    override fun setFinding(node: NodeNum?) = post {
        if (node == find?.node) return@post
        find = node?.let { n -> FindPlan(n, theyMove = true.takeIf { people[n]?.moving == true }) }
        pumpFind()
    }

    private fun pumpFind() {
        val plan = find
        val m = plan?.let { people[it.node] }
        if (plan == null || m == null) { findingFlow.value = null; return }
        val now = now()
        val me = location.fix.value
        val stuck = when {
            !onAir() -> whyNotOnAir()
            !m.canMessagePrivately -> "Your radio doesn't have ${m.name}'s key yet, so it can't ask."
            else -> null
        }
        if (stuck != null) { findingFlow.value = Finding(plan.node, FindStep.STUCK, stuck); return }
        plan.step(now, me, m.fix)
        if (plan.due(now, me, m.fix) && now - (askedAt[m.node] ?: 0) >= FindPlan.GAP_MS) {
            val first = plan.askedMs == null
            // Only the first is worth the radio's own repeats. Their position is the answer to the rest.
            air(OutPacket(Port.PRIVATE, RoamPacket.AskLocation.encode(), to = m.node, wantAck = first))
            askedAt[m.node] = now
            plan.asked(now, me)
        }
        findingFlow.value = Finding(plan.node, plan.step(now, me, m.fix))
    }

    // ---- Check-in

    private fun changeCheckIn(change: (CheckIn) -> CheckIn) {
        val old = checkInFlow.value ?: return
        val next = change(old)
        checkInFlow.value = next
        update { it.copy(checkIn = next) }
    }

    private fun openCheckIn(c: CheckIn) {
        answerAttempt = null; answerRetryAt = 0; answerTries = 0
        checkInFlow.value = c
        update { it.copy(checkIn = c) }
    }

    private fun endCheckIn() {
        checkInFlow.value = null
        answerAttempt = null
        update { it.copy(checkIn = null) }
        alerts.checkIn(null)
    }

    override fun startCheckIn() = post {
        val now = now()
        if (!onAir()) return@post say("Can't ask right now. ${whyNotOnAir()}")
        val old = checkInFlow.value?.takeIf { it.mine }
        if (old != null && now - old.askedMs in 0 until CHECK_AGAIN_MS) return@post say("You asked ${ageInSentence(old.askedMs, now)}. Give people a few minutes.")
        // The same number again, so whoever has answered isn't asked twice.
        val c = old?.copy(askedMs = now) ?: CheckIn(random.nextInt(1, 4096), saved.node, saved.name, true, now)
        if (old == null) { alerts.checkIn(null); openCheckIn(c) } else changeCheckIn { c }
        checkPackets[air(OutPacket(Port.PRIVATE, RoamPacket.AskOk(c.id).encode(), wantAck = true))] = c.id
        // Phones without ROAM can't show that. They get it as a message, sent only when there is such a phone and it hasn't answered.
        if (people.values.any { it.userId == null && it.node !in c.answers && now - it.lastHeardMs < 24 * HOUR })
            checkPackets[air(OutPacket(Port.TEXT, CheckText.ask(c.id).toByteArray(), wantAck = true))] = c.id
    }

    private fun askedIfOk(from: NodeNum, id: Int, at: Long) {
        if (id == 0 || now() - at > CHECK_IN_MS) return
        val old = checkInFlow.value
        // The packet, the text for other apps, and "ask again" all carry the same number.
        if (old != null && old.id == id && old.by == from) {
            if (old.myAnswer == null && at - old.askedMs > MINUTE) {
                changeCheckIn { it.copy(askedMs = at) }
                if (GROUP !in saved.mutes) alerts.checkIn(checkInFlow.value)
            }
            return
        }
        // Mine goes on unless theirs is newer: two people asking at once shouldn't wipe each other's answers.
        if (old != null && old.mine && at - old.startedMs < CHECK_AGAIN_MS) return
        openCheckIn(CheckIn(id, from, nameOf(from), false, at, mapOf(from to CheckAnswer(true, at))))
        if (GROUP !in saved.mutes && now() - at < NOTIFY_WITHIN_MS) alerts.checkIn(checkInFlow.value)
    }

    private fun saidOk(from: NodeNum, id: Int, ok: Boolean, at: Long) {
        val c = checkInFlow.value ?: return
        if (c.id != id || (c.answers[from]?.timeMs ?: 0) > at) return
        val before = c.answers[from]
        changeCheckIn { it.copy(answers = it.answers + (from to CheckAnswer(ok, at))) }
        if (!ok && before?.ok != false) alerts.note("hand:$from", "${nameOf(from)} needs a hand", "They answered the check-in.", "person:$from")
    }

    override fun answerCheckIn(ok: Boolean) = post {
        val c = checkInFlow.value ?: return@post
        if (c.mine) return@post
        alerts.checkIn(null)
        if (c.myAnswer?.ok == ok) return@post
        answerAttempt = null; answerRetryAt = 0; answerTries = 0
        changeCheckIn { it.copy(myAnswer = CheckAnswer(ok, now()), answerSent = false) }
        pumpAnswer()
    }

    /** An answer waits for the radio like a message does. */
    private fun pumpAnswer() {
        val c = checkInFlow.value ?: return
        val mine = c.myAnswer ?: return
        val now = now()
        if (c.answerSent || !onAir() || now < answerRetryAt || answerTries >= 5) return
        answerAttempt?.let { if (now - it.sinceMs in 0..2 * MINUTE) return }
        answerTries++
        val id = air(OutPacket(Port.PRIVATE, RoamPacket.Ok(c.id, mine.ok).encode(), wantAck = true))
        answerAttempt = Attempt(id, now)
        checkPackets[id] = c.id
    }

    override fun closeCheckIn() = post { endCheckIn() }

    // ---- Separation and range. Both only listen: nothing here sends anything.

    private fun watchGroup(now: Long) {
        if (!onAir()) listeningSince = null else if (listeningSince == null) { listeningSince = now; silenceMarkedAt = now }
        val s = saved.settings
        val news = apart.step(now, location.fix.value, people.values, s.farMeters, s.quietMinutes, listeningSince)
        if (news.far.isNotEmpty()) {
            val (m, meters) = news.far.first()
            alerts.note(
                "far", if (news.far.size == 1) "${m.name} is about ${distance(meters, s.units)} away" else "${joinNames(news.far.map { it.first.name })} are far away",
                "Past the ${distance(s.farMeters.toDouble(), s.units)} you set. Going by ${if (news.far.size == 1) "a position from ${ageInSentence(m.fix?.timeMs ?: now, now)}" else "their last positions"}.",
                if (news.far.size == 1) "person:${m.node}" else "home",
            )
        }
        if (news.quiet.isNotEmpty()) alerts.note(
            "quiet", "Nothing heard from ${joinNames(news.quiet.map { it.first.name })} for ${s.quietMinutes} min",
            "Often that's just distance, hills or a radio that's off.", if (news.quiet.size == 1) "person:${news.quiet.first().first.node}" else "home",
        )
        // Long enough without a word that everyone's regular position must have been missed.
        val since = listeningSince
        val heard = people.values.maxOfOrNull { it.lastHeardMs } ?: return
        if (since != null && now - maxOf(heard, since) >= ReachLog.SILENCE_MS && now - silenceMarkedAt >= MINUTE) { silenceMarkedAt = now; mark(good = false) }
    }

    private fun mark(good: Boolean) {
        if (!saved.settings.rangeLog || saved.crew == null) return
        val now = now()
        val fix = location.fix.value ?: return
        if (now - fix.timeMs !in -SECOND..MINUTE || (fix.accuracyM ?: 0f) > 50f) return
        val cell = reachLog.mark(fix.point, good, now) ?: return
        store.put(cell)
        reachLog.dropped?.let(store::deleteReach)
        reachFlow.value = reachLog.list
    }

    override fun clearReach() = post {
        reachLog.clear()
        store.wipeReach()
        reachFlow.value = emptyList()
    }

    override fun mergeMembers(old: NodeNum, new: NodeNum) = post {
        val from = people[old] ?: return@post
        val to = people[new] ?: return@post
        people.remove(old)
        store.deleteMember(old)
        val mark = saved.readMarks[old]
        update {
            it.copy(
                mutes = if (old in it.mutes) it.mutes - old + new else it.mutes,
                readMarks = if (mark == null) it.readMarks else it.readMarks - old + (new to maxOf(mark, it.readMarks[new] ?: 0)),
            )
        }
        save(merged(from, to))
        for (m in byId.values.filter { it.from == old || it.thread == old }) {
            val moved = m.copy(from = if (m.from == old) new else m.from, thread = if (m.thread == old) new else m.thread)
            byId[m.id] = moved
            store.put(moved)
        }
        chats.clear()
        byId.values.groupBy { it.thread }.forEach { (id, list) -> chats[id] = list.sortedWith(ORDER) }
        alerts.clearThread(old)
        samePersonFlow.value = null
        publishMembers()
        publishThreads()
        threadFlows.forEach { (id, flow) -> flow.value = chats[id].orEmpty() }
    }

    override fun dismissSamePerson() = post {
        samePersonFlow.value?.let { (old, new) -> update { it.copy(notSamePerson = it.notSamePerson + (old.node to new.node)) } }
        samePersonFlow.value = null
    }

    override fun removeMember(node: NodeNum) = post {
        if (people.remove(node) == null) return@post
        store.deleteMember(node)
        samePersonFlow.value?.let { (old, new) -> if (node == old.node || node == new.node) samePersonFlow.value = null }
        publishMembers()
        publishThreads()
    }

    // ---- Places

    private fun waypointPacket(p: Place, expireMs: Long?) =
        OutPacket(Port.WAYPOINT, Codec.waypoint(p.id, p.name, p.kind.icon, p.point, expireMs), wantAck = true)

    override fun addPlace(kind: PlaceKind, name: String, point: GeoPoint, hours: Int?) = post {
        if (saved.crew == null) return@post
        val now = now()
        val clean = cleanLine(name, MAX_PLACE_NAME_BYTES).ifEmpty { kind.label }
        val place = Place(random.nextLong(1, BROADCAST), kind, clean, point, saved.node, saved.name, now, hours?.let { now + it * HOUR })
        placeMap[place.id] = place
        store.put(place)
        publishPlaces()
        add(mine(GROUP, clean, MessageKind.PLACE).copy(point = point, placeId = place.id))
        pumpMessages()
    }

    override fun removePlace(id: Long) = post {
        val place = placeMap[id] ?: return@post
        val own = byId.values.firstOrNull { it.placeId == id && it.mine }
        removeLocalPlace(id)
        if (own == null) {
            update { it.copy(hiddenPlaces = it.hiddenPlaces + id) }
            return@post say("Removed from your map only. ${place.byName} can remove it for everyone.")
        }
        // Never handed to the radio, so there's nothing to take back.
        if (own.packetId == 0L) return@post report(own.id, Delivery.FAILED, "This place was removed before it was sent.")
        update { it.copy(placeRemovals = it.placeRemovals + place) }
        pumpRemovals()
    }

    private fun pumpRemovals() {
        if (saved.placeRemovals.isEmpty() || !onAir()) return
        saved.placeRemovals.forEach { air(waypointPacket(it, LONG_GONE_MS)) }
        update { it.copy(placeRemovals = emptyList()) }
    }

    private fun removeLocalPlace(id: Long) {
        if (placeMap.remove(id) == null) return
        store.deletePlace(id)
        alerts.clearPlace(id)
        publishPlaces()
    }

    private fun waypoint(p: RadioEvent.Packet, at: Long) {
        val w = Codec.readWaypoint(p.payload) ?: return
        val expires = w.expireMs?.takeIf { it > 0 }
        if (expires != null && expires <= now()) return removeLocalPlace(w.id)
        val point = w.point?.takeIf { it.isSane() } ?: return
        if (w.id in saved.hiddenPlaces) return
        val kind = placeKind(w.icon)
        val old = placeMap[w.id]
        val name = cleanLine(w.name, MAX_PLACE_NAME_BYTES).ifEmpty { kind.label }
        val place = Place(w.id, kind, name, point, old?.by ?: p.from, old?.byName ?: nameOf(p.from), old?.timeMs ?: at, expires)
        placeMap[w.id] = place
        store.put(place)
        publishPlaces()
        if (old != null) return
        val m = add(incoming(p.from, GROUP, name, at, MessageKind.PLACE, p.id).copy(point = point, placeId = w.id))
        // A warning is worth hearing about even with the chat muted.
        if (kind == PlaceKind.WARNING) { if (now() - at < NOTIFY_WITHIN_MS) alerts.place(place) } else if (GROUP !in saved.mutes) notify(m)
    }

    // ---- My SOS

    private fun changeMySos(change: (MySos) -> MySos) {
        val next = change(saved.mySos ?: return)
        update { it.copy(mySos = next) }
        mySosFlow.value = next
    }

    override fun startSos() = post {
        if (saved.mySos != null) return@post
        val fix = myFix()
        val m = mine(GROUP, "I need help.", MessageKind.SOS).copy(point = fix?.point)
        val sos = MySos(now(), fix = fix)
        update { it.copy(mySos = sos, mySosFirstSentMs = null, mySosMessage = m.id, mySosTried = false, safe = null) }
        // An "I'm safe" from the last one mustn't follow this one.
        dropSosPackets()
        safeAttempt = null
        mySosFlow.value = sos
        guardSos()
        sosRetryAt = 0
        precisionRetryAt = 0
        if (saved.crew != null) guarded { add(m) }
        pump()
        setPace()
        if (saved.mySos?.timesSent == 0 && saved.radioWanted) link.reconnectNow()
    }

    private fun pumpSos() {
        val sos = saved.mySos ?: return
        val now = now()
        val due = SosPlan.nextAt(sos, saved.mySosFirstSentMs, now) ?: return sosOver()
        if (!onAir()) {
            // Made again with the newest position once the radio is back.
            if (sosAttempt != null) { dropSosPackets(); sosAttempt = null }
            return stuck(if (saved.crew == null) "You aren't in a group, so nobody can receive it." else whyNotOnAir())
        }
        stuck(sosRefusal)
        sosAttempt?.let {
            if (now - it.sinceMs in 0..2 * MINUTE) return
            dropSosPackets()
            sosAttempt = null
        }
        val next = if (sosRetryAt > 0) sosRetryAt else due
        if (now < next) return
        val fix = myFix()
        val text = AlertText.sos(saved.name.ifEmpty { "Someone" }, fix?.point, AlertText.callOf(sos.startedMs))
        val id = air(OutPacket(Port.ALERT, text.toByteArray(), wantAck = true, hopLimit = SOS_HOPS, lane = Lane.SOS))
        sosAttempt = Attempt(id, now)
        sosPackets[id] = false
        flights[id] = Flight(saved.mySosMessage, true, now)
        update { it.copy(mySosTried = true) }
        changeMySos { it.copy(fix = fix) }
        // The text can't say how old its coordinates are. This can.
        sosPositionOwed = fix != null && !transmitPosition(Why.SOS)
    }

    private fun dropSosPackets() = link.clearQueue { it.lane == Lane.SOS && (it.port == Port.ALERT || it.port == Port.POSITION) }

    private fun stuck(reason: String?) {
        if (saved.mySos != null && saved.mySos?.problem != reason) changeMySos { it.copy(problem = reason) }
        if (reason == stuckReason) return
        stuckReason = reason
        alerts.mySosStuck(reason)
    }

    private fun sosOver() {
        if (saved.mySos?.problem == SOS_OVER) return
        stuck(null)
        changeMySos { it.copy(problem = SOS_OVER) }
        alerts.mySosStopped(true)
    }

    private fun sosSeen(from: NodeNum, r: RoamPacket.SosSeen) {
        if (r.sosNode != saved.node) return
        val name = nameOf(from)
        changeMySos {
            it.copy(
                seenBy = if (name in it.seenBy) it.seenBy else it.seenBy + name,
                coming = if (r.coming && name !in it.coming) it.coming + name else it.coming,
            )
        }
    }

    override fun endSos() = post {
        val sos = saved.mySos ?: return@post
        val message = saved.mySosMessage
        val tried = saved.mySosTried
        update { it.copy(mySos = null, mySosFirstSentMs = null, mySosMessage = 0, mySosTried = false) }
        mySosFlow.value = null
        // One that's still waiting would raise the alarm again after "I'm safe".
        dropSosPackets()
        sosAttempt = null
        sosRefusal = null
        sosPackets.clear()
        sosPositionOwed = false
        guardSos()
        stuck(null)
        alerts.mySosStopped(false)
        precisionRetryAt = 0
        if (!saved.sharing) link.clearQueue { it.port == Port.POSITION }
        pumpPrecision()
        setPace()
        if (sos.timesSent == 0 && !tried) {
            drop(message)
            return@post say("SOS cancelled. Nothing was sent.")
        }
        val m = add(mine(GROUP, "I'm safe.", MessageKind.SAFE))
        update { it.copy(safe = SafeOwed(m.id)) }
        safeRefusals = 0
        pump()
    }

    private fun pumpSafe() {
        val safe = saved.safe ?: return
        val now = now()
        if (!onAir()) {
            if (safeAttempt != null) { dropSosPackets(); safeAttempt = null }
            return
        }
        safeAttempt?.let {
            if (now - it.sinceMs in 0..2 * MINUTE) return
            dropSosPackets()
            safeAttempt = null
        }
        if (now < safe.nextMs && safe.nextMs - now <= MINUTE) return
        if (safe.times >= 5 || safeRefusals >= 60) {
            if (safe.times == 0) report(safe.message, Delivery.FAILED, "The radio wouldn't send this. Tell your group another way.")
            return update { it.copy(safe = null) }
        }
        val id = air(OutPacket(Port.ALERT, AlertText.safe(saved.name.ifEmpty { "Someone" }).toByteArray(), wantAck = true, hopLimit = SOS_HOPS, lane = Lane.SOS))
        safeAttempt = Attempt(id, now)
        safePackets[id] = Unit
        flights[id] = Flight(safe.message, true, now)
    }

    // ---- Other people's SOS

    private fun alert(p: RadioEvent.Packet, at: Long) {
        when (val a = AlertText.parse(String(p.payload))) {
            is AlertText.Safe -> {
                val wasOpen = sosBook.safe(p.from, at) != null
                store.deleteSos(p.from)
                receipts.remove(p.from)
                saveCalls()
                publishSos()
                // "Safe" is repeated until it's relayed. Say it once.
                val said = chats[GROUP].orEmpty().any { it.kind == MessageKind.SAFE && it.from == p.from && at - it.timeMs < SosBook.SAME_MS }
                if (wasOpen || !said) notify(add(incoming(p.from, GROUP, "I'm safe.", at, MessageKind.SAFE, p.id)))
            }
            is AlertText.Sos -> {
                val name = people[p.from]?.takeIf { it.userId != null }?.name ?: a.name ?: nameOf(p.from)
                val result = sosBook.incoming(p.from, name, a.point, at, now(), a.call)
                saveCalls()
                val sos = sosBook[p.from] ?: return
                if (result == SosBook.Result.IGNORED) return
                store.put(sos)
                a.point?.let { point -> member(p.from) { it.copy(fix = Fix(point, at)) } }
                if (result == SosBook.Result.RAISED) {
                    receipts.remove(p.from)
                    add(incoming(p.from, GROUP, a.other ?: "I need help.", at, MessageKind.SOS, p.id).copy(fromName = name, point = a.point))
                } else receipts[p.from]?.let { if (it.dueAgain(now())) sendReceipt(p.from, it) }
                publishSos()
            }
        }
    }

    override fun respondToSos(node: NodeNum) = opened(node, coming = true)
    override fun silenceSos(node: NodeNum) = opened(node, coming = false)

    private fun opened(node: NodeNum, coming: Boolean) = post {
        val before = sosBook[node] ?: return@post
        sosBook.change(node) { it.copy(silenced = true, iAmComing = it.iAmComing || coming) }
        sosBook[node]?.let(store::put)
        publishSos()
        if (before.iAmComing || (before.silenced && !coming && node in receipts)) return@post
        receipts[node] = SeenReceipt(coming)
        pumpReceipts()
    }

    /** "Seen" waits for the radio like everything else. */
    private fun pumpReceipts() {
        if (receipts.isEmpty() || !onAir()) return
        receipts.filterValues { it.sent == 0 }.forEach { (node, r) -> sendReceipt(node, r) }
    }

    private fun sendReceipt(node: NodeNum, r: SeenReceipt) {
        if (!onAir()) return
        air(OutPacket(Port.PRIVATE, RoamPacket.SosSeen(node, r.coming).encode(), wantAck = true, hopLimit = SOS_HOPS))
        receipts[node] = r.copy(sent = r.sent + 1, lastMs = now())
    }

    override fun closeSos(node: NodeNum) = post {
        sosBook.close(node) ?: return@post
        store.deleteSos(node)
        receipts.remove(node)
        saveCalls()
        publishSos()
    }

    private companion object {
        const val SOS_HOPS = 7
        const val MAX_MESSAGES = 2000
        /** One second into 1970: "expired" even to a radio whose clock was never set. */
        const val LONG_GONE_MS = 1000L
        const val SOS_OVER = "ROAM has stopped repeating your SOS. If you still need help, end it and start a new one."
        const val UNCONFIRMED = "The radio never confirmed this. It may have gone out."
        val LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        val ORDER = compareBy<Message>({ it.timeMs }, { it.id })
    }
}
